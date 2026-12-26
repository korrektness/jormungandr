/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.declarations.utils.isData
import org.jetbrains.kotlin.fir.declarations.utils.isInlineOrValue
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.expressions.FirCheckNotNullCall
import org.jetbrains.kotlin.fir.expressions.FirCheckedSafeCallSubject
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSafeCallExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.intrinsics.plugin.primitiveArrayClassIds
import org.jetbrains.kotlin.formver.locality.plugin.defaultHeldAnnotationId
import org.jetbrains.kotlin.formver.facts.receiverTemporaryInitializer
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

private val lawAnnotationId = ClassId(FqName("org.jetbrains.kotlin.formver.plugin"), Name.identifier("Law"))

private val arrayClassIds: Set<ClassId> by lazy { primitiveArrayClassIds.toSet() + StandardClassIds.Array }

private val collectionsPackage = FqName("kotlin.collections")

val ConeKotlinType.isArrayType: Boolean
    get() = classId in arrayClassIds

/** Whether [this] parameter is written `@Held`. */
fun FirValueParameterSymbol.isHeldParameter(session: FirSession): Boolean =
    resolvedReturnTypeRef.annotations.any { it.toAnnotationClassId(session) == defaultHeldAnnotationId }

/** Whether [this] call reads or writes one element of an array. */
fun FirFunctionCall.isArrayElementAccess(): Boolean {
    val id = toResolvedCallableSymbol()?.callableId ?: return false
    return id.classId in arrayClassIds && id.callableName.asString() in setOf("get", "set")
}

/** Whether [this] access reads only the length of an array. */
internal fun FirQualifiedAccessExpression.isArrayLengthAccess(): Boolean {
    val symbol = toResolvedCallableSymbol() as? FirPropertySymbol ?: return false
    val id = symbol.callableId ?: return false
    val receiver = dispatchReceiver ?: extensionReceiver ?: return false
    if (!receiver.resolvedType.isArrayType) return false
    return if (id.classId == null) id.packageName == collectionsPackage && id.callableName.asString() in setOf("indices", "lastIndex")
    else id.classId in arrayClassIds && id.callableName.asString() == "size"
}

/**
 * The held property or `@Held` parameter whose array [this] expression denotes, or `null` when it denotes no held array.
 */
fun FirExpression.heldArraySymbol(session: FirSession): FirCallableSymbol<*>? = when (this) {
    is FirSmartCastExpression -> originalExpression.heldArraySymbol(session)
    is FirCheckNotNullCall -> arguments.single().heldArraySymbol(session)
    is FirCheckedSafeCallSubject -> originalReceiverRef.value.heldArraySymbol(session)
    is FirSafeCallExpression -> (selector as? FirExpression)?.heldArraySymbol(session)
    is FirPropertyAccessExpression -> when (val symbol = calleeReference.symbol) {
        is FirValueParameterSymbol -> symbol.takeIf { it.isHeldParameter(session) }
        is FirPropertySymbol -> {
            val temporary = symbol.receiverTemporaryInitializer
            if (temporary != null) temporary.heldArraySymbol(session) else symbol.takeIf { it.isHeldArray(session) }
        }
        else -> null
    }
    else -> null
}

/**
 * Whether the array of [this] property stays in the property until another is assigned: the declaring class has an owner
 * mark, or a class law of it indexes the array. See "Held arrays" in SPECIFICATIONS.md.
 */
fun FirPropertySymbol.isHeldArray(session: FirSession): Boolean {
    val field = unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()
    val owner = field.holdingClass(session) ?: return false
    return owner.isMarked(session) || field in lawArrayUses(owner.ownLaws(session), owner, session).indexed
}

/**
 * Whether an assignment to [this] target takes only a unique value although the function may not own the object: the property
 * holds an array, or is a token slot. No other property may hold the same array or token.
 */
internal fun FirExpression.storesOnlyUnique(session: FirSession): Boolean =
    (toResolvedCallableSymbol(session) as? FirPropertySymbol)?.let { it.isHeldArray(session) || it.isTokenSlot(session) } == true

