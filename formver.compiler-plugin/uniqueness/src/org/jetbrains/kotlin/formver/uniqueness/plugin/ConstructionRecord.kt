/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.formver.readonly.plugin.isSpecificationCall
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.locality.plugin.Locality
import org.jetbrains.kotlin.formver.facts.initializationCode
import org.jetbrains.kotlin.formver.facts.InitializationKind
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.declarations.InlineStatus
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirTypeParameterRef
import org.jetbrains.kotlin.fir.expressions.FirAnnotation
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirDesugaredAssignmentValueReferenceExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.FirSuperReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.facts.ConstructionPhases
import org.jetbrains.kotlin.formver.facts.NodeKind
import org.jetbrains.kotlin.formver.facts.nodeKind
import org.jetbrains.kotlin.formver.facts.reachesBackingField
import org.jetbrains.kotlin.formver.readonly.plugin.isPreconditionsCall

/**
 * A use that construction code makes of an object under construction. [operands] are the uses in the parts of this one that
 * do not denote the object itself.
 */
sealed class ConstructionUse(private val site: ConstructionSite, val operands: List<ConstructionUse>) {
    /** Whether construction has assigned every property that Kotlin requires it to assign when it reaches this use. */
    val isPhaseTwo: Boolean get() = site.phaseTwo.value

    /** Whether a function value that is not run in place, another function or a class contains this use, so that it may run after construction. */
    val isCaptured: Boolean get() = site.captured

    /** Whether a specification call, which never runs, contains this use and the code that makes it [isCaptured], if any. */
    val isGhost: Boolean get() = site.ghost

    /**
     * `this` of [thisClass] as a value, or a node or declaration that no analysis knows, which may do anything with `this`.
     * The latter has no [receiver]. The value [isLent] when it is the argument of a call for a `@Borrowed` parameter.
     */
    class Value internal constructor(
        val receiver: FirThisReceiverExpression?, val thisClass: FirClassSymbol<*>,
        private val site: ConstructionSite, operands: List<ConstructionUse>, val isLent: Boolean = false,
    ) : ConstructionUse(site, operands) {
        internal fun lent(): Value = Value(receiver, thisClass, site, operands, isLent = true)
    }

    /** A call, property access or reference [access] dispatched on [receiver], which its type may cast. */
    class Access internal constructor(
        val access: FirQualifiedAccessExpression, val receiver: Value, site: ConstructionSite, operands: List<ConstructionUse>,
    ) : ConstructionUse(site, operands) {
        val thisClass: FirClassSymbol<*> get() = receiver.thisClass

        /** The property that this reads or, as the target of a [Store], writes; `null` for a call or a reference. */
        val property: FirPropertySymbol?
            get() = (access as? FirPropertyAccessExpression)?.toResolvedCallableSymbol() as? FirPropertySymbol

        val isCast: Boolean get() = access.dispatchReceiver !is FirThisReceiverExpression
    }

    /** An assignment to [target], whose assigned value makes the uses in [operands]. */
    class Store internal constructor(val target: Access, site: ConstructionSite, operands: List<ConstructionUse>) : ConstructionUse(site, operands)

    /** `super`, of any class. */
    class Super internal constructor(site: ConstructionSite, operands: List<ConstructionUse>) : ConstructionUse(site, operands)

    /** This use and those in its operands and target. The receiver of an access is part of the access. */
    fun flatten(): Sequence<ConstructionUse> = sequence {
        yield(this@ConstructionUse)
        operands.forEach { yieldAll(it.flatten()) }
        if (this@ConstructionUse is Store) yieldAll(target.flatten())
    }
}

/** Where a use is: its phase, and the code around it. Code [inClosure] has no node in the flow of the initialization. */
internal data class ConstructionSite(
    val phaseTwo: Lazy<Boolean>, val inClosure: Boolean = false, val captured: Boolean = false, val ghost: Boolean = false,
)

/** The kinds of code that run when an object is constructed. */
enum class ConstructionPart {
    /** The `preconditions` of the primary constructor, which lead the first `init` block. */
    SPECIFICATION,

    /** The arguments of `super(...)` and `this(...)`. */
    DELEGATION,

    /** The expression after `by` of a property, and the initializer of an explicit backing field. */
    UNCONVERTED_PROPERTY,

