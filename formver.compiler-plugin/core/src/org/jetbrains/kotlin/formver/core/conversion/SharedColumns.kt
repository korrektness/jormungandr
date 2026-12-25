/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.formver.core.isMapEntryObserver
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.formver.uniqueness.plugin.isFixed
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerMark
import org.jetbrains.kotlin.formver.uniqueness.plugin.isTokenSlot
import org.jetbrains.kotlin.fir.isIntersectionOverride
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.fir.symbols.impl.FirFieldSymbol
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.intrinsics.plugin.primitiveArrayClassIds
import org.jetbrains.kotlin.formver.core.domains.ElementMapDomain
import org.jetbrains.kotlin.formver.core.domains.FieldMapDomain
import org.jetbrains.kotlin.formver.core.domains.HolderDomain
import org.jetbrains.kotlin.formver.core.domains.PublishedDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.domains.SharedStateDomain
import org.jetbrains.kotlin.formver.core.domains.domainVar
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveFieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.ArrayBulkUpdate
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.AnyTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionContract
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.ArrayIndexOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.ForgetSharedState
import org.jetbrains.kotlin.formver.core.embeddings.expression.GenericArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.PrimitiveArrayGet
import org.jetbrains.kotlin.formver.core.embeddings.expression.While
import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.GetterEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnmodeledEffect
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.isArray
import org.jetbrains.kotlin.formver.core.isManual
import org.jetbrains.kotlin.formver.core.names.SharedColumnName
import org.jetbrains.kotlin.formver.core.names.SharedTokenName
import org.jetbrains.kotlin.formver.core.names.SpecialFieldName
import org.jetbrains.kotlin.formver.core.names.SharedPublishedName
import org.jetbrains.kotlin.formver.core.purity.checkReadOnlyVarReads
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.ast.Domain
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Field
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.UserFunction
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.viper.ast.ne
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * How an access of a property relates to the shared state. [COLUMN]: the receiver is an object the function does not own,
 * and the shared state holds the property's value on it until a write to the property or code that may write it.
 * [VOLATILE]: the access may run code of the program or make writes of other threads visible, so it forgets the shared
 * state, whether or not the function owns the receiver.
 */
enum class SharedAccess { COLUMN, VOLATILE }

/**
 * The columns of a program, which are fields of the object `sharedRoot()`: for each `var` property that the program reads
 * on an object it does not own, one that maps every object to the property's value on it, and for each array class of
 * which it reads elements of an array it does not own by index or searches such an array, one that maps every array to its
 * elements. Held arrays have columns of their own. A program with no such read has no columns. An array class is given by its
 * embedding, or by `null` for `Array<T>`. A property has one column, named after its original declaration, whatever type an
 * access goes through.
 *
 * The [laws] of a program are the class laws over these properties. They hold for every shared object of their class
 * wherever other code may run. One more field of `sharedRoot()` holds the set of the objects that a shared path has
 * reached; the laws of an object outside it, such as one under construction, are unknown.
 */
class SharedColumns(private val isSubtype: (ClassTypeEmbedding, ClassTypeEmbedding) -> Boolean) {
    companion object {
        /** The object that [SharedLaw.condition] is about. */
        val lawSubject = domainVar("sharedObject", Type.Ref)
    }

    private val read = linkedMapOf<SymbolicName, FieldEmbedding>()
    private val writes = mutableListOf<Pair<FieldEmbedding, KtSourceElement?>>()
    private val elementTypes = linkedMapOf<ElementColumn, MutableSet<Exp>>()
    private val elementWrites = mutableListOf<Pair<ElementColumn, KtSourceElement?>>()

    /**
     * Whether the shared state has a version, which every write and every point that forgets the shared state makes unknown.
     * The functions in [TypeResolver.stateReaders] read it.
     */
    var hasVersion: Boolean = false

    private val versionField = Field(SpecialFieldName("sharedVersion"), Type.Int, includeInShortDump = true)

    /** The version of the shared state. */
    val version: Exp get() = SharedStateDomain.root().fieldAccess(versionField)

    /** A parameter that takes [version]. */
    val versionDecl: Declaration.LocalVarDecl get() = Declaration.LocalVarDecl(versionField.name, Type.Int)

    /** [permission] to the version of the shared state, or `null` when it has none. */
    fun versionAccess(permission: PermExp): Exp? =
        if (hasVersion) SharedStateDomain.root().fieldAccessPredicate(versionField, permission) else null

    /** That the shared state has the version that it had on entry, if it has one. */
    fun unchangedVersion(): List<Exp> =
        if (hasVersion) listOf(version eq Exp.Old(version)) else emptyList()

    private fun elementField(elements: ElementColumn) =
        Field(elements.columnName, ElementMapDomain.mapType, includeInShortDump = true)

