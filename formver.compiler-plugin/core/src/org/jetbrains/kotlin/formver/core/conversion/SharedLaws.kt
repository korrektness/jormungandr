/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.annotationId
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.domains.FieldMapDomain
import org.jetbrains.kotlin.formver.core.domains.PictureTreeDomain
import org.jetbrains.kotlin.formver.core.domains.SharedStateDomain
import org.jetbrains.kotlin.formver.core.isManual
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.formver.uniqueness.plugin.lawArrayUses
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * A class law of [owner], or a rule about its owner mark or token slot, as a property of the shared state: [condition]
 * states it for the object [SharedColumns.lawSubject] from the columns of [fields] and, with [elementReads], of the arrays
 * that it [held] reads. [proof] describes a failure to establish it. [otherNames] are the `val` properties it reads, and
 * [triggers] are expressions about the object besides those of the columns that instantiate it. The value of a law that
 * [dependsOnTokens] may change with a write to a token slot.
 */
data class SharedLaw(
    val proof: SourceRole.Proof,
    val owner: ClassTypeEmbedding,
    val fields: Set<FieldEmbedding>,
    val condition: Exp,
    val held: List<HeldRead> = emptyList(),
    val elementReads: Set<Pair<ElementColumn, TypeEmbedding>> = emptySet(),
    val triggers: List<Exp> = emptyList(),
    val otherNames: Set<SymbolicName> = emptySet(),
    val dependsOnTokens: Boolean = false,
) {
    /** The class law, or `null` for a rule about an owner mark or a token slot. */
    val symbol: FirNamedFunctionSymbol?
        get() = proof.declaration as? FirNamedFunctionSymbol
}

/**
 * A read of elements of the array of runtime type [type] that [property] holds, where [array] is that array on the object a
 * law is about.
 */
data class HeldRead(val property: FirPropertySymbol, val column: ElementColumn, val array: Exp, val type: Exp) {
    /** The property as trees name it. */
    val stored: PictureTreeDomain.Property
        get() = array.storedProperty() ?: throw SnaktInternalException(property.source, "A held array property without a stored value")
}

/** The property that [this] value of a law reads on the object the law is about, if it does nothing else. */
internal fun Exp.storedProperty(): PictureTreeDomain.Property? = when {
    this is Exp.FuncApp && (args.singleOrNull() as? Exp.LocalVar)?.name == SharedColumns.lawSubject.name -> PictureTreeDomain.Property(functionName, isVar = false)
    this is Exp.DomainFuncApp && function == SharedStateDomain.coerce -> args.first().storedProperty()
    this is Exp.DomainFuncApp && function == FieldMapDomain.select ->
        PictureTreeDomain.Property((args.first() as Exp.FieldAccess).field.name, isVar = true)
    else -> null
}

/**
 * The class laws of [this] class that hold for its shared objects wherever other code may run. Each such law reads a `var`
 * or elements of a held array, and reads only `var`s and held arrays that this class declares, whose values the shared
 * state holds. A class has none when the construction of a superclass may share the object before the laws of this class
 * are established.
 */
context(context: CheckerContext)
fun FirRegularClassSymbol.sharedLaws(): List<FirNamedFunctionSymbol> {
    val session = context.session
    if (origin != FirDeclarationOrigin.Source || classKind != ClassKind.CLASS || isManual(session)) return emptyList()
    val laws = ownClassLaws(session).filter { law ->
        val vars = law.lawVars()
        val arrays = lawArrayUses(listOf(law), this, session)
        val heldElements = arrays.held.isNotEmpty()
        (vars.isNotEmpty() || heldElements) &&
            (!heldElements || !arrays.readsOther && arrays.held.none { it.resolvedReturnType.isMarkedNullable }) && vars.all { it.getContainingClassSymbol() == this && !it.synchronizesThreads(session) } &&
            !law.readsAccessorProperty(session) && !law.readsSharedVar() && !law.passesOwnedArgument()
    }
    return if (laws.isEmpty() || superclassMayShareThis(session)) emptyList() else laws
}

/**
 * Whether a write to [this] law-bound property, or to elements of the array that it holds, on a shared object may break the
 * laws that read it until other code can run. Every law that may read the property must be known and must be among the [sharedLaws] of its class.
 */
