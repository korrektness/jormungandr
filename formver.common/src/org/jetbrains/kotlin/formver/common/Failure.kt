package org.jetbrains.kotlin.formver.common

import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.diagnostics.KtDiagnosticFactory1
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.diagnostics.SourceElementPositioningStrategies
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType

object FailureDiagnostics : org.jetbrains.kotlin.diagnostics.KtDiagnosticsContainer() {
    override fun getRendererFactory() = FailureToFirRenderer
}

enum class FailureCategory { PROOF, TRANSLATION, TOOL, SPECIFICATION, INVALID_INPUT }

/** Diagnostic identity, severity and highlighting policy have one registry. */
enum class FailureKind(
    val severity: Severity = Severity.ERROR,
    val declarationName: Boolean = false,
    val category: FailureCategory = FailureCategory.PROOF,
) {
    LOCALITY_MISMATCH(category = FailureCategory.INVALID_INPUT),
    CONTEXT_LOCALITY_MISMATCH(category = FailureCategory.INVALID_INPUT),
    INVALID_LOCALITY_CAPTURE(category = FailureCategory.INVALID_INPUT),
    INVALID_LOCALITY_TYPE_TARGET(category = FailureCategory.INVALID_INPUT),
    LOCALITY_CONTRACT_MISMATCH(category = FailureCategory.INVALID_INPUT),
    CONTEXT_LOCALITY_CONTRACT_MISMATCH(category = FailureCategory.INVALID_INPUT),
    UNIQUENESS_MISMATCH(category = FailureCategory.INVALID_INPUT),
    CONTEXT_UNIQUENESS_MISMATCH(category = FailureCategory.INVALID_INPUT),
    SHARED_CONSTRUCTION_MISMATCH(category = FailureCategory.INVALID_INPUT),
    ESCAPE_UNIQUENESS_INCONSISTENCY(category = FailureCategory.INVALID_INPUT),
    CONTEXT_ESCAPE_UNIQUENESS_INCONSISTENCY(category = FailureCategory.INVALID_INPUT),
    EXIT_UNIQUENESS_INCONSISTENCY(category = FailureCategory.INVALID_INPUT),
    INVALID_DUPLICATE_UNIQUE_ARGUMENT(category = FailureCategory.INVALID_INPUT),
    INVALID_OVERLAPPING_UNIQUE_ARGUMENTS(category = FailureCategory.INVALID_INPUT),
    INVALID_MOVED_ACCESS(category = FailureCategory.INVALID_INPUT),
    INVALID_UNIQUENESS_TYPE_TARGET(category = FailureCategory.INVALID_INPUT),
    INVALID_TYPE_PARAMETER_UNIQUENESS(category = FailureCategory.INVALID_INPUT),
    INVALID_VALUE_TYPE_UNIQUENESS(category = FailureCategory.INVALID_INPUT),
    OVERRIDE_UNIQUENESS_MISMATCH(category = FailureCategory.INVALID_INPUT),
    ACTUAL_UNIQUENESS_MISMATCH(category = FailureCategory.INVALID_INPUT),
    INVALID_UNIQUENESS_CAPTURE(category = FailureCategory.INVALID_INPUT),
    IMMUTABILITY_MISMATCH(category = FailureCategory.INVALID_INPUT),
    CONTEXT_IMMUTABILITY_MISMATCH(category = FailureCategory.INVALID_INPUT),
    INVALID_IMMUTABILITY_TYPE_TARGET(category = FailureCategory.INVALID_INPUT),
    INVALID_IMMUTABLE_DECLARATION(category = FailureCategory.INVALID_INPUT),
    INVALID_PURE_UNIQUE_RESULT(category = FailureCategory.INVALID_INPUT),
    INVALID_PURE_REFERENCE_RESULT(category = FailureCategory.INVALID_INPUT),
    INVALID_UNIQUE_PRED_PLACEMENT(category = FailureCategory.INVALID_INPUT),
    INVALID_HELD_ARRAY_USE(category = FailureCategory.INVALID_INPUT),
    INVALID_HELD_ARGUMENT(category = FailureCategory.INVALID_INPUT),
    INVALID_HELD_ANNOTATION(category = FailureCategory.INVALID_INPUT),
    OVERFLOW_MODE_CONFLICT(category = FailureCategory.INVALID_INPUT),
    CONDITIONAL_EFFECT_ERROR,
    VIPER_VERIFICATION_ERROR,
    VERIFICATION_CONDITION_NOT_ESTABLISHED,
    THROWS_CONDITION_NOT_ESTABLISHED,
    EXCEPTION_FROM_THROW,
    EXCEPTION_FROM_UNSPECIFIED_CALL,
    EXCEPTION_FROM_THROWING_CALL,
    EXCEPTION_FROM_FUNCTION_OBJECT,
    EXCEPTION_IN_TRY,
    POSSIBLE_INDEX_OUT_OF_BOUND,
    INTEGER_OVERFLOW,
    DIVISION_BY_ZERO,
    CAST_NOT_ESTABLISHED,
    NULL_ASSERTION_NOT_ESTABLISHED,
    UNEXPECTED_RETURNED_VALUE,
    OWNERSHIP_NOT_ESTABLISHED,
    OVERRIDE_NOT_REFINING(declarationName = true),
    TERMINATION_NOT_ESTABLISHED,
    INVALID_SPEC_OF(category = FailureCategory.SPECIFICATION),
    INVALID_EXTERNAL_SPEC(category = FailureCategory.SPECIFICATION),
    EXTERNAL_SPEC_OF_VERIFIED_DECLARATION(Severity.WARNING, category = FailureCategory.SPECIFICATION),
    EXTERNAL_SPEC_VACUOUS(category = FailureCategory.SPECIFICATION),
    INVALID_ONLY_RUNS_ARGUMENT(declarationName = true, category = FailureCategory.SPECIFICATION),
    INVALID_EXPOSES(category = FailureCategory.SPECIFICATION),
    INVALID_OBSERVER(category = FailureCategory.SPECIFICATION),
    INVALID_LAW(category = FailureCategory.SPECIFICATION),
    INVALID_OWNER_MARK(category = FailureCategory.SPECIFICATION),
    INVALID_LEMMA(declarationName = true, category = FailureCategory.SPECIFICATION),
    PURITY_VIOLATION(category = FailureCategory.TRANSLATION),
    MISSING_TERMINATION_MEASURE(declarationName = true, category = FailureCategory.TRANSLATION),
    INVALID_TERMINATION_MEASURE(category = FailureCategory.TRANSLATION),
    UNSUPPORTED_OWNERSHIP(category = FailureCategory.TRANSLATION),
    UNTRACKED_WRITE(Severity.WARNING, category = FailureCategory.TRANSLATION),
    UNCHECKED_LIBRARY_CALL(Severity.WARNING, category = FailureCategory.TRANSLATION),
    OPAQUE_CALL(Severity.WARNING, category = FailureCategory.TRANSLATION),
    UNSUPPORTED_FEATURE(Severity.WARNING, category = FailureCategory.TRANSLATION),
    VERIFICATION_SKIPPED(Severity.WARNING, declarationName = true, category = FailureCategory.TRANSLATION),
    INTERNAL_ERROR(category = FailureCategory.TOOL),
    VERIFIER_UNAVAILABLE(category = FailureCategory.TOOL),
    VERIFICATION_TIMEOUT(declarationName = true, category = FailureCategory.TOOL),
    INVALID_VIPER_PROGRAM(category = FailureCategory.TOOL);

    val factory: KtDiagnosticFactory1<Failure> by lazy {
        KtDiagnosticFactory1(
            name, severity,
            if (declarationName) SourceElementPositioningStrategies.DECLARATION_NAME else SourceElementPositioningStrategies.DEFAULT,
            PsiElement::class, FailureToFirRenderer,
        )
    }
}