    /** The array classes whose elements have a column. */
    val elementClasses: Set<PrimitiveArrayEmbedding?>
        get() = elementTypes.keys.mapTo(linkedSetOf()) { it.arrayClass }

    /** Whether [elements] is a column of the program. */
    fun tracksElements(elements: ElementColumn): Boolean = elements in elementTypes

    private val knownLaws = mutableListOf<SharedLaw>()

    /** The class laws given to [addLaw]. */
    val laws: List<SharedLaw>
        get() = knownLaws

    /** Whether a converted body writes a law-bound property of a shared object. */
    var hasLawWrites: Boolean = false
        private set

    /** Gives a column to the law-bound [field], which a converted body writes on an object the function does not own. */
    fun recordLawWrite(field: FieldEmbedding) {
        hasLawWrites = true
        track(field)
    }

    /** The tokens and owner marks in the shared state. */
    val marks = OwnerMarkState()

    /** Records that a converted body creates an object of the class [type], which is always shared. */
    fun recordConstruction(type: ClassTypeEmbedding) {
        hasLawWrites = true
        marks.constructed += type
    }

    private fun track(field: FieldEmbedding) {
        if (field.isTokenSlot) {
            marks.slots += field
            marks.use()
        } else read.putIfAbsent(field.columnName, field)
    }

    /** Gives a column to the held elements, which a converted body writes on an object the function does not own. */
    fun recordHeldWrite(elements: ElementColumn) {
        hasLawWrites = true
        elementTypes.getOrPut(elements) { linkedSetOf() }
    }

    /** Gives a column to what the `@Pure` functions that take [pictures] read on objects they do not own. */
    fun recordPictured(pictures: Pictures) {
        pictures.allFields.forEach(::track)
        pictures.elements.forEach { (elements, types) -> types.forEach { recordElements(elements, it) } }
    }

    fun addLaw(law: SharedLaw) {
        law.fields.forEach(::track)
        law.elementReads.forEach { (elements, type) -> recordElements(elements, type) }
        law.held.forEach { elementTypes.getOrPut(it.column) { linkedSetOf() } }
        knownLaws += law
    }

    /** The column that holds the elements of the array of [field], when a law reads them. */
    fun lawElementsOf(field: FieldEmbedding): ElementColumn? {
        val property = field.symbol?.unwrapFakeOverrides()
        return laws.firstNotNullOfOrNull { law -> law.held.firstOrNull { it.property == property }?.column }
    }

    /** Whether a law reads the column [elements]. */
    fun isLawBound(elements: ElementColumn): Boolean = laws.any { law -> law.held.any { it.column == elements } }

    private val FieldEmbedding.column: Field
        get() = Field(columnName, FieldMapDomain.mapType, includeInShortDump = true)

    /** Gives a column to each property, and to array elements, that [exp] or the invariants of a loop in it read on an object the function does not own. */
    fun recordReads(exp: ExpEmbedding) {
        for (node in exp.subtree()) {
            node.picturedRead()?.let(storedReads::add)
            recordRead(node)
        }
    }

    private fun recordRead(node: ExpEmbedding) {
        when (node) {
            is FieldAccess -> if (node.sharedAccess == SharedAccess.COLUMN || node.field.isLibraryState) track(node.field)
            is PrimitiveFieldAccess -> if (node.field.isLibraryState) track(node.field)
            is While -> node.invariants.forEach(::recordReads)
            is GenericArrayGet -> if (!node.receiverOwned && node.type.isElementColumnType)
                recordElements(ElementColumn(null, node.held), node.type)
            is PrimitiveArrayGet -> if (!node.receiverOwned) recordElements(ElementColumn(node.kind, node.held), node.type)
            is ArrayIndexOf -> if (!node.receiverOwned)
                recordElements(ElementColumn(node.arrayClass, held = false), node.elementType)
            is ArrayBulkUpdate -> if (!node.arrayOwned && node.arrayHeld)
                elementTypes.getOrPut(ElementColumn(node.primitive, held = true)) { linkedSetOf() }
            else -> {}
        }
    }

    private fun recordElements(elements: ElementColumn, type: TypeEmbedding) {
        elementTypes.getOrPut(elements) { linkedSetOf() } += type.runtimeType
    }

    /** Records a write at [source] to elements of a shared array, which has no effect in the program unless [elements] is a column. */
    fun recordElementWrite(elements: ElementColumn, source: KtSourceElement?) {
        elementWrites += elements to source
    }

    /** Records a write to [field] at [source] that has no effect in the program unless [field] has a column. */
    fun recordWrite(field: FieldEmbedding, source: KtSourceElement?) {
        writes += field to source
    }

    /** The sources of the writes given to [recordWrite] and [recordElementWrite] whose target has no column. */
    val droppedWrites: List<KtSourceElement?>
        get() = writes.filterNot { (field, _) -> tracks(field) }.map { it.second } +
            elementWrites.filterNot { (elements, _) -> tracksElements(elements) }.map { it.second }

