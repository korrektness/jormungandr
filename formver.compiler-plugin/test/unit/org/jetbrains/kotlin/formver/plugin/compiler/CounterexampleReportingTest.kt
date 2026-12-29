package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.core.embeddings.ModelOrigin
import org.jetbrains.kotlin.formver.core.names.SimpleNameResolver
import org.jetbrains.kotlin.formver.plugin.compiler.reporting.toFailure
import org.jetbrains.kotlin.formver.viper.ast.Info
import org.jetbrains.kotlin.formver.viper.errors.VerificationError
import org.jetbrains.kotlin.formver.viper.*
import scala.Option
import scala.Tuple2
import viper.silicon.interfaces.SiliconFailureContext
import viper.silicon.interfaces.SiliconMappedCounterexample
import viper.silicon.state.*
import viper.silicon.state.chunks.*
import viper.silicon.state.terms.IntLiteral
import viper.silicon.state.terms.Term
import viper.silicon.state.terms.Var
import viper.silver.ast.*
import viper.silver.verifier.Model
import viper.silver.verifier.errors
import viper.silver.verifier.reasons
import kotlin.test.*

class CounterexampleReportingTest {
    companion object {
        init {
            // Silicon terms read the JVM-global verifier configuration when hashed. Silicon assigns it only when a
            // backend is constructed, and the unit tier constructs none.
            val verifier = viper.silicon.verifier.`Verifier$`.`MODULE$`
            if (verifier.config() == null) verifier.`config_$eq`(viper.silicon.Config(emptySeq()).apply { verify() })
        }
    }

    private val pos = `NoPosition$`.`MODULE$`
    private val info = `NoInfo$`.`MODULE$`
    private val trafos = `NoTrafos$`.`MODULE$`
    private val int = `Int$`.`MODULE$`
    private val ref = `Ref$`.`MODULE$`
    private val parameterSource = diagnosticSource(10)
    private val localSource = diagnosticSource(20)

    private fun declaration(name: String, type: Type, origin: ModelOrigin) = LocalVarDecl(name, type, pos, metadata(origin), trafos)
    private fun metadata(origin: ModelOrigin) = with(SimpleNameResolver()) { Info.Wrapped(origin).toSilver() }
    private fun heapOf(vararg chunks: Chunk): Heap = ListBackedHeap(seqOf(*chunks).toVector())

    /** A failed assertion whose model maps each of [parameters] and [locals] to its [value]. */
    private fun modelError(
        parameters: List<LocalVarDecl> = emptyList(), locals: List<LocalVarDecl> = emptyList(),
        fields: List<Field> = emptyList(), otherMethods: List<Method> = emptyList(),
        current: Heap = heapOf(), old: Heap = current, native: String = "", value: (LocalVarDecl) -> Term,
    ): VerificationError {
        val condition = FalseLit(pos, info, trafos)
        val assertion = Assert(condition, pos, info, trafos)
        val body = Seqn(seqOf<Stmt>(assertion), locals.toScalaSeq(), pos, info, trafos)
        val method = Method("m", parameters.toScalaSeq(), emptySeq(), emptySeq(), emptySeq(), body.toScalaOption(), pos, info, trafos)
        val program = Program(emptySeq(), fields.toScalaSeq(), emptySeq(), emptySeq(), (listOf(method) + otherMethods).toScalaSeq(),
            emptySeq(), pos, info, trafos)
        var values = scala.collection.immutable.`TreeSeqMap$`.`MODULE$`.empty<AbstractLocalVar, Tuple2<Term, Option<Exp>>>()
        (parameters + locals).forEach { decl ->
            values = values.updated(LocalVar(decl.name(), decl.typ(), pos, decl.info(), trafos),
                Tuple2<Term, Option<Exp>>(value(decl), Option.empty()))
        }
        val oldHeaps = scala.collection.immutable.`TreeSeqMap$`.`MODULE$`.empty<String, Heap>().updated<Heap>("old", old)
        val model = SiliconMappedCounterexample(MapBackedStore(values), current.values(), oldHeaps, Model.apply(native), program)
        val result = errors.AssertFailed(assertion, reasons.AssertionFalse(condition), false)
        result.`failureContexts_$eq`(seqOf(SiliconFailureContext(emptySeq(), model.toScalaOption(), Option.empty())))
        return VerificationError(result)
    }