sealed interface KotlinPredicate {
    data class Symbol(val symbol: FirBasedSymbol<*>) : KotlinPredicate
    data class Constant(val value: Boolean) : KotlinPredicate
    data class IsNull(val symbol: FirBasedSymbol<*>, val negated: Boolean) : KotlinPredicate
    data class IsType(val symbol: FirBasedSymbol<*>, val type: ConeKotlinType, val negated: Boolean) : KotlinPredicate
    data class Negation(val predicate: KotlinPredicate) : KotlinPredicate
    data class Conjunction(val left: KotlinPredicate, val right: KotlinPredicate) : KotlinPredicate
    data class Disjunction(val left: KotlinPredicate, val right: KotlinPredicate) : KotlinPredicate
}

sealed interface KotlinCondition {
    data class SpecOf(val rule: SpecOfRule, val targetName: String? = null) : KotlinCondition
    data class OverflowModeConflict(val operation: String) : KotlinCondition
    data class Exposes(val rule: ExposesRule) : KotlinCondition
    data class ExternalSpec(val rule: ExternalSpecRule, val target: String? = null) : KotlinCondition
    data class Law(val rule: LawRule, val subject: FirBasedSymbol<*>? = null, val detail: String? = null) : KotlinCondition
    data class Lemma(val rule: LemmaRule) : KotlinCondition
    data class OnlyRunsArgument(val rule: OnlyRunsArgumentRule) : KotlinCondition
    data class OwnerMark(val rule: OwnerMarkRule, val subject: FirBasedSymbol<*>) : KotlinCondition
    data class Observer(
        val rule: ObserverRule,
        val member: org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>? = null,
        val implementation: org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>? = null,
    ) : KotlinCondition
    /** A method's postcondition is checked at each `return` ([POSTCONDITION_AT_RETURN]) and at the end of its body. */
    enum class ProofClause {
        ASSERTION, REFUTATION, LAW, CLASS_LAW, PRECONDITION, POSTCONDITION, POSTCONDITION_AT_RETURN, POSTCONDITION_AT_END,
        LOOP_INVARIANT, EXHAUSTIVE_WHEN, EXCEPTIONAL_POSTCONDITION, UNKNOWN_EXCEPTION_CLASS,
        /** What an object with an owner mark, or with a token slot, stores in the declared property. */
        OWNER_MARK,
        /** That the object whose declared property is written is not frozen. */
        OWNER_MARK_WRITE,
        /** Where an exception may leave a function, its `throwsOnlyIf` condition. */
        THROWS_ONLY_IF,
        /** A write to, or a call that may change, an object that the `changes` clause of the function does not list. */
        CHANGES,
        /** An operation that may change any shared object, in a function with a `changes` clause. */
        UNKNOWN_CHANGE,
        /** The laws that a `@LawfulEquality` class proves of its `equals` and `hashCode`. */
        EQUALITY_REFLEXIVE, EQUALITY_SYMMETRIC, EQUALITY_TRANSITIVE, EQUALITY_SAME_CLASS, EQUALITY_HASH_CODE,
    }
    /** The point of a loop at which its invariant is checked. */
    enum class LoopPhase { ENTRY, PRESERVATION, EXIT }
    data class Proof(
        val clause: ProofClause,
        val declaration: FirBasedSymbol<*>? = null,
        val subject: String? = null,
        /** The failing clause expression, when it lies apart from the diagnostic's location. */
        val clauseSource: KtSourceElement? = null,
        val loopPhase: LoopPhase? = null,
    ) : KotlinCondition
    /** Where an exception may leave a function that is exception-free by default, what raises it. */
    enum class ExceptionSource {
        /** A `throw` or another operation that throws when its condition fails, including the thrown value's construction. */
        THROW,
        /** A call whose callee has no `throwsOnlyIf` condition, or an operation that calls such code. */
        UNSPECIFIED_CALL,
        /** A call whose callee's `throwsOnlyIf` condition may hold. */
        THROWING_CALL,
        /** An invocation of a function object. */
        FUNCTION_OBJECT,
        /** Any exit inside a `try` with a `catch`, which may receive the exception. */
        TRY,
    }
    /** An exception that may leave [declaration], raised by [source]; [callee] is the called declaration that raises it, when a call does. */
    data class ExceptionEscape(
        val source: ExceptionSource,
        val declaration: FirBasedSymbol<*>?,
        val callee: FirCallableSymbol<*>? = null,
    ) : KotlinCondition {
        /** `library` when [callee] is read from a compiled dependency, else `source`; `null` without a callee. */
        val calleeOrigin: String?
            get() = callee?.let { if (it.isLibraryDeclaration()) "library" else "source" }

        /** The fully qualified name of [callee], fake overrides resolved to the declaration they inherit. */
        val calleeName: String?
            get() = callee?.unwrapFakeOverrides()?.let { it.callableId?.asSingleFqName()?.asString() ?: it.name.asString() }
    }
    data class IntegerOverflow(val operation: String, val resultType: String, val lower: String, val upper: String) : KotlinCondition
    data class DivisionByZero(val operation: String) : KotlinCondition
    data class CastFailure(val target: String) : KotlinCondition
    data object NullAssertion : KotlinCondition
    enum class ReturnValue { TRUE, FALSE, NULL, NON_NULL, ANY }
    data class Returns(val effect: ReturnValue) : KotlinCondition
    data class Conditional(val effect: ReturnValue, val predicate: KotlinPredicate) : KotlinCondition
    enum class Bound { NEGATIVE, NOT_BELOW_SIZE }
    /** A bound on the index of an array element access; [symbol] is the variable read as the array, if any. */
    data class Index(val symbol: FirBasedSymbol<*>?, val bound: Bound) : KotlinCondition
    enum class StringBound { NEGATIVE, NOT_BELOW_LENGTH, ABOVE_LENGTH, START_AFTER_END }
    /** A bound on [index], the index parameter of the `String` member [member], that a call must respect. */
    data class StringIndex(val member: String, val index: String, val bound: StringBound) : KotlinCondition
    enum class OwnershipSite { UNFOLD, FOLD, CONSTRUCTION, HAVOC, LOOP_HEAD, PRECONDITION, POSTCONDITION }
    data class Ownership(val path: String, val site: OwnershipSite, val function: String? = null) : KotlinCondition
    enum class OverrideClause { PRECONDITION, POSTCONDITION, THROWS_ONLY_IF }
    data class Override(val overridden: String, val clause: OverrideClause) : KotlinCondition
    enum class SkipReason {
        CONVERSION_ERRORS, UNIQUENESS_OR_LOCALITY_ERRORS, UNSUPPORTED_OWNERSHIP, INTERNAL_ERROR, MISSING_TERMINATION_MEASURE,
    }
    data class Skipped(val reason: SkipReason, val function: FirBasedSymbol<*>?) : KotlinCondition
    /** Evidence retains details independently of stable machine-readable reasons. */
    data class Translation(val reason: String, val detail: String) : KotlinCondition
    data class Tool(val reason: String, val detail: String) : KotlinCondition
    /** The verifier did not finish the program of [declaration] within [seconds]. */
    data class Timeout(val declaration: String, val seconds: Int) : KotlinCondition
    data object UntrackedWrite : KotlinCondition
    /** A call of [member], whose specification owns a receiver that the call does not own. */
    data class UncheckedLibraryCall(val member: String) : KotlinCondition
    /** Which kind of call or read produced an [OpaqueCall]. */
    enum class OpaqueReason { NO_MODEL, READ_NO_MODEL, TOP_LEVEL_PROPERTY, UNKNOWN_EQUALITY }
    /** An opaque call of [callee], or read of the property [callee] (SPECIFICATIONS.md, "Verification Control"). */
    data class OpaqueCall(val callee: String, val reason: OpaqueReason) : KotlinCondition
    /** A recursive call that may not decrease the caller's termination measure. */
    data object Termination : KotlinCondition
    /** A loop iteration that may not decrease the loop's termination measure. */
    data object LoopTermination : KotlinCondition
    /** Backend obligations without Kotlin provenance remain explicitly unclassified. */
    data object Unclassified : KotlinCondition
}