    fun tracks(field: FieldEmbedding): Boolean = if (field.isTokenSlot) marks.used else field.columnName in read

    val properties: List<FirPropertySymbol>
        get() = (read.values + marks.slots).mapNotNull { it.symbol }

    val fields: List<Field>
        get() = programFields + libraryFields + listOfNotNull(versionField.takeIf { hasVersion })

    /** The properties of the program's own classes that have a column. */
    private val programProperties: List<FieldEmbedding>
        get() = read.values.filterNot { it.isLibraryState }

    private val libraryFields: List<Field>
        get() = read.values.filter { it.isLibraryState }.map { it.column }

    /** The [fields] that hold what the program's code writes to single objects, which exclude the properties of library objects. */
    val programFields: List<Field>
        get() = programProperties.map { it.column } + elementTypes.keys.map(::elementField) +
            listOfNotNull(marks.column.takeIf { marks.used }, publishedField.takeIf { laws.isNotEmpty() })

    val domains: List<Domain>
        get() = if (fields.isEmpty()) emptyList() else listOfNotNull(
            FieldMapDomain.takeIf { read.isNotEmpty() || marks.used }, ElementMapDomain.takeIf { elementTypes.isNotEmpty() },
            SharedStateDomain(((read.values + marks.slots).map { it.type.runtimeType } + elementTypes.values.flatten()).distinct()),
            PublishedDomain.takeIf { laws.isNotEmpty() }, HolderDomain.takeIf { marks.used || knowsHolders },
            marks.domain.takeIf { marks.used },
        )

    /** Full permission to every column. A method that takes and returns it may change any of them. */
    val permissions: List<Exp>
        get() = fields.map { SharedStateDomain.root().fieldAccessPredicate(it, PermExp.FullPerm()) }

    private val publishedField = Field(SharedPublishedName, PublishedDomain.setType, includeInShortDump = true)

    /** The set of the objects that a shared path has reached, or `null` when the program has no [laws]. */
    fun published(pos: Position = Position.NoPosition): Exp? =
        if (laws.isEmpty()) null else SharedStateDomain.root().fieldAccess(publishedField, pos)

    /**
     * That each law holds for every object that a shared path has reached, and [lawConsequences]. A failure of a law names it.
     */
    fun lawConditions(pos: Position = Position.NoPosition): List<Exp> =
        laws.map { condition(it, pos, Position.NoPosition) } + lawConsequences

    /**
     * That the tree of every object that a shared path has reached is lawful, if a function of the program requires that.
     * It follows where all [laws] hold, since a shared object refers only to objects that are shared.
     */
    var lawfulTrees: Exp? = null
        private set

    private val storedReads = mutableListOf<PicturedRead>()

    /**
     * That a shared path has reached what an object that one has reached refers to, for each stored property and held array that
     * the program reads. Empty unless a function requires class laws of its arguments. Like [lawfulTrees], it holds where all [laws] hold.
     */
    private var publishedReferences: List<Exp> = emptyList()

    /** The classes, besides those with [laws], whose objects [lawConsequences] is about. */
    private var consequenceSubjects: List<ClassTypeEmbedding> = emptyList()

    private var functionsRequireLaws = false

    /** What the program assumes of the shared state where all [laws] hold. */
    val lawConsequences: List<Exp>
        get() = publishedReferences + listOfNotNull(lawfulTrees)

    /** Has the shared state give [lawConsequences] for what [pictures] require. */
    fun recordLawConsequences(pictures: Pictures) {
        lawfulTrees = pictures.lawfulTrees(this)
        functionsRequireLaws = pictures.requiresLaws
        if (!functionsRequireLaws) return
        val roots = if (lawfulTrees == null) emptyList() else pictures.treeRoots
        val reads = readsToLawfulObjects(storedReads) { type, holders -> mayHaveLaws(type, roots + holders) }
        consequenceSubjects = roots + reads.holders()
        publishedReferences = publishedReferences(reads)
    }

    /**
     * The conditions of the laws that read a column in [writes], which lists written columns in order. A failure also names
     * the last write to a column that the law reads.
     */
    fun writtenLawConditions(writes: List<Pair<SymbolicName, Position>>, pos: Position): List<Exp> = laws.mapNotNull { law ->
        writes.lastOrNull { (column, _) -> law.reads(column) }?.let { (_, write) -> condition(law, pos, write) }
    }

    /** The conditions of the laws that a write to a token slot may affect. */
    fun tokenRuleConditions(): List<Exp> = laws.filter { it.dependsOnTokens }.map { condition(it, Position.NoPosition, Position.NoPosition) }

    private fun SharedLaw.reads(column: SymbolicName): Boolean =
        fields.any { it.columnName == column } || held.any { elementField(it.column).name == column } || column in otherNames

    /** The name of the column of [field]. */
    fun columnNameOf(field: FieldEmbedding): SymbolicName = field.columnName

