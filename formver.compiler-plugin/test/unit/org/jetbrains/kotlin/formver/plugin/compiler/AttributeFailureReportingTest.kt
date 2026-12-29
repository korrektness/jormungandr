package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.constructClassLikeType
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.locality.plugin.LocalityErrors
import org.jetbrains.kotlin.formver.locality.contract.plugin.LocalityContractErrors
import org.jetbrains.kotlin.formver.type.contract.plugin.FunctionTypeFact
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessErrors
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import kotlin.test.*

class AttributeFailureReportingTest {
    private val owner = FirRegularClassSymbol(ClassId.topLevel(FqName("example.Box")))
    private val path = listOf(owner)
    private val type = owner.classId.constructClassLikeType()

    private val sources = listOf(0, 10, 20).map { diagnosticSource(it) }

    @Test
    fun `every attribute kind uses the common FIR adapter`() {
        val source = sources.first()
        val value = FactTarget.Value(FactPosition.ARGUMENT)
        val context = FactTarget.Context(type)
        val problems = listOf(
            LocalityErrors.LOCALITY_MISMATCH.failure(source, value, Locality.Global, Locality.Local),
            LocalityErrors.CONTEXT_LOCALITY_MISMATCH.failure(source, context, Locality.Global, Locality.Local),
            LocalityContractErrors.LOCALITY_CONTRACT_MISMATCH.failure(source, value, null, null),
            LocalityContractErrors.CONTEXT_LOCALITY_CONTRACT_MISMATCH.failure(source, context, null, null),
            UniquenessErrors.UNIQUENESS_MISMATCH.failure(source, value, Uniqueness.Unique, Uniqueness.Shared),
            UniquenessErrors.CONTEXT_UNIQUENESS_MISMATCH.failure(source, context, Uniqueness.Unique, Uniqueness.Shared),
            UniquenessErrors.IMMUTABILITY_MISMATCH.failure(source, value, Immutability.Immutable, Immutability.Mutable),
            UniquenessErrors.CONTEXT_IMMUTABILITY_MISMATCH.failure(source, context, Immutability.Immutable, Immutability.Mutable),
            constructionFailure(source, FactPosition.ARGUMENT, ConstructionEscapeFact(owner, ConstructionEscapeFact.Kind.Use, null)),
            localCaptureFailure(source, owner, owner, sources[1]),
            uniqueCaptureFailure(source, path, sources[1]),
            movedAccessFailure(source, path, listOf(sources[1])),
            argumentCollisionFailure(source, FailureKind.INVALID_DUPLICATE_UNIQUE_ARGUMENT, path, path, sources[1]),
            argumentCollisionFailure(source, FailureKind.INVALID_OVERLAPPING_UNIQUE_ARGUMENTS, path, path + owner, sources[1]),
            pathFailure(source, FailureKind.ESCAPE_UNIQUENESS_INCONSISTENCY, path),
            pathFailure(source, FailureKind.EXIT_UNIQUENESS_INCONSISTENCY, path),
            Failure(FailureKind.CONTEXT_ESCAPE_UNIQUENESS_INCONSISTENCY, source, AttributeCondition.Path(path, contextType = type)),
            Failure(FailureKind.OVERFLOW_MODE_CONFLICT, source, KotlinCondition.OverflowModeConflict("plus")),
        ) + listOf(
            FailureKind.INVALID_LOCALITY_TYPE_TARGET, FailureKind.INVALID_UNIQUENESS_TYPE_TARGET,
            FailureKind.INVALID_TYPE_PARAMETER_UNIQUENESS, FailureKind.INVALID_VALUE_TYPE_UNIQUENESS,
            FailureKind.OVERRIDE_UNIQUENESS_MISMATCH, FailureKind.ACTUAL_UNIQUENESS_MISMATCH,
            FailureKind.INVALID_IMMUTABILITY_TYPE_TARGET, FailureKind.INVALID_IMMUTABLE_DECLARATION,
            FailureKind.INVALID_PURE_UNIQUE_RESULT, FailureKind.INVALID_PURE_REFERENCE_RESULT,
            FailureKind.INVALID_UNIQUE_PRED_PLACEMENT,
            FailureKind.INVALID_HELD_ARRAY_USE, FailureKind.INVALID_HELD_ARGUMENT, FailureKind.INVALID_HELD_ANNOTATION,
        ).map { Failure(it, source, AttributeCondition.Rule(it)) }
        assertEquals(FailureKind.entries.filter { it.category == FailureCategory.INVALID_INPUT }.toSet(), problems.map { it.kind }.toSet())
        problems.forEach(::assertFirDiagnostic)
    }

