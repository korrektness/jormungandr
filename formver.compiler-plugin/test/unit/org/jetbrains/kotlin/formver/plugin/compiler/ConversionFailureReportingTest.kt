package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.core.conversion.AccessPolicy
import org.jetbrains.kotlin.formver.core.diagnostics.ErrorCollectionContext
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignatureImpl
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureImpl
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallableImpl
import org.jetbrains.kotlin.formver.core.embeddings.types.FunctionTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.names.DispatchReceiverName
import org.jetbrains.kotlin.formver.core.names.SimpleKotlinName
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PathStep
import org.jetbrains.kotlin.formver.core.purity.checkReadOnlyVarReads
import org.jetbrains.kotlin.formver.core.purity.checkValidity
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import kotlin.test.*

class ConversionFailureReportingTest {
    private class Errors : ErrorCollectionContext {
        val failures = mutableListOf<Failure>()
        override fun reportPurityViolation(source: KtSourceElement?, condition: PurityCondition, related: List<RelatedLocation>) {
            failures += purityFailure(source, condition, related)
        }
        override fun reportUnsupportedOwnership(source: KtSourceElement?, condition: ConversionOwnershipCondition) {
            failures += unsupportedOwnershipFailure(source, condition)
        }
        override fun reportUntrackedWrite(source: KtSourceElement?) = error("Unexpected write")
        override fun reportWarning(warning: Failure) = error("Unexpected warning")
        override fun reportUnsupportedFeature(source: KtSourceElement?, msg: String, reason: UnsupportedReason) =
            error("Unexpected unsupported feature")
    }

    private val symbol = FirRegularClassSymbol(ClassId.topLevel(FqName("example.Owner")))
    private val root = FirVariableEmbedding(SimpleKotlinName(Name.identifier("root")), buildType { any() }, symbol)
    private val property = FirRegularPropertySymbol(CallableId(FqName("example"), Name.identifier("member")))
    private val field = object : FieldEmbedding {
        override val name = SimpleKotlinName(Name.identifier("member"))
        override val type = root.type
        override val viperType = Type.Ref
        override val accessPolicy = AccessPolicy.BY_RECEIVER_UNIQUENESS
        override val includeInShortDump = false
        override val symbol = property
    }

    private val callee = FirNamedFunctionSymbol(CallableId(FqName("example"), Name.identifier("callee")))

    private fun arrayGet(receiver: ExpEmbedding, owned: Boolean) =
        PrimitiveArrayGet(PrimitiveArrayEmbedding.INT, receiver, IntLit(0), owned)

    private fun ExpEmbedding.readFailures(vararg consumed: SymbolicName): List<Failure> =
        Errors().also { checkReadOnlyVarReads(diagnosticSource(0), it, consumed.toSet()) }.failures

    private fun ExpEmbedding.rejectedRead(vararg consumed: SymbolicName): ConversionOwnershipCondition.Read =
        assertIs<ConversionOwnershipCondition.Read>(readFailures(*consumed).single().condition)

    private fun assertDiagnostic(failure: Failure, kind: FailureKind) {
        assertEquals(kind, failure.kind)
        assertFirDiagnostic(failure)
    }

    @Test
    fun `fold absence conversion retains paths loss sites and FIR provenance`() {
        val current = diagnosticSource(0)
        val origin = diagnosticSource(10)
        val path = OwnedPath(root)
        val movedTo = OwnedPath(PlaceholderVariableEmbedding(SimpleKotlinName(Name.identifier("target")), root.type))
        val reasons = listOf(
            Absence.NeverHeld to OwnershipAbsenceReason.NEVER_HELD,
            Absence.Released(origin) to OwnershipAbsenceReason.CONSUMED,
            Absence.Moved(movedTo, origin) to OwnershipAbsenceReason.MOVED,
            Absence.Forgotten(origin) to OwnershipAbsenceReason.JOINED,
            Absence.Framed(origin) to OwnershipAbsenceReason.FRAMED,
        )
        reasons.forEach { (absence, reason) ->
            val original = FoldFailure.NotHeld<VariableEmbedding, PathStep, ClassTypeEmbedding, KtSourceElement?>(path, path, absence)
            val exception = FoldStateException(current, original.toCondition())
            val condition = exception.condition
            val problem = unsupportedOwnershipFailure(exception.source, condition)
            assertEquals(FoldOwnershipRule.NOT_HELD, condition.rule)
            assertSame(symbol, condition.path!!.root.symbol)
            assertEquals(condition.path, condition.absent)
            assertEquals(reason, condition.absence!!.reason)
            if (reason == OwnershipAbsenceReason.NEVER_HELD) assertTrue(problem.related.isEmpty())
            else assertSame(origin, problem.related.single().source)
            if (reason == OwnershipAbsenceReason.MOVED) assertEquals("target", condition.absence!!.target!!.root.name)
            assertEquals(FailureToFirRenderer.message(problem), exception.message)
        }
    }