    /** The name of the column [elements]. */
    fun columnNameOf(elements: ElementColumn): SymbolicName = elementField(elements).name

    private fun condition(law: SharedLaw, pos: Position, write: Position): Exp {
        val info = law.proof.copy(write = write).asInfo
        val subject = lawSubject.use()
        val holds = law.held.map { Exp.EqCmp(holderOf(it.array, pos), subject, pos) }
        return Exp.Forall(
            listOf(lawSubject.decl()),
            law.fields.map { Exp.Trigger(listOf(FieldMapDomain.select(columnOf(it, pos), subject))) } +
                law.held.map { Exp.Trigger(listOf(it.array)) } + law.triggers.map { Exp.Trigger(listOf(it)) },
            Exp.Implies(
                Exp.And(PublishedDomain.contains(published(pos)!!, subject), subject isOf law.owner.runtimeType),
                (listOf(law.condition) + holds).reduce { left, right -> Exp.And(left, right) }, pos, info,
            ),
            pos, info,
        )
    }

    /** The classes with laws of which no object of the final class [type] is an instance. */
    fun unrelatedLawOwners(type: ClassTypeEmbedding): List<ClassTypeEmbedding> = laws.map { it.owner }.distinct().filterNot { isSubtype(type, it) }

    /** Whether an object of one of the classes [first] and [second] may be one of the other. */
    fun mayBeInstance(first: ClassTypeEmbedding, second: ClassTypeEmbedding): Boolean = isSubtype(first, second) || isSubtype(second, first)

    /** Whether a law, or one of [lawConsequences], may be about a value of [type]. */
    fun mayHaveLaws(type: TypeEmbedding): Boolean = mayHaveLaws(type, consequenceSubjects)

    private fun mayHaveLaws(type: TypeEmbedding, subjects: List<ClassTypeEmbedding>): Boolean = when (val pretype = type.pretype) {
        is ClassTypeEmbedding -> (laws.map { it.owner } + subjects).any { mayBeInstance(pretype, it) }
        else -> functionsRequireLaws && pretype == AnyTypeEmbedding
    }

    /** Whether [law] is about every object of [type]. */
    fun holdsForAll(law: SharedLaw, type: TypeEmbedding): Boolean =
        (type.pretype as? ClassTypeEmbedding)?.let { isSubtype(it, law.owner) } == true

    /** Whether a law reads [field]. */
    fun isLawBound(field: FieldEmbedding): Boolean = laws.any { it.reads(field.columnName) }

    /** Whether a law relates the held arrays to the objects that hold them. */
    private val knowsHolders: Boolean
        get() = laws.any { it.held.isNotEmpty() }

    /** The object that a write to the elements of [array] in the column [elements] changes: the holder of a held array, where it is known. */
    fun changedBy(array: Exp, elements: ElementColumn): Exp = if (elements.held && knowsHolders) holderOf(array) else array

    /** The object that holds the held array [array]. */
    fun holderOf(array: Exp, pos: Position = Position.NoPosition): Exp = HolderDomain.holder.toFuncApp(listOf(array), pos)

    fun isPublished(value: Exp, pos: Position = Position.NoPosition): Exp = PublishedDomain.contains(published(pos)!!, value, pos = pos)

    private fun publishedValues(values: List<VariableEmbedding>): List<Exp> =
        values.filter { !it.isUnique && mayHaveLaws(it.type) }.map { isPublished(it.toLocalVarUse()) }

    /** What a method with parameters [formalArgs] knows of the shared state on entry. */
    fun entryState(formalArgs: List<VariableEmbedding>): List<Exp> = permissions + lawConditions() + publishedValues(formalArgs)

    /** What a method guarantees of the shared state on return, where [sharedResult] is its result unless the caller owns it. */
    fun exitState(sharedResult: VariableEmbedding?): List<Exp> = permissions + lawConditions() +
        listOfNotNull(published()?.let { PublishedDomain.grows(Exp.Old(it), it) }) + publishedValues(listOfNotNull(sharedResult))

    /** That a method leaves every column of [programFields] as it was on entry. This says nothing of the version, which writes to new objects change too. */
    fun unchanged(): List<Exp> = programFields.map { SharedStateDomain.root().fieldAccess(it) }.map { it eq Exp.Old(it) }

    /** The columns that hold properties of the program's classes, tokens and elements, and the version. */
    val values: List<Exp.FieldAccess>
        get() = (fields - publishedField - libraryFields.toSet()).map { SharedStateDomain.root().fieldAccess(it) }

