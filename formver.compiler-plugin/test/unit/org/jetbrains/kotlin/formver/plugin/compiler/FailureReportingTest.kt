package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.OwnerMarkRule
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.viper.ast.unwrapOr
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.plugin.compiler.reporting.*
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.core.names.SimpleNameResolver
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.errors.VerificationError
import org.jetbrains.kotlin.formver.viper.seqOf
import viper.silver.ast.*
import viper.silver.plugin.standard.termination.FunctionTerminationError
import viper.silver.plugin.standard.termination.TupleDecreasesFalse
import viper.silver.verifier.errors
import viper.silver.verifier.reasons
import kotlin.test.*

class FailureReportingTest {
    private val pos = `NoPosition$`.`MODULE$`
    private val info = `NoInfo$`.`MODULE$`
    private val trafos = `NoTrafos$`.`MODULE$`

    private fun metadata(role: SourceRole?): Info = with(SimpleNameResolver()) { role.asInfo.toSilver() }

    private fun assertFailed(condition: Exp, statementInfo: Info = info): VerificationError =
        VerificationError(errors.AssertFailed(Assert(condition, pos, statementInfo, trafos), reasons.AssertionFalse(condition), false))

    private fun failure(role: SourceRole? = null): VerificationError =
        metadata(role).let { assertFailed(FalseLit(pos, it, trafos), it) }

    @Test
    fun `backend failures without a source role are structured errors with both reason IDs`() {
        val backend = failure()
        val problem = backend.toFailure(null)
        assertEquals(FailureKind.VIPER_VERIFICATION_ERROR, problem.kind)
        assertEquals(KotlinCondition.Unclassified, problem.condition)
        assertEquals(backend.result.id(), problem.backend!!.errorId)
        assertEquals(backend.result.reason().id(), problem.backend!!.reasonId)
        assertNull(problem.primary)
        assertNull(problem.counterexample)
        assertTrue(problem.related.isEmpty())

        val rendered = FailureToFirRenderer.message(problem)
        assertContains(rendered, "${backend.result.id()}/${backend.result.reason().id()}")
        assertFailsWith<IllegalArgumentException> {
            FailureToFirRenderer.message(problem.copy(backend = null))
        }
    }

    @Test
    fun `role adapter covers every proof failure kind`() {
        val roles = listOf(
            SourceRole.ReturnsEffect.Bool(true),
            SourceRole.Proof(KotlinCondition.ProofClause.ASSERTION),
            SourceRole.ConditionalEffect(SourceRole.ReturnsEffect.Wildcard, SourceRole.Condition.Constant(false)),
            SourceRole.ArrayElementAccessCheck(SourceRole.ArrayElementAccessCheck.Bound.NEGATIVE, null),
            SourceRole.Ownership("x", SourceRole.Ownership.Site.Fold),
            SourceRole.OverrideRefinement("base", SourceRole.OverrideRefinement.Clause.POSTCONDITION, Position.NoPosition),
            SourceRole.Arithmetic(KotlinCondition.IntegerOverflow("+", "Int", "-2147483648", "2147483647")),
            SourceRole.Arithmetic(KotlinCondition.DivisionByZero("/")),
        )
        val problems = roles.map { failure(it).toFailure(null) } + failure().toFailure(null)
        assertEquals(setOf(
            FailureKind.UNEXPECTED_RETURNED_VALUE, FailureKind.CONDITIONAL_EFFECT_ERROR,
            FailureKind.POSSIBLE_INDEX_OUT_OF_BOUND, FailureKind.OWNERSHIP_NOT_ESTABLISHED,
            FailureKind.OVERRIDE_NOT_REFINING,
            FailureKind.VIPER_VERIFICATION_ERROR, FailureKind.VERIFICATION_CONDITION_NOT_ESTABLISHED,
            FailureKind.INTEGER_OVERFLOW, FailureKind.DIVISION_BY_ZERO,
        ), problems.map { it.kind }.toSet())
        assertEquals(KotlinCondition.ReturnValue.TRUE, (problems[0].condition as KotlinCondition.Returns).effect)
        assertEquals(KotlinCondition.Bound.NEGATIVE, (problems[3].condition as KotlinCondition.Index).bound)
    }