    @Test
    fun `every fold rule reaches the shared FIR adapter with structured evidence`() {
        val path = OwnedPath(root).toConversionPath()
        val conditions = listOf(
            FoldOwnershipCondition(FoldOwnershipRule.NOT_HELD, path, path, OwnershipAbsence(OwnershipAbsenceReason.NEVER_HELD)),
            FoldOwnershipCondition(FoldOwnershipRule.HOLE_BELOW, path, path, OwnershipAbsence(OwnershipAbsenceReason.CONSUMED)),
            FoldOwnershipCondition(FoldOwnershipRule.NOT_SUPERTYPE, path, typeName = "Owner"),
            FoldOwnershipCondition(FoldOwnershipRule.LOOP_INVARIANT_HOLE, path, path),
            FoldOwnershipCondition(FoldOwnershipRule.UNTRACKED_WRITE_RECEIVER),
            FoldOwnershipCondition(FoldOwnershipRule.BORROWED_ASSIGNMENT, path),
            FoldOwnershipCondition(FoldOwnershipRule.DOWNCAST),
            FoldOwnershipCondition(FoldOwnershipRule.BORROWED_VIEW_ESCAPE,
                path.copy(members = listOf(ConversionOwnershipPath.Member(property, "member")))),
            FoldOwnershipCondition(FoldOwnershipRule.MOVED_OPERAND, path),
            FoldOwnershipCondition(FoldOwnershipRule.SHARED_OPERAND, path),
            FoldOwnershipCondition(FoldOwnershipRule.REPLACED_OPERAND, path),
        )
        assertEquals(FoldOwnershipRule.entries.toSet(), conditions.map { it.rule }.toSet())
        val current = diagnosticSource(0)
        conditions.forEach { condition ->
            val problem = unsupportedOwnershipFailure(current, condition)
            assertSame(current, problem.primary)
            assertSame(condition, problem.condition)
            assertDiagnostic(problem, FailureKind.UNSUPPORTED_OWNERSHIP)
            if (condition.rule == FoldOwnershipRule.BORROWED_VIEW_ESCAPE) {
                val evidence = assertNotNull(assertIs<FoldOwnershipCondition>(problem.condition).path)
                assertSame(symbol, evidence.root.symbol)
                assertSame(property, evidence.members.single().symbol)
                assertContains(FailureToFirRenderer.message(problem), "root.member")
            }
        }
    }

    @Test
    fun `every purity rule uses the structured adapter and shared renderer`() {
        for (rule in PurityRule.entries) {
            val condition = PurityCondition(rule, symbol)
            val failure = purityFailure(diagnosticSource(0), condition)
            assertSame(condition, failure.condition)
            assertDiagnostic(failure, FailureKind.PURITY_VIOLATION)
        }
    }

    @Test
    fun `purity traversal attributes assertion and refutation failures to their conditions`() {
        val file = diagnosticFile()
        val fallback = diagnosticSource(0, file)
        val conditionSource = diagnosticSource(10, file)
        for ((embedding, rule) in listOf(
            Assert(WithPosition(Unreachable, conditionSource)) to PurityRule.ASSERT_CONDITION,
            Refute(WithPosition(Unreachable, conditionSource)) to PurityRule.REFUTE_CONDITION,
        )) {
            val errors = Errors()
            assertFalse(embedding.checkValidity(fallback, errors))
            val failure = errors.failures.single()
            assertSame(conditionSource, failure.primary)
            val condition = assertIs<PurityCondition>(failure.condition)
            assertEquals(rule, condition.rule)
            assertFalse(condition.inlined)
            assertTrue(failure.related.isEmpty())
        }
        assertTrue(Assert(BooleanLit(true)).checkValidity(fallback, Errors()))
    }

    @Test
    fun `purity traversal reports a condition from another file at the closest position in the checked file`() {
        val file = diagnosticFile()
        val callSource = diagnosticSource(5, file)
        val inlinedSource = diagnosticSource(10)
        val errors = Errors()
        val call = WithPosition(WithPosition(Assert(WithPosition(Unreachable, inlinedSource)), inlinedSource), callSource)
        assertFalse(call.checkValidity(diagnosticSource(0, file), errors))
        val failure = errors.failures.single()
        assertSame(callSource, failure.primary)
        assertTrue(assertIs<PurityCondition>(failure.condition).inlined)
        assertEquals(listOf(inlinedSource), failure.related.map { it.source })
        assertDiagnostic(failure, FailureKind.PURITY_VIOLATION)
    }