    /**
     * The columns that hold properties of the program's classes, tokens and elements, each with a function that says of a later state that every object
     * keeps its entry unless it is one of the given objects. The function takes the column of the earlier state. An object
     * is left out where its type shows that it has no entry: an array has no properties, and an object of a type that
     * [isClass], a class other than `Any`, is no array.
     */
    fun frames(isClass: (TypeEmbedding) -> Boolean): List<Pair<Exp.FieldAccess, (before: Exp, changed: List<ChangedObject>) -> Exp>> =
        (programProperties.map { it.column } + listOfNotNull(marks.column.takeIf { marks.used })).map { field ->
            val column = SharedStateDomain.root().fieldAccess(field)
            column to { before: Exp, changed: List<ChangedObject> ->
                Exp.forall(lawSubject) { subject ->
                    val value = simpleTrigger { FieldMapDomain.select(column, subject) }
                    changed.filterNot { it.type.isArray }.forEach { assumption { subject ne it.value } }
                    value eq FieldMapDomain.select(before, subject)
                }
            }
        } + elementTypes.keys.filter { !it.held || knowsHolders }.map { elements ->
            val column = elementColumn(elements, Position.NoPosition)
            column to { before: Exp, changed: List<ChangedObject> ->
                Exp.forall(lawSubject) { array ->
                    val value = simpleTrigger { ElementMapDomain.select(column, array) }
                    changed.filter { it.type.isArray && !elements.held && PrimitiveArrayEmbedding.of(it.type.pretype) == elements.arrayClass ||
                        !it.type.isArray && (elements.held || !isClass(it.type)) }
                        .forEach { assumption { changedBy(array, elements) ne it.value } }
                    value eq ElementMapDomain.select(before, array)
                }
            }
        }

    /** The value of the column of [field]. */
    fun columnOf(field: FieldEmbedding, pos: Position): Exp.FieldAccess = SharedStateDomain.root().fieldAccess(field.column, pos)

    /** The value of [field] on [receiver]. */
    fun valueOf(receiver: Exp, field: FieldEmbedding, pos: Position): Exp =
        field.sharedValue(stored(receiver, field, pos), pos)

    /** What the column of [field] holds for [receiver], whose type is not known in Viper. */
    fun stored(receiver: Exp, field: FieldEmbedding, pos: Position): Exp =
        FieldMapDomain.select(columnOf(field, pos), receiver, pos = pos)

    /** Sets [field] on [receiver] to [value]. */
    fun write(receiver: Exp, field: FieldEmbedding, value: Exp, pos: Position): Stmt =
        Stmt.FieldAssign(columnOf(field, pos), FieldMapDomain.update(columnOf(field, pos), receiver, value, pos = pos), pos)

    /** The value of the column [elements]. */
    fun elementColumn(elements: ElementColumn, pos: Position): Exp.FieldAccess =
        SharedStateDomain.root().fieldAccess(elementField(elements), pos)

    /** The elements of the shared [array] in the column [elements], boxed for a primitive array. */
    fun elementsOf(array: Exp, elements: ElementColumn, pos: Position): Exp =
        ElementMapDomain.select(elementColumn(elements, pos), array, pos = pos)

    /** Element [index] of the shared [array] as a value of [type], or `null` when the program has no column [elements]. */
    fun elementOf(array: Exp, elements: ElementColumn, index: Exp, type: TypeEmbedding, pos: Position): Exp? =
        if (!tracksElements(elements) || !type.isElementColumnType) null
        else typedElement(Exp.SeqIndex(elementsOf(array, elements, pos), index, pos), type, pos)

    /** [element] of a sequence that [elementsOf] gives as a value of [type]. */
    fun typedElement(element: Exp, type: TypeEmbedding, pos: Position): Exp =
        SharedStateDomain.coerce(element, type.runtimeType, pos = pos)

    /** Sets all elements of the shared [array] in the column [elements] to [newElements], a sequence of its length. */
    fun writeElements(array: Exp, elements: ElementColumn, newElements: Exp, pos: Position): Stmt = Stmt.FieldAssign(
        elementColumn(elements, pos), ElementMapDomain.update(elementColumn(elements, pos), array, newElements, pos = pos), pos,
    )

    /** [sizeFunction], the length of an array, with its relation to the lengths in the columns for elements. */
    fun withElementCount(sizeFunction: UserFunction): UserFunction =
        if (elementTypes.isEmpty()) sizeFunction
        else sizeFunction.copy(posts = sizeFunction.posts +
            (Exp.Result(Type.Int) eq ElementMapDomain.arrayLength(sizeFunction.formalArgs.single().let { Exp.LocalVar(it.name, it.type) })))
}

/** A column for array elements: of [arrayClass], or of `Array<T>` when it is `null`. [held] arrays have a column of their own. */
data class ElementColumn(val arrayClass: PrimitiveArrayEmbedding?, val held: Boolean = false)

/** The name of [this] column. */
internal val ElementColumn.columnName: SymbolicName
    get() = SpecialFieldName("shared${if (held) "Held" else ""}${arrayClass.simpleName}Elements")