    private fun backend(ambiguous: Boolean = false, unsupported: Boolean = false): VerificationError {
        val supported = listOf(
            declaration("x", int, ModelOrigin("argument", parameterSource, ModelOrigin.Kind.INT, parameter = true)),
            declaration("local", int, ModelOrigin("local", localSource, ModelOrigin.Kind.INT)),
        )
        val unsupportedLocals = listOf(
            declaration("invalidChar", int, ModelOrigin("invalidChar", null, ModelOrigin.Kind.CHAR)),
            declaration("wrappedChar", int, ModelOrigin("wrappedChar", null, ModelOrigin.Kind.CHAR)),
            declaration("unknown", int, ModelOrigin("unknown", null, ModelOrigin.Kind.REFERENCE)),
            LocalVarDecl("temporary", int, pos, info, trafos),
        )
        val other = declaration("x", int, ModelOrigin("other", diagnosticSource(30), ModelOrigin.Kind.INT, parameter = true))
        val otherMethod = Method("other", seqOf(other), emptySeq(), emptySeq(), emptySeq(), Option.empty(), pos, info, trafos)
        return modelError(
            locals = if (unsupported) unsupportedLocals else supported + unsupportedLocals,
            otherMethods = listOfNotNull(otherMethod.takeIf { ambiguous }),
        ) { decl ->
            val value = when (decl.name()) {
                "x" -> 7L
                "local" -> 8L
                "invalidChar" -> 70000L
                "wrappedChar" -> (1L shl Int.SIZE_BITS) + 'A'.code
                else -> 0L
            }
            IntLiteral(value.toScalaBigInt())
        }
    }

    @Test
    fun `mapped values retain Kotlin bindings and related declarations without old parameter values`() {
        val failure = backend().toFailure(diagnosticSource(40))
        val bindings = assertNotNull(failure.counterexample).bindings
        assertEquals(listOf("argument", "local"), bindings.map { it.path })
        assertEquals(listOf(null, null), bindings.map { it.oldState })
        assertEquals(listOf(7, 8).map { CounterexampleValue.Integer(it.toBigInteger()) }, bindings.map { it.value })
        assertEquals(listOf(parameterSource, localSource), bindings.map { it.source })
        assertEquals(listOf(parameterSource, localSource), failure.related.map { it.source })
        assertEquals(FailureKind.VIPER_VERIFICATION_ERROR, failure.kind)
        assertNotNull(failure.backend)
    }

    @Test
    fun `variables in another member do not replace the failing scopes provenance`() {
        val failure = backend(ambiguous = true).toFailure(null)
        assertEquals(backend().toFailure(null).counterexample, failure.counterexample)
        assertEquals(listOf(parameterSource, localSource), failure.related.map { it.source })
    }

    private fun reference(name: String) = Var(SimpleIdentifier(name), viper.silicon.state.terms.sorts.`Ref$`.`MODULE$`, false)

    private fun fieldBackend(unique: Boolean): VerificationError {
        val origin = ModelOrigin("box", parameterSource, ModelOrigin.Kind.REFERENCE, unique = unique, parameter = true)
        val field = Field("field", int, pos, metadata(ModelOrigin("value", localSource, ModelOrigin.Kind.INT)), trafos)
        val root = reference("root")
        fun heap(value: Int): Heap = heapOf(
            BasicChunk(viper.silicon.resources.`FieldID$`.`MODULE$`, BasicChunkIdentifier("field"), seqOf<Term>(root),
                Option.empty(), IntLiteral(value.toScalaBigInt()), Option.empty(),
                viper.silicon.state.terms.`FullPerm$`.`MODULE$`, Option.empty()),
        )
        return modelError(
            parameters = listOf(declaration("box", ref, origin)), fields = listOf(field), current = heap(4), old = heap(3),
            native = "root -> Ref!val!1\n\$Ref.null -> Ref!val!0",
        ) { root }
    }

    @Test
    fun `unique receiver fields retain current and entry values with field provenance`() {
        val failure = fieldBackend(unique = true).toFailure(diagnosticSource(40))
        val bindings = assertNotNull(failure.counterexample).bindings
        assertEquals(listOf("box.value", "box.value"), bindings.map { it.path })
        assertEquals(listOf(null, "old"), bindings.map { it.oldState })
        assertEquals(listOf(4, 3).map { CounterexampleValue.Integer(it.toBigInteger()) }, bindings.map { it.value })
        assertEquals(listOf(localSource, localSource), bindings.map { it.source })
        assertEquals(listOf(localSource), failure.related.map { it.source })
    }

    @Test
    fun `shared receiver fields are omitted even when Silicon supplies heap values`() {
        assertNull(fieldBackend(unique = false).toFailure(null).counterexample)
    }

    @Test
    fun `references without model values are not reported as null`() {
        val origin = ModelOrigin("reference", parameterSource, ModelOrigin.Kind.REFERENCE, parameter = true, resolvedNull = "missingNull")
        val error = modelError(parameters = listOf(declaration("reference", ref, origin))) { reference("unknown") }
        assertNull(error.toFailure(null).counterexample)
    }

    @Test
    fun `unsupported models preserve the proof failure without a counterexample`() {
        val failure = backend(unsupported = true).toFailure(null)
        assertNull(failure.counterexample)
        assertTrue(failure.related.isEmpty())
        assertNotNull(failure.backend)
        assertEquals(FailureKind.VIPER_VERIFICATION_ERROR, failure.kind)
    }
}
