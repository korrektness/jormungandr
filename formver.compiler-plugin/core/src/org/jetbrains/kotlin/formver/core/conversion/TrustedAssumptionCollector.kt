/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.isMapEntryObserver
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyAccessor
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirTypeOperatorCall
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.render
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.SemanticOptIn
import org.jetbrains.kotlin.formver.common.TrustLedger
import org.jetbrains.kotlin.formver.common.TrustedAssumption
import org.jetbrains.kotlin.formver.common.trustName
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.CallableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.common.isNonRetainingStdlibMember
import org.jetbrains.kotlin.formver.core.verificationSkipped
import org.jetbrains.kotlin.formver.locality.plugin.neverConvert
import org.jetbrains.kotlin.formver.locality.plugin.neverVerify
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.text

/**
 * The trusted assumptions that a program relies on, beyond the declarations it verifies. [verifiedHere] tells whether
 * the program verifies a callee itself, and [verified] gives the declaration the program verifies, if any.
 * [uncheckedInitializerNames] gives the files, objects and enums of the module whose initializers are unchecked.
 */
class TrustedAssumptionCollector(
    private val session: FirSession,
    private val typeResolver: TypeResolver,
    private val verifiedHere: (FirCallableSymbol<*>) -> Boolean,
    private val verified: () -> FirCallableSymbol<*>?,
    private val uncheckedInitializerNames: () -> List<String>,
) {
    private val trusted = sortedSetOf<TrustedAssumption>()

    /** The source callees whose contracts the program uses, each with a name the report gives it. */
    private val sourceCallees = mutableSetOf<Pair<FirCallableSymbol<*>, FirCallableSymbol<*>>>()

    /**
     * The recorded assumptions, with each source callee that SnaKt skipped and each non-retaining library callee that
     * the verified declaration calls or reads. Whether a callee is skipped is known once its own check has run, so the
     * set is complete only after every checker has run.
     */
    val assumptions: Set<TrustedAssumption>
        get() = detach().assumptions()

    /**
     * The trust recorded so far, holding neither this collector nor its program, so that keeping it until every checker
     * has run does not keep the program alive.
     */
    fun detach(): RecordedTrust = RecordedTrust(trusted + nonRetainingCallees() + uncheckedInitializers(), sourceCallees.toList(), semanticOptIns.toSet())

    /** The initializers of the module that the program assumes to change no existing object, wherever a first use runs them. */
    private fun uncheckedInitializers(): List<TrustedAssumption> =
        uncheckedInitializerNames().map { TrustedAssumption(TrustedAssumption.Kind.UNCHECKED_INITIALIZER, it) }

    @OptIn(SymbolInternals::class)
    private fun nonRetainingCallees(): List<TrustedAssumption> {
        val declaration = verified()?.fir ?: return emptyList()
        val collector = CalleeCollector()
        declaration.accept(collector)
        val callees = collector.callees
        return callees.filter { it.isNonRetainingStdlibMember(session) }
            .map { TrustedAssumption(TrustedAssumption.Kind.NON_RETAINING_LIBRARY_CALL, it.trustName) }
    }

    val semanticOptIns = sortedSetOf<SemanticOptIn>()

    /** Records an exact arithmetic mode so the report exposes where overflow obligations are disabled. */
    fun recordWrappingArithmetic(symbol: FirCallableSymbol<*>, kind: SemanticOptIn.Kind) {
        semanticOptIns += SemanticOptIn(kind, symbol.trustName)
    }

    /** Records that no two threads race on [symbol], a `var` property the program reads on an object it does not own. */
    fun recordSharedProperty(symbol: FirPropertySymbol) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.NO_DATA_RACE, symbol.trustName)
    }

    /** Records that no two threads race on the size of a library collection that the program reads. */
    fun recordCollectionSizes() {
        trusted += TrustedAssumption(TrustedAssumption.Kind.NO_DATA_RACE, "size of library collections")
    }

    /** Records that no two threads race on the elements of an array of [arrayClass] that the program does not own and reads. */
    fun recordSharedElements(arrayClass: PrimitiveArrayEmbedding?) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.NO_DATA_RACE, "elements of shared ${arrayClass.simpleName}")
    }

    /** Records that the constructor of the library class [id], a superclass of a class whose laws the program assumes, does not use `this`. */
    fun recordLibrarySuperclass(id: ClassId) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.LIBRARY_SUPERCLASS, id.asFqNameString())
    }

    /** Records that [symbol], a library search of an array, finds the first element equal to its argument and runs no other code. */
    fun recordArraySearch(symbol: FirFunctionSymbol<*>) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.PURE_ELEMENT_EQUALITY, symbol.trustName)
    }

    /** Records that [symbol], a floating point operation, gives the same result whenever its operands are the same. */
    fun recordFloatingOperation(symbol: FirFunctionSymbol<*>) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.FLOATING_POINT, symbol.trustName)
    }

    /**
     * Records what the program assumes of the primitive comparisons of a value of type [left] with one of type [right]: IEEE 754
     * order when both are declared `Double` or both `Float`, and otherwise that equal operands give equal results.
     */
    fun recordFloatingComparison(left: String, right: String) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.FLOATING_POINT, "comparison of $left with $right")
    }

    /** Records that `equals` on boxed values of [floatingClass], `Double` or `Float`, is reflexive and deterministic. */
    fun recordBoxedFloatingEquality(floatingClass: ClassId) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.FLOATING_POINT, "equals of boxed ${floatingClass.shortClassName}")
    }

    /** Records that [symbol], a library coercion such as `coerceIn`, has the definition that SnaKt gives it. */
    fun recordCoercion(symbol: FirFunctionSymbol<*>) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.NUMERIC_COERCION, symbol.trustName)
    }

    /** Records the natural-order assumption attached to [symbol]. */
    fun recordComparable(symbol: FirFunctionSymbol<*>) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.COMPARABLE_ORDER, symbol.trustName)
    }

    /** Records that the termination-checked function of the program assumes that [symbol], a library callable, terminates. */
    fun recordAssumedTermination(symbol: FirCallableSymbol<*>) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.ASSUMED_TERMINATING, symbol.trustName)
    }

    /** Records that [cast], which the runtime checks only in part, gives a value of its target type. */
    fun recordUncheckedCast(cast: FirTypeOperatorCall) {
        val text = cast.source?.text?.toString() ?: cast.render()
        trusted += TrustedAssumption(TrustedAssumption.Kind.UNCHECKED_CAST, text.trim().replace(Regex("\\s+"), " "))
    }

    fun recordOpaqueExpression(description: String) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.OPAQUE_EXPRESSION, description)
    }

    /** Records [symbol], a library callable that the program calls or reads as the opaque library call. */
    fun recordOpaqueLibraryCall(symbol: FirCallableSymbol<*>) {
        trusted += TrustedAssumption(TrustedAssumption.Kind.OPAQUE_LIBRARY_CALL, symbol.trustName)
    }

    /**
     * Records the external binding of [target]. A binding of `List.iterator` to the bundled model also records that
     * the model assumes the list is not mutated through any reference while the iterator is live. A binding of a
     * collection query to a bundled `@Pure` model also records that the model assumes the argument's `hashCode`
     * neither throws nor has effects. A binding of the `key` or `value` of a map entry also records that no two threads race on it.
     */
    fun recordBinding(target: FirBasedSymbol<*>) {
        val assumption = session.externalSpecifications!!.bindingAssumption(target)
        trusted += assumption
        if (target is FirCallableSymbol<*> && target.isMapEntryObserver(session)) {
            trusted += TrustedAssumption(TrustedAssumption.Kind.NO_DATA_RACE, "${target.name} of map entries")
        }
        if (assumption.kind != TrustedAssumption.Kind.BUNDLED_SPEC || target !is FirCallableSymbol<*>) return
        val callableId = target.unwrapFakeOverrides().callableId
        if (callableId == LIST_ITERATOR) trusted += TrustedAssumption(TrustedAssumption.Kind.SNAPSHOT_ITERATOR, assumption.name)
        if (callableId in PURE_ELEMENT_EQUALITY_QUERIES) {
            trusted += TrustedAssumption(TrustedAssumption.Kind.PURE_ELEMENT_EQUALITY, assumption.name)
        }
    }

    /**
     * Records the external binding of the function [target] as [recordBinding] does, and the `throwsOnlyIf` condition
     * of [model], the callable its binding gives it, under the bound declaration's name when [model] has one.
     */
    fun recordFunctionBinding(target: FirFunctionSymbol<*>, model: CallableEmbedding) {
        recordBinding(target)
        val binding = session.externalSpecifications!!.bindingAssumption(target)
        if ((model as? NonInlineCallable)?.throwsCondition != null) {
            trusted += TrustedAssumption(TrustedAssumption.Kind.THROWS_CONDITION, binding.name)
        }
    }

    /** Records a callee or accessor's verification opt-out and any natural-order assumption. */
    fun recordOptOut(symbol: FirCallableSymbol<*>, name: FirCallableSymbol<*> = symbol) {
        if (verifiedHere(symbol)) return
        if (symbol is FirFunctionSymbol<*> && symbol.trustsComparable(session)) recordComparable(symbol)
        if (!symbol.neverVerify(session)) {
            if (symbol.origin == FirDeclarationOrigin.Source) sourceCallees += symbol to name
            return
        }
        val kind = if (symbol.neverConvert(session)) TrustedAssumption.Kind.NEVER_CONVERT else TrustedAssumption.Kind.NEVER_VERIFY
        trusted += TrustedAssumption(kind, name.trustName)
    }

    /** Records the custom accessors of [property] that SnaKt does not verify, under the property's name. */
    fun recordAccessorOptOuts(property: FirPropertySymbol) {
        for (accessor in listOfNotNull(property.getterSymbol, property.setterSymbol)) {
            @OptIn(SymbolInternals::class)
            if (accessor.fir !is FirDefaultPropertyAccessor) recordOptOut(accessor, property)
        }
    }

    /**
     * Records the contract that [StdLibConverter.kt] gives [signature], the signature of [symbol], when [symbol] is a
     * library callable. A source declaration verifies its own body against that contract. An external spec model is a
     * source declaration too: its contract comes from the spec, and [recordBinding] records it.
     */
    fun recordLibraryContract(symbol: FirCallableSymbol<*>, signature: NamedFunctionSignature) {
        if (symbol.origin == FirDeclarationOrigin.Source) return
        if (signature.stdLibPreconditions(typeResolver).isEmpty() &&
            signature.stdLibPostconditions(signature.returns, typeResolver).isEmpty()) return
        trusted += TrustedAssumption(TrustedAssumption.Kind.LIBRARY_CONTRACT, symbol.trustName)
    }
}