/** Whether [this] is the backing field of a token slot. */
internal val FieldEmbedding.isTokenSlot: Boolean
    get() = symbol?.let { it.isTokenSlot(it.moduleData.session) } == true

/** Whether [this] holds the state of library objects, which library code can change without running code of the program. */
internal val FieldEmbedding.isLibraryState: Boolean
    get() = accessPolicy == AccessPolicy.SHARED_STATE

/** The name of the column for the property with [this] backing field. All token slots share one. */
internal val FieldEmbedding.columnName: SymbolicName
    get() = if (isTokenSlot) SharedTokenName else SharedColumnName(containingClass?.name ?: name, name)

/** The Kotlin name of an array class, which is `null` for `Array<T>`. */
internal val PrimitiveArrayEmbedding?.simpleName: String
    get() = (this?.classId ?: GenericArrayEmbedding.classId).shortClassName.asString()

/** Whether an element of this static type of a shared array is read from a column. `Nothing` has no values. */
internal val TypeEmbedding.isElementColumnType: Boolean
    get() = pretype != NothingTypeEmbedding || isNullable

/**
 * How an access of [property], declared as [declaration], on [receiver] at [element] relates to the shared state, or
 * `null` when it neither forgets the shared state nor reads or writes a value of the program's classes there: the function owns
 * [receiver], the property is a `val` or `@Pure`, its field [hasNoColumn], [element] [runsOnlyLibraryCode], or [receiver] is one of the [StmtConversionContext.libraryEntries]. An access through an owned [receiver] uses no value of
 * the shared state, but may forget it. An access that is not recognised forgets it.
 */
internal fun StmtConversionContext.sharedAccess(
    element: FirElement, receiver: FirExpression, property: PropertyEmbedding, declaration: FirPropertySymbol,
): SharedAccess? {
    val owned = ownershipBefore(element, receiver) == Ownership.Owned
    if ((element as? FirQualifiedAccessExpression)?.runsOnlyLibraryCode(session) == true) return null
    if (receiver.toResolvedCallableSymbol(session) in libraryEntries && declaration.isMapEntryObserver(session)) return null
    if (!declaration.accessKeepsSharedState(session, receiverOwned = owned)) return SharedAccess.VOLATILE
    if (owned || declaration.isFixed(session) || declaration.isPure(session)) return null
    val field = (property.getter as? BackingFieldGetter)?.field ?: return SharedAccess.VOLATILE
    return when {
        field.hasNoColumn(session) -> null
        field.symbol?.origin == FirDeclarationOrigin.Source -> SharedAccess.COLUMN
        else -> SharedAccess.VOLATILE
    }
}

/**
 * How an access of the backing field of [property] on the shared `this` of its accessor relates to the shared state, or
 * `null` when it does not.
 */
internal fun StmtConversionContext.sharedBackingFieldAccess(property: FirPropertySymbol, field: FieldEmbedding): SharedAccess? = when {
    property.synchronizesThreads(session) -> SharedAccess.VOLATILE
    property.isVal || field.hasNoColumn(session) || property.origin != FirDeclarationOrigin.Source -> null
    else -> SharedAccess.COLUMN
}

/**
 * The getter of the backing field of [symbol], whose embedding is [embedding], and how a read on [receiver] at [element]
 * through it relates to the shared state; `null` where a read calls the property's own getter. A read on an object the
 * function does not own uses the backing field when the property [isReadFromStorage] and is not an owner mark, whose getter
 * says what the rules about marks use.
 */
internal fun StmtConversionContext.storedRead(
    element: FirElement, receiver: FirExpression, embedding: PropertyEmbedding, symbol: FirPropertySymbol,
): Pair<GetterEmbedding, SharedAccess>? {
    val original = symbol.unwrapSubstitutionOverrides()
    if (embedding.getter !is CustomGetter || original.isOwnerMark(session)) return null
    if (!original.isReadFromStorage(session) || ownershipBefore(element, receiver) == Ownership.Owned) return null
    val field = embedBackingField(original)
    return if (field.hasNoColumn(session)) null else BackingFieldGetter(field) to SharedAccess.COLUMN
}

/**
 * Whether every read of [this] `var` takes its value from the backing field although a setter has a body: the getter is
 * the default one, nothing overrides or delegates the property, and no read sees a write of another thread.
 */
@OptIn(SymbolInternals::class)
private fun FirPropertySymbol.isReadFromStorage(session: FirSession): Boolean =
    isVar && origin == FirDeclarationOrigin.Source && !hasDelegate && fir.getter?.body == null && fir.backingField != null &&
        dispatchReceiverType != null && hasOneImplementation(session) && !synchronizesThreads(session)

/**
 * Whether no access of [this] field uses a column: it belongs to a `@Manual` class, to an `object` or an enum, or to a
 * property of type `Nothing`. The answer depends on the original declaration alone, so it is the same for every access.
 */