    @Test
    fun `arithmetic definedness takes precedence over the containing clause`() {
        val condition = KotlinCondition.IntegerOverflow("+", "Int", "-2147483648", "2147483647")
        val proposition = FalseLit(pos, metadata(SourceRole.Arithmetic(condition)), trafos)
        val problem = assertFailed(proposition, metadata(SourceRole.Proof(KotlinCondition.ProofClause.POSTCONDITION))).toFailure(null)
        assertEquals(FailureKind.INTEGER_OVERFLOW, problem.kind)
        assertEquals(condition, problem.condition)
    }

    @Test
    fun `statement provenance survives a transformed proposition without metadata`() {
        val refutation = metadata(SourceRole.Proof(KotlinCondition.ProofClause.REFUTATION))
        val problem = assertFailed(FalseLit(pos, info, trafos), refutation).toFailure(null)
        assertEquals(FailureKind.VERIFICATION_CONDITION_NOT_ESTABLISHED, problem.kind)
        assertEquals(KotlinCondition.Proof(KotlinCondition.ProofClause.REFUTATION), problem.condition)
        assertNotNull(problem.backend)
        assertNull(problem.counterexample)
    }

    @Test
    fun `expression metadata carries contract clauses through backend failures`() {
        listOf(KotlinCondition.ProofClause.PRECONDITION, KotlinCondition.ProofClause.POSTCONDITION).forEach { clause ->
            val expression = with(SimpleNameResolver()) {
                org.jetbrains.kotlin.formver.viper.ast.Exp.WithInfo(
                    org.jetbrains.kotlin.formver.viper.ast.Exp.BoolLit(false), SourceRole.Proof(clause).asInfo,
                ).toSilver()
            }
            assertIs<FalseLit>(expression)
            val backend = assertFailed(expression)
            val reasonNode = backend.unverifiableProposition
            assertSame(expression, reasonNode.node)
            assertEquals(SourceRole.Proof(clause), reasonNode.getInfoOrNull<SourceRole>())
            assertEquals(KotlinCondition.Proof(clause), backend.toFailure(null).condition)
        }
    }

    @Test
    fun `termination reasons retain declaration metadata without treating it as a proof clause`() {
        val role = SourceRole.Arithmetic(KotlinCondition.DivisionByZero("/"))
        val function = Function("recursive", seqOf<LocalVarDecl>(), `Bool$`.`MODULE$`,
            seqOf<Exp>(), seqOf<Exp>(), scala.Option.empty(), pos, metadata(role), trafos)
        val call = FuncApp("recursive", seqOf<Exp>(), pos, info, `Bool$`.`MODULE$`, trafos)
        val backend = VerificationError(FunctionTerminationError(call, TupleDecreasesFalse(function), false))

        val reasonNode = backend.unverifiableProposition
        assertSame(function, reasonNode.node)
        assertEquals(role, reasonNode.getInfoOrNull<SourceRole>())
        val problem = backend.toFailure(null)
        assertEquals(FailureKind.TERMINATION_NOT_ESTABLISHED, problem.kind)
        assertEquals(KotlinCondition.Termination, problem.condition)
        assertTrue(ReportedVerifierErrors().add(backend, null))
    }

    @Test
    fun `postcondition origin remains related to the failing implementation`() {
        val clause = diagnosticSource(10)
        val implementation = diagnosticSource(20)
        val backend = with(SimpleNameResolver()) {
            val expression = org.jetbrains.kotlin.formver.viper.ast.Exp.WithInfo(
                org.jetbrains.kotlin.formver.viper.ast.Exp.BoolLit(false, Position.Wrapped(clause)),
                SourceRole.Proof(KotlinCondition.ProofClause.POSTCONDITION).asInfo,
            ).toSilver()
            val member = Method("implementation", seqOf<LocalVarDecl>(), seqOf<LocalVarDecl>(),
                seqOf<Exp>(), seqOf(expression), scala.Option.empty(), Position.Wrapped(implementation).toSilver(), info, trafos)
            VerificationError(errors.PostconditionViolated(expression, member, reasons.AssertionFalse(expression), false))
        }
        val primary = backend.reportingPosition(implementation).unwrapOr<KtSourceElement> { null }
        val problem = backend.toFailure(primary)
        assertSame(implementation, problem.primary)
        assertEquals(KotlinCondition.Proof(KotlinCondition.ProofClause.POSTCONDITION, clauseSource = clause), problem.condition)
        assertEquals(listOf(clause), problem.related.map { it.source })
        assertSame(implementation, backend.reportingPosition(diagnosticSource(30)).unwrapOr<KtSourceElement> { null })
    }