/** The trust of one program, as [TrustedAssumptionCollector.detach] records it. */
class RecordedTrust internal constructor(
    private val known: Set<TrustedAssumption>,
    private val sourceCallees: List<Pair<FirCallableSymbol<*>, FirCallableSymbol<*>>>,
    val semanticOptIns: Set<SemanticOptIn>,
) {
    /** As [TrustedAssumptionCollector.assumptions]: the skipped source callees are decided at each call. */
    @OptIn(SymbolInternals::class)
    fun assumptions(): Set<TrustedAssumption> = known + sourceCallees.filter { (callee, _) -> callee.fir.verificationSkipped == true }
            .map { (_, name) -> TrustedAssumption(TrustedAssumption.Kind.SKIPPED, name.trustName) }
}

/** Records the [trust] of the verified program [label] in [file]. */
fun TrustLedger.record(file: String, label: String, trust: RecordedTrust) =
    record(file, label, { trust.semanticOptIns }) { trust.assumptions() }

private val LIST_ITERATOR = CallableId(StandardClassIds.List, Name.identifier("iterator"))

/** The collection queries whose bundled `@Pure` models compare elements or keys with their `equals` and `hashCode`. */
private val PURE_ELEMENT_EQUALITY_QUERIES = setOf(
    CallableId(StandardClassIds.Collection, Name.identifier("contains")),
    CallableId(StandardClassIds.List, Name.identifier("contains")),
    CallableId(StandardClassIds.List, Name.identifier("indexOf")),
    CallableId(StandardClassIds.Set, Name.identifier("contains")),
    CallableId(StandardClassIds.Map, Name.identifier("containsKey")),
    CallableId(StandardClassIds.Map, Name.identifier("containsValue")),
    CallableId(StandardClassIds.Map, Name.identifier("get")),
)

private class CalleeCollector : FirVisitorVoid() {
    val callees = mutableSetOf<FirCallableSymbol<*>>()

    override fun visitElement(element: FirElement) {
        if (element is FirQualifiedAccessExpression) {
            val callee = element.toResolvedCallableSymbol()
            if (callee != null) callees.add(callee)
        }
        element.acceptChildren(this)
    }
}