private fun FieldEmbedding.hasNoColumn(session: FirSession): Boolean {
    val owner = symbol?.getContainingClassSymbol() as? FirRegularClassSymbol ?: return false
    return accessPolicy == AccessPolicy.MANUAL || owner.isManual(session) || owner.classKind != ClassKind.CLASS ||
        type.pretype == NothingTypeEmbedding && !type.isNullable
}

private val volatileIds = listOf("kotlin.jvm.Volatile", "kotlin.concurrent.Volatile").map { ClassId.topLevel(FqName(it)) }
private val synchronizedId = ClassId.topLevel(FqName("kotlin.jvm.Synchronized"))

/** Whether the backing field of the original declaration of [this] property is marked `@Volatile`. */
@OptIn(SymbolInternals::class)
internal fun FirPropertySymbol.isVolatile(session: FirSession): Boolean {
    val original = unwrapSubstitutionOverrides()
    return volatileIds.any {
        original.hasAnnotation(it, session) || original.fir.backingField?.hasAnnotation(it, session) == true
    }
}

/** Whether an access of [this] property makes writes of other threads visible: it is `@Volatile` or an accessor is `@Synchronized`. */
fun FirPropertySymbol.synchronizesThreads(session: FirSession): Boolean =
    isVolatile(session) ||
        unwrapSubstitutionOverrides().let { listOfNotNull(it.getterSymbol, it.setterSymbol) }.any { it.isSynchronized(session) }

/**
 * [this] access of [property], with an effect on each read in a `@Pure` function if the read makes writes of other
 * threads visible, so that the function is reported as impure.
 */
internal fun PropertyAccessEmbedding.withThreadEffect(property: FirPropertySymbol, context: StmtConversionContext): PropertyAccessEmbedding {
    if (!context.signature.isPure || !property.synchronizesThreads(context.session)) return this
    val access = this
    return object : PropertyAccessEmbedding by access {
        override fun getValue(ctx: StmtConversionContext): ExpEmbedding = blockOf(UnmodeledEffect, access.getValue(ctx))
    }
}

/** The library classes whose properties are known to be stored and to have default accessors. */
private val storedLibraryClasses: Set<ClassId> = listOf(
    "String", "Array", "BooleanArray", "CharArray", "ByteArray", "ShortArray", "IntArray", "LongArray", "FloatArray", "DoubleArray",
    "Pair", "Triple", "Enum", "collections.IndexedValue", "ranges.IntProgression", "ranges.LongProgression", "ranges.CharProgression",
).map { ClassId.topLevel(FqName("kotlin.$it")) }.toSet()

/**
 * The properties of bundled models that run no code of the program on an owned receiver, which is an object of a library
 * class because the program constructs the objects of its own collection classes as shared.
 */
private val ownedModelProperties: Set<CallableId> = FqName("kotlin.collections").let { collections ->
    listOf("Collection", "List", "Set", "Map", "ArrayDeque")
        .map { CallableId(ClassId(collections, Name.identifier(it)), Name.identifier("size")) }.toSet() +
        listOf("lastIndex", "indices").map { CallableId(collections, Name.identifier(it)) }
}

/** The Java fields that are not final but known not to be volatile. */
private val plainJavaFields: Set<CallableId> =
    setOf(CallableId(ClassId.topLevel(FqName("java.util.AbstractList")), Name.identifier("modCount")))

/**
 * Whether an access of [this] property or Java field is known to run no code of the program and to see no write of
 * another thread, whatever the runtime class of its receiver. An access it does not recognise forgets the shared
 * state, except a [storedRead]. It recognises a stored property of the program with default accessors that
 * nothing overrides or delegates, an abstract property whose [storedSealedImplementations] are such properties, a `@Pure` property of the program that nothing overrides or delegates, a Java
 * field that is final or one of [plainJavaFields], a property that [keepsSharedState], and the properties of [storedLibraryClasses]. Where [receiverOwned] says
 * that the function owns the receiver, it also recognises [ownedModelProperties] and a stored property that is
 * `@Volatile` or has a `@Synchronized` default accessor, since no other thread reaches the object. A property that is
 * inherited from a generic class or read through a type argument is judged by its original declaration.
 */
internal fun FirCallableSymbol<*>.accessKeepsSharedState(session: FirSession, receiverOwned: Boolean = false): Boolean {
    if (this is FirFieldSymbol) return isVal || unwrapFakeOverrides().callableId in plainJavaFields
    if (this !is FirPropertySymbol) return false
    val original = unwrapSubstitutionOverrides()
    if (original != this) return original.accessKeepsSharedState(session, receiverOwned)
    if (receiverOwned && isGuaranteedDefault(session)) return true
    if (synchronizesThreads(session)) return false
    if (!isLibraryDeclaration()) return isGuaranteedDefault(session) ||
            storedSealedImplementations(session) != null || isPure(session) && hasOneImplementation(session)
    val id = unwrapFakeOverrides().callableId
    return keepsSharedState() || id?.classId in storedLibraryClasses || receiverOwned && id in ownedModelProperties
}