    @Test
    fun `construction escapes keep their origin and raw class symbol`() {
        for (kind in ConstructionEscapeFact.Kind.entries) {
            val escape = ConstructionEscapeFact(owner, kind, null, sources[1])
            val failure = constructionFailure(sources[0], FactPosition.RETURN, escape)
            assertSame(escape, assertIs<AttributeCondition.Construction>(failure.condition).escape)
            assertEquals(listOf(RelatedLocation("construction escape", sources[1])), failure.related)
        }
    }

    @Test
    fun `fact adapters retain raw types and recursively structured contracts`() {
        val nested = FunctionTypeFact(listOf(FunctionTypeFact.ParameterTypeFact(Locality.Local, null)), null)
        val expected = FunctionTypeFact(listOf(FunctionTypeFact.ParameterTypeFact(Locality.Global, nested)), nested)
        val failure = LocalityContractErrors.CONTEXT_LOCALITY_CONTRACT_MISMATCH.failure(
            sources[0], FactTarget.Context(type), expected, nested,
        )
        val condition = assertIs<AttributeCondition.ContractMismatch>(failure.condition)
        assertSame(type, assertIs<FactTarget.Context>(condition.target).type)
        assertEquals(Locality.Global, condition.expected!!.parameters.single().fact)
        assertEquals(Locality.Local, condition.expected!!.parameters.single().function!!.parameters.single().fact)
        assertEquals(Locality.Local, condition.expected!!.result!!.parameters.single().fact)
        assertFirDiagnostic(failure)
    }

    @Test
    fun `move origins are deduplicated and ordered without changing primary highlighting`() {
        val failure = movedAccessFailure(sources[2], path, listOf(sources[1], sources[0], sources[1]))
        assertSame(sources[2], failure.primary)
        assertEquals(sources.take(2), failure.related.map { it.source })
        assertEquals(listOf("move", "move"), failure.related.map { it.role })
        assertSame(owner, assertIs<AttributeCondition.Path>(failure.condition).path.single())
        val withoutMoves = movedAccessFailure(sources[2], path, emptyList())
        assertEquals(FailureToFirRenderer.message(withoutMoves), FailureToFirRenderer.message(failure))
    }

    @Test
    fun `capture boundaries remain separate from the use location`() {
        val failures = listOf(
            localCaptureFailure(sources[0], owner, owner, sources[1]),
            uniqueCaptureFailure(sources[0], path, sources[1]),
        )
        failures.forEach {
            assertSame(sources[0], it.primary)
            assertEquals(listOf(RelatedLocation("capture boundary", sources[1])), it.related)
        }
        assertTrue(uniqueCaptureFailure(sources[0], path, null).related.isEmpty())
        val local = assertIs<AttributeCondition.LocalCapture>(failures[0].condition)
        assertSame(owner, local.symbol)
        assertSame(owner, local.boundary)
    }

    @Test
    fun `a collision reports the opposite argument as a related location`() {
        for (kind in listOf(FailureKind.INVALID_DUPLICATE_UNIQUE_ARGUMENT, FailureKind.INVALID_OVERLAPPING_UNIQUE_ARGUMENTS)) {
            val failure = argumentCollisionFailure(sources[0], kind, path, path + owner, sources[1])
            assertEquals(listOf(RelatedLocation("colliding argument", sources[1])), failure.related)
            assertEquals(path + owner, assertIs<AttributeCondition.Path>(failure.condition).other)
        }
    }
}