    @Test
    fun `expression annotations do not hide the violated obligation`() {
        val proposition = FalseLit(pos, metadata(SourceRole.ReturnsEffect.Bool(true)), trafos)
        val problem = assertFailed(proposition, metadata(SourceRole.Condition.Constant(false))).toFailure(null)
        assertEquals(FailureKind.UNEXPECTED_RETURNED_VALUE, problem.kind)
        assertEquals(KotlinCondition.Returns(KotlinCondition.ReturnValue.TRUE), problem.condition)
    }

    @Test
    fun `observer permission failures remain specific inside annotated proof clauses`() {
        val source = diagnosticSource(10)
        val observer = metadata(SourceRole.ObserverAccess(Position.Wrapped(source)))
        val predicate = PredicateAccess(seqOf<Exp>(), "observer", pos, observer, trafos)
        val proof = metadata(SourceRole.Proof(KotlinCondition.ProofClause.POSTCONDITION))
        val node = Assert(TrueLit(pos, info, trafos), pos, proof, trafos)
        val backend = VerificationError(errors.AssertFailed(node, reasons.InsufficientPermission(predicate), false))
        val problem = backend.toFailure(source)
        assertEquals(FailureKind.OWNERSHIP_NOT_ESTABLISHED, problem.kind)
        assertIs<KotlinCondition.Ownership>(problem.condition)
        assertSame(source, backend.reportingPosition(diagnosticSource(20)).unwrapOr<KtSourceElement> { null })
    }

    private fun callFailure(): VerificationError {
        val condition = FalseLit(pos, info, trafos)
        val call = FuncApp("callee", seqOf<Exp>(condition), pos, metadata(SourceRole.Arithmetic(KotlinCondition.DivisionByZero("/"))), `Bool$`.`MODULE$`, trafos)
        return VerificationError(errors.PreconditionInAppFalse(call, reasons.AssertionFalse(condition), false))
    }

    @Test
    fun `equal clauses at distinct call sites are not deduplicated`() {
        val first = callFailure()
        val second = callFailure()
        assertEquals(first.result.offendingNode(), second.result.offendingNode())
        val reports = ReportedVerifierErrors()
        assertTrue(reports.add(first, null))
        assertTrue(reports.add(second, null))
        assertFalse(reports.add(first, null))
        val firstCall = diagnosticSource(10)
        val secondCall = diagnosticSource(20)
        assertTrue(reports.add(first, firstCall))
        assertTrue(reports.add(second, secondCall))
        assertFalse(reports.add(first, firstCall))
        assertFalse(reports.add(second, secondCall))
    }

    @Test
    fun `cloned backend obligations at one Kotlin origin are deduplicated`() {
        val source = diagnosticSource(10)
        val first = failure(SourceRole.Proof(KotlinCondition.ProofClause.ASSERTION))
        val second = failure(SourceRole.Proof(KotlinCondition.ProofClause.ASSERTION))
        val reports = ReportedVerifierErrors()
        assertTrue(reports.add(first, first.toFailure(source)))
        assertFalse(reports.add(second, second.toFailure(source)))
        assertTrue(reports.add(second, diagnosticSource(20)))
        val assumption = failure(SourceRole.ThrowsAssumption)
        assertFalse(reports.add(assumption, assumption.toFailure(diagnosticSource(30))))
        assertTrue(reports.add(failure(SourceRole.Proof(KotlinCondition.ProofClause.REFUTATION)), source))
        assertTrue(reports.add(assertFailed(TrueLit(pos, info, trafos)), source))
        fun atExpression(offset: Int): VerificationError {
            val position = with(SimpleNameResolver()) { Position.Wrapped(diagnosticSource(offset)).toSilver() }
            return assertFailed(FalseLit(position, info, trafos))
        }
        assertTrue(reports.add(atExpression(30), source))
        assertTrue(reports.add(atExpression(40), source))
    }