internal fun FirPropertySymbol.hasOneImplementation(session: FirSession): Boolean {
    val finalMember = isFinal || dispatchReceiverType?.toRegularClassSymbol(session)?.isFinal == true
    return finalMember && !isIntersectionOverride && unwrapFakeOverrides().origin !is FirDeclarationOrigin.Delegated
}

/** Whether [this] function is marked `@Synchronized`, so that it holds a monitor while it runs. */
fun FirFunctionSymbol<*>.isSynchronized(session: FirSession): Boolean = hasAnnotation(synchronizedId, session)

private val valueClassIds: Set<ClassId> = setOf(
    StandardClassIds.Boolean, StandardClassIds.Char, StandardClassIds.Byte, StandardClassIds.Short, StandardClassIds.Int,
    StandardClassIds.Long, StandardClassIds.Float, StandardClassIds.Double, StandardClassIds.UByte, StandardClassIds.UShort,
    StandardClassIds.UInt, StandardClassIds.ULong, StandardClassIds.String, StandardClassIds.Unit,
)

/** Whether [this] is a type of values on which `==` runs no code of the program. */
internal val ConeKotlinType.isPlainValue: Boolean
    get() = (this as? ConeClassLikeType)?.lookupTag?.classId in valueClassIds

private val valuePackages = listOf("kotlin", "kotlin.math", "kotlin.ranges", "kotlin.text").map(::FqName)

private val zeroedArrayClassIds: Set<ClassId> = primitiveArrayClassIds + StandardClassIds.primitiveArrayTypeByElementType.values

/** Whether [this] is the constructor of a primitive array that takes only the size, such as `ByteArray(n)`. */
private fun FirConstructorSymbol.allocatesZeroedArray(): Boolean =
    callableId.classId in zeroedArrayClassIds &&
            (valueParameterSymbols.singleOrNull()?.resolvedReturnType as? ConeClassLikeType)?.lookupTag?.classId == StandardClassIds.Int

/**
 * Whether [this] is a library callable that runs no code of the program and so keeps the shared state. It is a
 * constructor that [allocatesZeroedArray], or a function or property that is top-level or final, in one of
 * [valuePackages], and whose receivers, parameters and result are values of [valueClassIds].
 */
internal fun FirCallableSymbol<*>.keepsSharedState(): Boolean {
    if (!isLibraryDeclaration()) return false
    if (this is FirConstructorSymbol) return allocatesZeroedArray()
    val id = callableId ?: return false
    if (id.packageName !in valuePackages || typeParameterSymbols.isNotEmpty()) return false
    if (contextParameterSymbols.isNotEmpty()) return false
    val parameters = (this as? FirFunctionSymbol<*>)?.valueParameterSymbols.orEmpty()
    if (parameters.any { it.isVararg }) return false
    val types = listOfNotNull(dispatchReceiverType, resolvedReceiverType, resolvedReturnType) + parameters.map { it.resolvedReturnType }
    return types.all { (it as? ConeClassLikeType)?.lookupTag?.classId in valueClassIds }
}

/** What runs before the converted body of [symbol]: a `@Synchronized` function sees the writes of other threads on entry. */
internal fun ProgramConverter.bodyEntry(symbol: FirFunctionSymbol<*>, declaration: FirFunction, scope: CaptureScope?): List<ExpEmbedding> =
    listOfNotNull(ForgetSharedState.takeIf { symbol.isSynchronized(session) }) + scope?.entry(this, declaration).orEmpty()

/** Reports at [source] each read in [contract] and in the termination measure of [symbol] whose value the contract cannot state. */
internal fun ProgramConverter.checkContractVarReads(
    symbol: FirFunctionSymbol<*>, signature: NamedFunctionSignature, contract: FunctionContract, source: KtSourceElement,
) {
    val consumed = if (signature.isPure) emptySet() else
        signature.formalArgs.filter { it.isUnique && !it.isBorrowed }.map { it.name }.toSet()
    val allowsShared = !signature.isPure && !symbol.isSynchronized(session)
    val pictures = typeResolver.pictures
    val own = PicturedObjects(pictures.parametersOf(signature), body = null)
    val allowsStateReaders = allowsShared || signature.isPure
    contract.preconditions.forEach {
        it.checkReadOnlyVarReads(source, this, allowsShared = allowsShared, pictures = pictures, reached = own, allowsStateReaders = allowsStateReaders)
    }
    contract.postconditions.forEach {
        it.checkReadOnlyVarReads(source, this, consumed, allowsShared, pictures, own, allowsStateReaders = allowsStateReaders)
    }
    terminationMeasures.measures[signature.name]?.parts?.forEach { it.measure.checkReadOnlyVarReads(source, this, pictures = pictures) }
}