    /** Superinterface delegates, property initializers, the rest of the `init` blocks, and constructor bodies. */
    INITIALIZATION,
}

/**
 * The uses that the construction code of [owner] makes of the object under construction, without those of its superclasses.
 * They are facts: whether a use is harmless is for the reader of the record to decide. The record reads the code from
 * [initializationCode]. A default value and an enum entry make no use, because neither can name the object under
 * construction. A declaration of an unknown kind is a value use without a receiver.
 *
 * A use names the class whose `this` it is, since `this` of any class in the [hierarchy] is recorded. In an inner class that
 * extends its outer class, `this` of the outer class is another object.
 */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
class ConstructionRecord(private val owner: FirClassSymbol<*>, private val session: FirSession) {
    private val phases by lazy { ConstructionPhases(owner) }
    private val uses = mutableListOf<Pair<ConstructionPart, ConstructionUse>>()

    /** [owner] and all its supertypes. */
    val hierarchy: Set<FirClassSymbol<*>> = owner.withSupertypes(session)

    /** Whether construction assigns every property that Kotlin requires it to assign. */
    val isFullyAssigned: Boolean get() = phases.isFullyAssigned

    init {
        for (piece in owner.fir.declarations.flatMap { it.initializationCode }) {
            val code = piece.code
            when (piece.kind) {
                InitializationKind.PROPERTY_INITIALIZER, InitializationKind.INTERFACE_DELEGATE -> record(ConstructionPart.INITIALIZATION, code)
                InitializationKind.PROPERTY_DELEGATE -> record(ConstructionPart.UNCONVERTED_PROPERTY, code)
                InitializationKind.INIT_BLOCK -> (code as FirBlock).statements.forEachIndexed { index, statement ->
                    val specifies = index == 0 && piece.declaration == owner.firstInitializer() && statement.isPreconditionsCall()
                    record(if (specifies) ConstructionPart.SPECIFICATION else ConstructionPart.INITIALIZATION, statement)
                }
                InitializationKind.CONSTRUCTOR_DELEGATION -> (code as FirDelegatedConstructorCall).argumentList.arguments.forEach {
                    record(ConstructionPart.DELEGATION, it, inClosure = true)
                }
                InitializationKind.CONSTRUCTOR_BODY ->
                    record(ConstructionPart.INITIALIZATION, code, phaseTwo = !(piece.declaration as FirConstructor).isPrimary)
                InitializationKind.DEFAULT_VALUE, InitializationKind.ENUM_ENTRY -> {}
                InitializationKind.UNKNOWN ->
                    uses += ConstructionPart.INITIALIZATION to ConstructionUse.Value(null, owner, ConstructionSite(lazyOf(false)), emptyList())
            }
        }
    }

    /** Every use, in the order of the code. */
    val all: List<ConstructionUse> get() = uses.map { it.second }

    /** The uses in [part], in the order of the code. */
    operator fun get(part: ConstructionPart): List<ConstructionUse> = uses.filter { it.first == part }.map { it.second }

    /** The uses in [code] of a member of the [hierarchy] that construction calls in phase two. */
    fun usesInMember(code: FirElement): List<ConstructionUse> = usesIn(code, ConstructionSite(lazyOf(true), inClosure = true))

    /** Whether [store] assigns the backing field of a property of [owner] and runs no setter. */
    fun storesOwnField(store: ConstructionUse.Store): Boolean {
        val property = store.target.property ?: return false
        return property.isOwn && owner.reachesBackingField(property, session, reads = false)
    }

    /** Whether [access] reads the backing field of a property of [owner] that every path to it has assigned, and runs no getter. */
    fun readsAssignedField(access: ConstructionUse.Access): Boolean {
        val property = access.property ?: return false
        return property.isOwn && owner.reachesBackingField(property, session, writes = false) &&
            phases.assignedBefore(property, access.access)
    }

    private val FirPropertySymbol.isOwn: Boolean get() = getContainingClassSymbol() == owner

    private fun record(part: ConstructionPart, code: FirElement, phaseTwo: Boolean = false, inClosure: Boolean = false) {
        usesIn(code, ConstructionSite(lazyOf(phaseTwo), inClosure)).forEach { uses += part to it }
    }