    @Test
    fun `presentation modes retain structured evidence without changing the obligation`() {
        val problem = failure(SourceRole.ReturnsEffect.Bool(true)).toFailure(null)
        val friendly = FailureToFirRenderer.message(problem, ErrorStyle.USER_FRIENDLY)
        val original = FailureToFirRenderer.message(problem, ErrorStyle.ORIGINAL_VIPER)
        val both = FailureToFirRenderer.message(problem, ErrorStyle.BOTH)
        assertNotEquals(friendly, original)
        assertTrue(original.contains(problem.backend!!.errorId))
        assertTrue(original.contains(problem.backend!!.reasonId))
        assertTrue(original.contains(problem.backend!!.detail))
        assertTrue(both.startsWith(friendly))
        assertTrue(both.contains(problem.backend!!.detail))
        assertEquals(both, FailureToFirRenderer.message(problem.copy(errorStyle = ErrorStyle.BOTH)))
    }

    @Test
    fun `skipped verification carries a coded cause independently of presentation`() {
        KotlinCondition.SkipReason.entries.forEach { reason ->
            val problem = Failure(FailureKind.VERIFICATION_SKIPPED, null, KotlinCondition.Skipped(reason, null))
            ErrorStyle.entries.forEach { style ->
                assertTrue(FailureToFirRenderer.message(problem, style).contains(reason.name))
            }
        }
    }

    @Test
    fun `exceptions without an explicit reason carry the default machine reason`() {
        assertEquals(UnsupportedReason.KOTLIN_CONSTRUCT, UnsupportedFeatureException(null, "test construct").reason)
        val cause = IllegalStateException("test invariant")
        val internal = assertFailsWith<SnaktInternalException> {
            attributingFailuresTo(null) { throw cause }
        }
        assertSame(cause, internal.cause)
        assertEquals(InternalReason.UNEXPECTED_EXCEPTION, internal.reason)
        assertEquals(InternalReason.INVARIANT_BROKEN, SnaktInternalException(null, "test state").reason)
    }

    @Test
    fun `unsupported feature reasons survive attribution and the FIR boundary`() {
        val source = diagnosticSource(10)
        UnsupportedReason.entries.forEach { reason ->
            val original = UnsupportedFeatureException(source, "test construct", reason)
            val exception = assertFailsWith<UnsupportedFeatureException> {
                attributingFailuresTo(diagnosticSource(20)) { throw original }
            }
            assertSame(original, exception)
            assertFirDiagnostic(Failure(FailureKind.UNSUPPORTED_FEATURE, exception.source,
                KotlinCondition.Translation(exception.reason.name, exception.message)))
        }
    }