/** The class that would hold the array of [this] property, if a law of the class reads its elements. */
private fun FirPropertySymbol.holdingClass(session: FirSession): FirRegularClassSymbol? {
    if (isLocal || !resolvedReturnType.isArrayType || resolvedReturnType.scopeUniqueness != Uniqueness.Unique) return null
    if (isOverride || !isGuaranteedDefault(session)) return null
    val owner = getContainingClassSymbol() as? FirRegularClassSymbol ?: return null
    return owner.takeIf { it.classKind == ClassKind.CLASS && !it.isData && !it.isInlineOrValue }
}

@OptIn(DirectDeclarationsAccess::class)
private fun FirRegularClassSymbol.ownLaws(session: FirSession): List<FirNamedFunctionSymbol> =
    declarationSymbols.filterIsInstance<FirNamedFunctionSymbol>().filter { it.hasAnnotation(lawAnnotationId, session) }

/**
 * How class laws use arrays: [held] are the properties of the class whose elements they may read, [indexed] are those
 * among them that they index, and [readsOther] is set when they may read elements of an array in any way other than by
 * indexing such a property.
 */
data class LawArrayUses(val held: Set<FirPropertySymbol>, val indexed: Set<FirPropertySymbol>, val readsOther: Boolean)

/**
 * How the bodies of [laws], class laws of [declaring], use arrays, where the held properties are those of [owner] and the
 * members of [owner] and [declaring] that the laws reach are expanded.
 */
@OptIn(SymbolInternals::class)
fun lawArrayUses(
    laws: List<FirNamedFunctionSymbol>,
    owner: FirRegularClassSymbol,
    session: FirSession,
    declaring: FirRegularClassSymbol = owner,
): LawArrayUses {
    val visitor = LawArrayVisitor(owner, declaring, session)
    laws.forEach { it.fir.body?.accept(visitor) }
    return LawArrayUses(visitor.held, visitor.indexed, visitor.readsOther)
}

@OptIn(SymbolInternals::class)
private class LawArrayVisitor(
    private val owner: FirRegularClassSymbol,
    private val declaring: FirRegularClassSymbol,
    private val session: FirSession,
) : FirVisitorVoid() {
    private val expanded = mutableSetOf<FirCallableSymbol<*>>()
    val held = mutableSetOf<FirPropertySymbol>()
    val indexed = mutableSetOf<FirPropertySymbol>()
    var readsOther = false
        private set

    override fun visitElement(element: FirElement) {
        when {
            element is FirFunctionCall && element.isArrayElementAccess() -> {
                if (!consume(element.dispatchReceiver)) readsOther = true
                element.arguments.forEach { it.accept(this) }
                return
            }
            element is FirQualifiedAccessExpression && element.isArrayLengthAccess() -> {
                val receiver = element.dispatchReceiver ?: element.extensionReceiver
                if (!consume(receiver, counts = false)) receiver?.accept(this)
                return
            }
            element is FirQualifiedAccessExpression -> visitAccess(element)
        }
        element.acceptChildren(this)
    }

    /** Visits [array] as the array of an access, if it is a property that holds one; [counts] records an element read. */
    private fun consume(array: FirExpression?, counts: Boolean = true): Boolean {
        if (array is FirSmartCastExpression) return consume(array.originalExpression, counts)
        val access = array as? FirPropertyAccessExpression ?: return false
        val property = access.heldCandidate() ?: return false
        if (counts) {
            held += property
            indexed += property
        }
        access.dispatchReceiver?.accept(this)
        return true
    }

    private fun FirQualifiedAccessExpression.heldCandidate(): FirPropertySymbol? {
        val property = (calleeReference.symbol as? FirPropertySymbol)?.unwrapUseSiteSubstitutionOverrides()?.unwrapFakeOverrides()
        return property?.takeIf { it.holdingClass(session) == owner }
    }

    private fun visitAccess(access: FirQualifiedAccessExpression) {
        access.heldCandidate()?.let {
            held += it
            readsOther = true
            return
        }
        if (access.resolvedType.isArrayType) readsOther = true
        val callee = access.toResolvedCallableSymbol()?.unwrapSubstitutionOverrides() ?: return
        val container = callee.getContainingClassSymbol()
        if (container != owner && container != declaring || !expanded.add(callee)) return
        when (callee) {
            is FirNamedFunctionSymbol -> callee.fir.body?.accept(this)
            is FirPropertySymbol -> callee.fir.getter?.body?.accept(this)
            else -> {}
        }
    }
}