data class RelatedLocation(val role: String, val source: KtSourceElement)
data class BackendEvidence(val errorId: String, val reasonId: String, val detail: String)

sealed interface CounterexampleValue {
    data class Integer(val value: java.math.BigInteger) : CounterexampleValue
    data class BooleanValue(val value: Boolean) : CounterexampleValue
    data class Character(val value: Char) : CounterexampleValue
    data object Null : CounterexampleValue
    data class EnumLike(val names: List<String>) : CounterexampleValue
}

data class CounterexampleBinding(
    val path: String,
    val value: CounterexampleValue,
    val source: KtSourceElement? = null,
    /** Null denotes the failing state; a label identifies a captured heap. */
    val oldState: String? = null,
)

/** [unchecked] says the model was not evaluated against the failing check, so it may not show the failure. */
data class Counterexample(val bindings: List<CounterexampleBinding>, val unchecked: Boolean = false)

/** Kotlin origins identify cloned obligations; unattributed obligations retain backend node identity. */
@Suppress("UseDataClass")
class ObligationIdentity private constructor(private val location: Any, private val proposition: Any, private val origin: Any?) {
    constructor(location: Any, proposition: Any) : this(location, proposition, null)

    companion object {
        fun atOrigin(origin: Any): ObligationIdentity = ObligationIdentity(origin, origin, origin)
    }

    override fun equals(other: Any?): Boolean = other is ObligationIdentity &&
        if (origin != null || other.origin != null) origin == other.origin
        else location === other.location && proposition === other.proposition

    override fun hashCode(): Int = origin?.hashCode()
        ?: (31 * System.identityHashCode(location) + System.identityHashCode(proposition))
}

data class Failure(
    val kind: FailureKind,
    val primary: KtSourceElement?,
    val condition: KotlinCondition,
    val obligation: ObligationIdentity = ObligationIdentity(condition, condition),
    val related: List<RelatedLocation> = emptyList(),
    val counterexample: Counterexample? = null,
    val backend: BackendEvidence? = null,
    val errorStyle: ErrorStyle = ErrorStyle.USER_FRIENDLY,
    /** The location in another file that [primary] stands for. */
    val foreignOrigin: KtSourceElement? = null,
)