    @Test
    fun `every specification family preserves its rule through the common FIR adapter`() {
        val source = diagnosticSource(10)
        val problems = listOf(
            Failure(FailureKind.INVALID_SPEC_OF, source, KotlinCondition.SpecOf(SpecOfRule.BODY_SHAPE)),
            Failure(FailureKind.INVALID_EXTERNAL_SPEC, source, KotlinCondition.ExternalSpec(ExternalSpecRule.DUPLICATE_MEMBER, "a.B")),
            Failure(FailureKind.EXTERNAL_SPEC_OF_VERIFIED_DECLARATION, source,
                KotlinCondition.ExternalSpec(ExternalSpecRule.VERIFIED_TARGET, "a.f")),
            Failure(FailureKind.EXTERNAL_SPEC_VACUOUS, source, KotlinCondition.ExternalSpec(ExternalSpecRule.VACUOUS_LAWS, "a.B")),
            Failure(FailureKind.INVALID_EXPOSES, source, KotlinCondition.Exposes(ExposesRule.BINDING_SHAPE)),
            Failure(FailureKind.INVALID_OBSERVER, source, KotlinCondition.Observer(ObserverRule.GHOST_OWNER)),
            Failure(FailureKind.INVALID_LAW, source, KotlinCondition.Law(LawRule.BODY)),
            Failure(FailureKind.INVALID_LEMMA, source, KotlinCondition.Lemma(LemmaRule.BODY)),
            Failure(FailureKind.INVALID_ONLY_RUNS_ARGUMENT, source, KotlinCondition.OnlyRunsArgument(OnlyRunsArgumentRule.BODY)),
            Failure(FailureKind.INVALID_OWNER_MARK, source, KotlinCondition.OwnerMark(OwnerMarkRule.CLASS, FirRegularClassSymbol(ClassId.topLevel(FqName("example.Node"))))),
        )
        assertEquals(FailureKind.entries.filter { it.category == FailureCategory.SPECIFICATION }.toSet(),
            problems.map { it.kind }.toSet())
        problems.forEach(::assertFirDiagnostic)
    }

    @Test
    fun `tool failures and untracked writes reach the common FIR adapter`() {
        val source = diagnosticSource(10)
        val problems = FailureKind.entries.filter { it.category == FailureCategory.TOOL }.map { kind ->
            Failure(kind, source, KotlinCondition.Tool("TEST_REASON", "test evidence"))
        } + Failure(FailureKind.UNTRACKED_WRITE, source, KotlinCondition.UntrackedWrite)
        problems.forEach(::assertFirDiagnostic)
    }

    @Test
    fun `every failure kind has its own rendered diagnostic with a fixed severity`() {
        val warnings = setOf(
            FailureKind.EXTERNAL_SPEC_OF_VERIFIED_DECLARATION, FailureKind.UNTRACKED_WRITE, FailureKind.UNCHECKED_LIBRARY_CALL,
            FailureKind.OPAQUE_CALL, FailureKind.UNSUPPORTED_FEATURE, FailureKind.VERIFICATION_SKIPPED,
        )
        FailureKind.entries.forEach { kind ->
            assertEquals(kind.name, kind.factory.name)
            assertEquals(if (kind in warnings) Severity.WARNING else Severity.ERROR, kind.factory.severity, kind.name)
            assertNotNull(FailureToFirRenderer.MAP[kind.factory], kind.name)
        }
        assertEquals(FailureCategory.TRANSLATION, FailureKind.VERIFICATION_SKIPPED.category)
        assertEquals(FailureCategory.TOOL, FailureKind.INVALID_VIPER_PROGRAM.category)
    }

    @Test
    fun `counterexample coordinates handle the first line and reset after a newline`() {
        val problem = failure().toFailure(null)
        val value = CounterexampleValue.Integer(7.toBigInteger())
        val file = diagnosticFile("abc\ndef")
        val rendered = FailureToFirRenderer.message(problem.copy(counterexample = Counterexample(listOf(
            CounterexampleBinding("firstLine", value, diagnosticSource(2, file)),
            CounterexampleBinding("nextLine", value, diagnosticSource(4, file)),
        ))))
        val coordinates = Regex("""\((\d+):(\d+)\)$""", RegexOption.MULTILINE).findAll(rendered)
            .map { match -> match.groupValues[1].toInt() to match.groupValues[2].toInt() }.toList()
        assertEquals(listOf(1 to 3, 2 to 1), coordinates)
    }

    @Test
    fun `presentation and counterexample slots do not identify obligations`() {
        val problem = failure().toFailure(null)
        val reports = ReportedVerifierErrors()
        assertTrue(reports.add(problem))
        assertFalse(reports.add(problem.copy(errorStyle = ErrorStyle.BOTH)))
        assertFalse(reports.add(problem.copy(backend = problem.backend!!.copy(detail = "different backend detail"))))
        assertFalse(reports.add(problem.copy(counterexample = Counterexample(listOf(
            CounterexampleBinding("x", CounterexampleValue.Integer(7.toBigInteger())),
        )))))
    }
}
