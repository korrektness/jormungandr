/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isSomeFunctionType
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.domains.FieldMapDomain
import org.jetbrains.kotlin.formver.core.domains.HolderDomain
import org.jetbrains.kotlin.formver.core.domains.OwnerMarkDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.domains.SharedStateDomain
import org.jetbrains.kotlin.formver.core.domains.domainVar
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.toFuncApp
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.OwnerMarkQuery
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.UniqueValGetter
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.nullableAny
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.formver.core.names.SharedTokenName
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.constructsAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.declaredProperties
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.formver.uniqueness.plugin.isAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.formver.uniqueness.plugin.isHeldArray
import org.jetbrains.kotlin.formver.uniqueness.plugin.isMarked
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerMark
import org.jetbrains.kotlin.formver.uniqueness.plugin.isTokenSlot
import org.jetbrains.kotlin.formver.uniqueness.plugin.carriesObject
import org.jetbrains.kotlin.formver.uniqueness.plugin.scopeUniqueness
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Field
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.viper.ast.ne

/**
 * A stored property of an object: [valueOn] reads it on an object whose fields the program holds. [field] is its backing field,
 * if the shared state can hold it.
 */
data class StoredProperty(val field: FieldEmbedding?, val valueOn: (Exp) -> Exp)

/**
 * The stored properties of the objects of the class [type], which is always shared: its [fields] and those of its superclasses, the
 * [arrays] that it holds with the columns of their elements, its token [slot] and its owner [mark]. [names] are the `val`
 * properties that a rule about the object reads.
 */
data class AlwaysSharedShape(
    val type: ClassTypeEmbedding,
    val fields: List<FieldEmbedding>,
    val arrays: List<Pair<StoredProperty, ElementColumn>>,
    val slot: FieldEmbedding?,
    val mark: ((Exp) -> Exp)?,
    val names: Set<SymbolicName>,
)

/** The tokens and owner marks in the shared state of a program. */
class OwnerMarkState {
    /** Whether the program has a column for the token slots. */
    var used: Boolean = false
        private set

    fun use() {
        used = true
    }

    val slots = linkedSetOf<FieldEmbedding>()
    val constructed = linkedSetOf<ClassTypeEmbedding>()
    val shapes = linkedMapOf<ClassTypeEmbedding, AlwaysSharedShape>()

    /** The runtime types of the classes in the program whose objects have no owner mark. */
    val unmarkedClasses = linkedSetOf<Exp>()

    val column = Field(SharedTokenName, FieldMapDomain.mapType, includeInShortDump = true)

    val domain: OwnerMarkDomain
        get() = OwnerMarkDomain(
            (RuntimeTypeDomain.primitiveTypeInjections.map { it.typeFunction() } + RuntimeTypeDomain.unitType() + unmarkedClasses).distinct(),
        )

    /** Whether some object holds [token] in its token slot. */
    fun live(token: Exp, pos: Position = Position.NoPosition): Exp = Exp.Not(isDead(token, pos), pos)

    private fun isDead(token: Exp, pos: Position): Exp {
        val slots = SharedStateDomain.root().fieldAccess(column, pos)
        val holder = HolderDomain.holder.toFuncApp(listOf(token), pos)
        return Exp.Or(token eq RuntimeTypeDomain.nullValue(), FieldMapDomain.select(slots, holder, pos = pos) ne token, pos)
    }

    /** Whether the owner mark of [value] is not [live]. */
    fun frozen(value: Exp, pos: Position = Position.NoPosition): Exp = isDead(OwnerMarkDomain.mark(value), pos)

    /** What an object may store: a [child] that is [frozen] or has the owner mark of [parent]. */
    fun mayStore(parent: Exp, child: Exp): Exp = Exp.Or(frozen(child), OwnerMarkDomain.mark(child) eq OwnerMarkDomain.mark(parent))
}

/** Adds to the shared state of a program the rules about the classes that are always shared. */
internal class OwnerMarkEncoding(private val program: ProgramConversionContext) {
    private val session = program.session
    private val columns: SharedColumns get() = program.typeResolver.sharedColumns
    private val classes = linkedMapOf<ClassTypeEmbedding, FirRegularClassSymbol>()

    fun registerType(type: ClassTypeEmbedding, symbol: FirRegularClassSymbol) {
        if (symbol.isAlwaysShared(session)) classes[type] = symbol
        if (symbol.classKind != ClassKind.INTERFACE && symbol.isFinal && !symbol.isMarked(session)) columns.marks.unmarkedClasses += type.runtimeType
    }