    private fun usesIn(element: FirElement, inherited: ConstructionSite): List<ConstructionUse> {
        if (element is FirAnnotation || element is FirTypeRef || element is FirTypeParameterRef) return emptyList()
        val site = inherited.copy(
            phaseTwo = if (inherited.inClosure) inherited.phaseTwo else lazy { phases.phaseTwoBefore(element) ?: inherited.phaseTwo.value },
            ghost = inherited.ghost || !inherited.captured && element.isSpecificationCall(),
        )
        if (element is FirVariableAssignment) {
            val value = usesIn(element.rValue, site)
            val target = usesIn(element.assignedExpression, site)
            val store = target.singleOrNull() as? ConstructionUse.Access
            return if (store?.access === element.assignedExpression) listOf(ConstructionUse.Store(store, site, value)) else value + target
        }
        val children = usesInChildren(element, site).withLentArguments(element)
        if (element is FirThisReceiverExpression) return listOfNotNull(element.valueUse(site, children))
        val receiver = (element as? FirQualifiedAccessExpression)?.dispatchReceiver?.thisReceiver()
        val (receivers, operands) = children.partition { receiver != null && it is ConstructionUse.Value && it.receiver === receiver }
        val receiverUse = receivers.firstOrNull() ?: receiver?.valueUse(site, emptyList())
        val uses = if (element is FirQualifiedAccessExpression && receiverUse is ConstructionUse.Value)
            listOf(ConstructionUse.Access(element, receiverUse, site, operands))
        else children
        return when {
            element is FirSuperReceiverExpression -> listOf(ConstructionUse.Super(site, uses))
            element.nodeKind == NodeKind.UNKNOWN -> listOf(ConstructionUse.Value(null, owner, site, uses))
            else -> uses
        }
    }

    private fun usesInChildren(element: FirElement, site: ConstructionSite): List<ConstructionUse> = buildList {
        val inside = site.copy(
            inClosure = site.inClosure || element is FirAnonymousFunctionExpression || element is FirNamedFunction,
            captured = site.captured || element.capturesValues(),
        )
        element.acceptChildren(object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                addAll(usesIn(element, inside))
            }
        })
    }

    private fun List<ConstructionUse>.withLentArguments(call: FirElement): List<ConstructionUse> {
        val mapping = (call as? FirFunctionCall)?.resolvedArgumentMapping ?: return this
        val lent = mapping.filterValues { it.returnTypeRef.coneType.locality == Locality.Local }.keys.map { it.unwrapArgument() }
        return map { use -> if (use is ConstructionUse.Value && lent.any { it === use.receiver }) use.lent() else use }
    }

    private fun FirThisReceiverExpression.valueUse(site: ConstructionSite, operands: List<ConstructionUse>): ConstructionUse.Value? {
        val thisClass = (calleeReference.symbol as? FirClassSymbol<*>)?.takeIf { it in hierarchy } ?: return null
        return ConstructionUse.Value(this, thisClass, site, operands)
    }
}

/** Whether code in [this] may run after the code around it: a function value that is not run in place, another function, or a class. */
private fun FirElement.capturesValues(): Boolean = when (this) {
    is FirAnonymousFunction -> inlineStatus != InlineStatus.Inline && invocationKind == null
    is FirFunction, is FirClass -> true
    else -> false
}

private fun FirExpression.thisReceiver(): FirThisReceiverExpression? = when (this) {
    is FirThisReceiverExpression -> this
    is FirSmartCastExpression -> originalExpression.thisReceiver()
    else -> null
}

/** What this assignment writes to, also when the assignment is a desugared `++` or `--`. */
internal val FirVariableAssignment.assignedExpression: FirExpression
    get() = lValue.assignmentTarget

internal val FirExpression.assignmentTarget: FirExpression
    get() = (this as? FirDesugaredAssignmentValueReferenceExpression)?.expressionRef?.value ?: this

/** This class and all its supertypes. */
fun FirClassSymbol<*>.withSupertypes(session: FirSession): Set<FirClassSymbol<*>> = buildSet {
    fun collect(symbol: FirClassSymbol<*>) {
        if (add(symbol)) symbol.resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(session) }.forEach(::collect)
    }
    collect(this@withSupertypes)
}

/** The first `init` block of this class. It may start with the `preconditions` of the primary constructor. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
fun FirClassSymbol<*>.firstInitializer(): FirAnonymousInitializer? =
    fir.declarations.firstNotNullOfOrNull { it as? FirAnonymousInitializer }