context(context: CheckerContext)
fun FirPropertySymbol.allowsSharedLawWrites(): Boolean {
    val session = context.session
    val field = unwrapFakeOverrides()
    if (field.hasAnnotation(annotationId("LawBound"), session) || field.hasAccessorMethods(session)) return false
    val owner = field.getContainingClassSymbol() as? FirRegularClassSymbol ?: return false
    return owner.closedHierarchy(session)?.all { cls ->
        val shared = cls.sharedLaws()
        cls.ownClassLaws(session).all {
            it in shared || field !in it.lawVars() && field !in lawArrayUses(listOf(it), owner, session, cls).held
        }
    } == true
}

/** [this] class and all classes below it, or `null` when code elsewhere can add one. */
@OptIn(SymbolInternals::class)
private fun FirRegularClassSymbol.closedHierarchy(session: FirSession): List<FirRegularClassSymbol>? {
    if (isFinal) return listOf(this)
    if (!isSealed) return null
    return listOf(this) + fir.getSealedClassInheritors(session).flatMap { id ->
        (session.symbolProvider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol)?.closedHierarchy(session) ?: return null
    }
}

/**
 * Whether the construction of [this] class may use the object for more than access to stored properties. The abstract
 * collection classes of the standard library are known not to.
 */
fun FirRegularClassSymbol.constructionUsesThis(session: FirSession): Boolean = constructionMayShareThis(session) || superclassUsesThis(session)

/** Whether [constructionUsesThis] holds because of a superclass. */
fun FirRegularClassSymbol.superclassUsesThis(session: FirSession): Boolean = resolvedSuperTypes.any { type ->
    val parent = type.toRegularClassSymbol(session) ?: return@any true
    when {
        parent.classKind == ClassKind.INTERFACE || parent.classId == StandardClassIds.Any || parent.classId in abstractCollections -> false
        parent.origin != FirDeclarationOrigin.Source -> true
        else -> parent.constructionUsesThis(session)
    }
}

private val abstractCollections = listOf("Collection", "List", "Set", "Map")
    .flatMap { listOf("Abstract$it", "AbstractMutable$it") }.map { ClassId.topLevel(FqName("kotlin.collections.$it")) }.toSet()

/** The abstract collection class of the standard library that [this] class extends, directly or through source classes. */
internal fun FirRegularClassSymbol.abstractCollectionSuperclass(session: FirSession): ClassId? =
    resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(session) }.filter { it.classKind == ClassKind.CLASS }
        .firstNotNullOfOrNull { parent -> parent.classId.takeIf { it in abstractCollections } ?: parent.abstractCollectionSuperclass(session) }

private fun FirRegularClassSymbol.superclassMayShareThis(session: FirSession): Boolean = resolvedSuperTypes.any { type ->
    val parent = type.toRegularClassSymbol(session) ?: return@any true
    when {
        parent.classKind == ClassKind.INTERFACE || parent.classId == StandardClassIds.Any || parent.classId in abstractCollections -> false
        parent.origin != FirDeclarationOrigin.Source -> true
        else -> parent.constructionMayShareThis(session) || parent.superclassMayShareThis(session)
    }
}

/** Whether the construction code of [this] class uses `this` for more than access to its stored properties. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirRegularClassSymbol.constructionMayShareThis(session: FirSession): Boolean {
    var found = false
    val visitor = object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            if (element is FirThisReceiverExpression) found = true
            val stored = element is FirQualifiedAccessExpression && element.dispatchReceiver is FirThisReceiverExpression &&
                (element.toResolvedCallableSymbol() as? FirPropertySymbol)?.isGuaranteedDefault(session) == true
            if (!stored) element.acceptChildren(this)
        }
    }
    for (declaration in fir.declarations) when (declaration) {
        is FirProperty -> listOfNotNull(declaration.initializer, declaration.delegate).forEach { it.accept(visitor) }
        is FirAnonymousInitializer -> declaration.body?.accept(visitor)
        is FirConstructor -> declaration.body?.accept(visitor)
        else -> {}
    }
    return found
}