    /** Adds the rules about each class of which the program uses a column, or an owner mark or token of any class. */
    fun prepare() {
        while (true) {
            val (type, symbol) = classes.entries.firstOrNull { (type, symbol) -> type !in columns.marks.shapes && isUsed(type, symbol) } ?: return
            addRules(type, symbol)
        }
    }

    private fun isUsed(type: ClassTypeEmbedding, symbol: FirRegularClassSymbol): Boolean =
        columns.marks.used || type in columns.marks.constructed || symbol.storedProperties().any { property ->
            stored(property).field?.let(columns::tracks) == true || property.isHeldArray(session) && columns.tracksElements(elementColumn(property))
        }

    private fun FirRegularClassSymbol.storedProperties(): List<FirPropertySymbol> =
        declaredProperties.filter { it.isGuaranteedDefault(session) }

    private fun FirRegularClassSymbol.superclassChain(): Sequence<FirRegularClassSymbol> = generateSequence(this) { cls ->
        cls.resolvedSuperTypes.firstNotNullOfOrNull { type -> type.toRegularClassSymbol(session)?.takeIf { it.classKind == ClassKind.CLASS } }
    }

    private fun elementColumn(array: FirPropertySymbol) =
        ElementColumn(PrimitiveArrayEmbedding.of(program.embedType(array.resolvedReturnType).pretype), held = true)

    private fun stored(property: FirPropertySymbol): StoredProperty = when (val getter = program.embedProperty(property).getter) {
        is BackingFieldGetter -> StoredProperty(getter.field.takeIf { it.containingClass != null }) { Exp.FieldAccess(it, getter.field.toViper()) }
        is UniqueValGetter -> StoredProperty(null) { getter.step.valueOf(it, Position.NoPosition) }
        is CustomGetter -> StoredProperty(null) { getter.getterMethod.toFuncApp(listOf(it), Position.NoPosition) }
        else -> StoredProperty(null) { it }
    }

    private fun addRules(type: ClassTypeEmbedding, symbol: FirRegularClassSymbol) {
        columns.marks.use()
        val properties = symbol.storedProperties()
        val mark = properties.firstOrNull { it.isOwnerMark(session) }
        val slot = properties.firstOrNull { it.isTokenSlot(session) }
        val inherited = symbol.superclassChain().flatMap { it.storedProperties() }.toList()
        val rules = listOfNotNull(mark?.let { markRule(type, it) }, slot?.let { slotRule(type, it) }) +
            if (mark == null) emptyList() else properties.filter { it != mark && it != slot }.mapNotNull { storeRule(type, it) }
        columns.marks.shapes[type] = AlwaysSharedShape(
            type,
            inherited.mapNotNull { stored(it).field },
            inherited.filter { it.isHeldArray(session) }.map { stored(it) to elementColumn(it) },
            slot?.let { stored(it).field }, mark?.let { stored(it).valueOn }, rules.flatMap { it.otherNames }.toSet(),
        )
        rules.forEach(columns::addLaw)
    }

    private fun proof(property: FirPropertySymbol) = SourceRole.Proof(KotlinCondition.ProofClause.OWNER_MARK, property)

    private fun markRule(type: ClassTypeEmbedding, mark: FirPropertySymbol): SharedLaw {
        val subject = SharedColumns.lawSubject.use()
        val value = stored(mark).valueOn(subject)
        val markOf = OwnerMarkDomain.mark(subject)
        return SharedLaw(proof(mark), type, emptySet(), markOf eq value, triggers = listOf(markOf, value))
    }

    private fun slotRule(type: ClassTypeEmbedding, slot: FirPropertySymbol): SharedLaw {
        val subject = SharedColumns.lawSubject.use()
        val field = stored(slot).field!!
        val token = columns.stored(subject, field, Position.NoPosition)
        return SharedLaw(proof(slot), type, setOf(field), Exp.And(token isOf field.type.runtimeType, HolderDomain.holder(token) eq subject))
    }