    @Test
    fun `read-only traversal covers all read categories without preformatted payloads`() {
        val reads = listOf(
            FieldAccess(root, field, false), arrayGet(root, owned = false),
            IntArrayContents(root, false), StringBuilderLength(root, false),
        )
        val conditions = reads.map { read ->
            val failure = read.readFailures().single()
            assertDiagnostic(failure, FailureKind.UNSUPPORTED_OWNERSHIP)
            assertIs<ConversionOwnershipCondition.Read>(failure.condition)
        }
        assertEquals(ConversionOwnershipCondition.ReadKind.entries.toSet(), conditions.map { it.kind }.toSet())
        conditions.forEach {
            assertEquals(ConversionOwnershipCondition.ReadReason.NEEDS_UNIQUE_RECEIVER, it.reason)
            assertSame(symbol, it.receiver!!.root.symbol)
        }
        assertSame(property, conditions.first().property)
    }

    @Test
    fun `receiver paths preserve raw root and member symbols`() {
        val path = arrayGet(PrimitiveFieldAccess(root, field), owned = false).rejectedRead().receiver!!
        assertSame(symbol, path.root.symbol)
        assertEquals("root", path.root.name)
        assertSame(property, path.members.single().symbol)
        assertEquals("member", path.members.single().name)
    }

    @Test
    fun `old clears consumption context but still requires ownership`() {
        val owned = arrayGet(root, owned = true)
        assertEquals(ConversionOwnershipCondition.ReadReason.CONSUMED_ROOT, owned.rejectedRead(root.name).reason)
        assertTrue(Old(owned).readFailures(root.name).isEmpty())
        assertEquals(ConversionOwnershipCondition.ReadReason.NEEDS_UNIQUE_RECEIVER,
            Old(arrayGet(root, owned = false)).rejectedRead(root.name).reason)
    }

    @Test
    fun `consumed receiver identity is retained separately from presentation`() {
        val receiver = root.copy(name = DispatchReceiverName)
        val failure = StringBuilderLength(receiver, true).readFailures(receiver.name).single()
        val condition = assertIs<ConversionOwnershipCondition.Read>(failure.condition)
        assertEquals(ConversionOwnershipPath.Kind.DISPATCH_RECEIVER, condition.receiver!!.root.kind)
        assertSame(symbol, condition.receiver!!.root.symbol)
        assertDiagnostic(failure, FailureKind.UNSUPPORTED_OWNERSHIP)
    }

    @Test
    fun `pure calls through consumed unique arguments retain callee and argument provenance`() {
        val parameter = root.copy(isUnique = true)
        val signature = FunctionSignatureImpl(
            FunctionTypeEmbedding(null, null, listOf(root.type), root.type, false),
            null, null, listOf(parameter), root, true,
        )
        val function = NonInlineCallableImpl(NamedFunctionSignatureImpl(signature, root.name, callee), callee)
        val argumentSource = diagnosticSource(10)
        val failure = FunctionCall(function, listOf(WithPosition(root, argumentSource))).readFailures(root.name).single()
        assertSame(argumentSource, failure.primary)
        val condition = assertIs<ConversionOwnershipCondition.ConsumedArgument>(failure.condition)
        assertSame(callee, condition.callee)
        assertSame(symbol, condition.argument.root.symbol)
        assertDiagnostic(failure, FailureKind.UNSUPPORTED_OWNERSHIP)
        assertTrue(Old(FunctionCall(function, listOf(root))).readFailures(root.name).isEmpty())
    }

    @Test
    fun `ownership conditions without a path reach the FIR adapter and missing analysis relates its declaration`() {
        for (rule in ConversionOwnershipCondition.MissingFactsRule.entries) {
            val origin = diagnosticSource(10)
            val condition = ConversionOwnershipCondition.MissingFacts(rule, callee, origin)
            val failure = unsupportedOwnershipFailure(diagnosticSource(0), condition)
            assertSame(callee, assertIs<ConversionOwnershipCondition.MissingFacts>(failure.condition).declaration)
            assertEquals(listOf(RelatedLocation("analysis declaration", origin)), failure.related)
            assertDiagnostic(failure, FailureKind.UNSUPPORTED_OWNERSHIP)
        }
        assertDiagnostic(unsupportedOwnershipFailure(diagnosticSource(0), ConversionOwnershipCondition.TryWithOwnership),
            FailureKind.UNSUPPORTED_OWNERSHIP)
    }
}