    /** What an object may store in [property], and that it alone holds its array there; `null` when neither says anything. */
    private fun storeRule(type: ClassTypeEmbedding, property: FirPropertySymbol): SharedLaw? {
        val subject = SharedColumns.lawSubject.use()
        val stored = stored(property)
        if (property.isHeldArray(session)) return arrayRule(type, property, stored)
        if (property.resolvedReturnType.scopeUniqueness == Uniqueness.Unique || !property.resolvedReturnType.mayBeMarked()) return null
        val value = stored.field?.let { columns.valueOf(subject, it, Position.NoPosition) } ?: stored.valueOn(subject)
        return SharedLaw(
            proof(property), type, setOfNotNull(stored.field), columns.marks.mayStore(subject, value), dependsOnTokens = true,
            triggers = listOf(value).filter { stored.field == null },
            otherNames = setOf(program.embedProperty(property).let { (it.getter as? CustomGetter)?.getterMethod?.name }).filterNotNull().toSet(),
        )
    }

    private fun arrayRule(type: ClassTypeEmbedding, property: FirPropertySymbol, stored: StoredProperty): SharedLaw {
        val subject = SharedColumns.lawSubject.use()
        val array = stored.field?.let { columns.valueOf(subject, it, Position.NoPosition) } ?: stored.valueOn(subject)
        val column = elementColumn(property)
        val held = listOf(HeldRead(property, column, array, program.embedType(property.resolvedReturnType).runtimeType))
        val element = property.resolvedReturnType.typeArguments.singleOrNull()?.type
        val fields = setOfNotNull(stored.field)
        if (column.arrayClass != null || element?.mayBeMarked() == false) return SharedLaw(proof(property), type, fields, Exp.BoolLit(true), held)
        val elementType = element?.let(program::embedType) ?: buildType { nullableAny() }
        val elements = columns.elementsOf(array, column, Position.NoPosition)
        val stores = Exp.forall(domainVar("index", Type.Int)) { index ->
            val value = simpleTrigger { Exp.SeqIndex(elements, index) }
            assumption { Exp.And(Exp.LeCmp(Exp.IntLit(0), index), Exp.LtCmp(index, Exp.SeqLength(elements))) }
            columns.marks.mayStore(subject, columns.typedElement(value, elementType, Position.NoPosition))
        }
        return SharedLaw(proof(property), type, fields, stores, held, setOf(column to elementType), dependsOnTokens = true)
    }

    /** Whether a value of [this] type may have an owner mark. */
    private fun ConeKotlinType.mayBeMarked(): Boolean {
        if (!context(program.checkerContext) { carriesObject() } || isSomeFunctionType(session)) return false
        val symbol = toRegularClassSymbol(session) ?: return true
        return !symbol.isFinal || symbol.isMarked(session)
    }
}

/** Whether the caller shares the object that a call of [this] constructor returns: its class is always shared. */
internal val NamedFunctionSignature.sharesConstructed: Boolean
    get() = (symbol as? FirConstructorSymbol)?.let { it.constructsAlwaysShared(it.moduleData.session) } == true

/** Whether [this] is a property of a class with an owner mark. */
internal fun FirPropertySymbol.isInMarkedClass(): Boolean =
    (getContainingClassSymbol() as? FirRegularClassSymbol)?.isMarked(moduleData.session) == true

/** Whether a write to [this] property of a shared object has to respect the rules about owner marks and tokens. */
internal fun FirPropertySymbol.hasOwnerMarkRules(): Boolean = isInMarkedClass() || isTokenSlot(moduleData.session)

/** The property of a class with an owner mark that holds the array which [receiver] denotes. */
internal fun StmtConversionContext.markedHolder(receiver: FirExpression): FirPropertySymbol? =
    (receiver.heldArraySymbol(session) as? FirPropertySymbol)?.takeIf { it.isInMarkedClass() }

/** Records that [call] of [constructor] creates an object, if its class is always shared. */
internal fun StmtConversionContext.recordAlwaysSharedConstruction(call: FirFunctionCall, constructor: FirConstructorSymbol) {
    if (!constructor.constructsAlwaysShared(session)) return
    (embedType(call).pretype as? ClassTypeEmbedding)?.let(typeResolver.sharedColumns::recordConstruction)
}

/** Converts [call] when it is `live(token)` or `frozen(value)` of `formver.annotations`; `null` for any other call. */
internal fun StmtConversionContext.convertOwnerMarkQuery(call: FirFunctionCall, symbol: FirCallableSymbol<*>): ExpEmbedding? {
    val function = symbol as? FirFunctionSymbol<*> ?: return null
    val kind = OwnerMarkQuery.Kind.entries.firstOrNull { function.isFormverFunctionNamed(it.functionName) } ?: return null
    typeResolver.sharedColumns.marks.use()
    return evaluateOperands(listOf(operand(call.arguments.single(), expected = null)))
        .around { (subject) -> OwnerMarkQuery(subject, kind) }
}
