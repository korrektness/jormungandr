@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package org.jetbrains.kotlin.formver.plugin.compiler

import com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.cli.common.messages.GroupingMessageCollector
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.kotlin.cli.pipeline.ArgumentsPipelineArtifact
import org.jetbrains.kotlin.cli.pipeline.jvm.JvmConfigurationPipelinePhase
import org.jetbrains.kotlin.cli.pipeline.jvm.JvmFrontendPipelinePhase
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.Services
import org.jetbrains.kotlin.diagnostics.DiagnosticContext
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.diagnostics.KtDiagnostic
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.DeclarationCheckers
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirFileChecker
import org.jetbrains.kotlin.fir.analysis.extensions.FirAdditionalCheckersExtension
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.builder.buildPropertyAccessorCopy
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrarAdapter
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.formver.common.source.ProofSourceIndex
import org.jetbrains.kotlin.formver.core.conversion.ConstantArrays
import org.jetbrains.kotlin.formver.core.conversion.ConstructionVerdicts
import org.jetbrains.kotlin.formver.core.conversion.UncheckedInitializers
import org.jetbrains.kotlin.formver.core.verificationSkipped
import org.jetbrains.kotlin.formver.locality.plugin.LocalityExtensionRegistrar
import org.jetbrains.kotlin.formver.plugin.compiler.reporting.ReportedVerifierErrors
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessExtensionRegistrar
import org.jetbrains.kotlin.formver.viper.InvalidViperProgramException
import org.jetbrains.kotlin.formver.viper.errors.VerifierError
import org.jetbrains.kotlin.formver.viper.Verdict
import org.jetbrains.kotlin.formver.viper.errors.VerificationError
import org.junit.jupiter.api.io.TempDir
import java.security.MessageDigest
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.test.*
import viper.silver.ast.Assert
import viper.silver.ast.FalseLit
import viper.silver.verifier.errors.AssertFailed
import viper.silver.verifier.reasons.AssertionFalse

class ClassProgramReportTest {
    @TempDir
    lateinit var temp: File

    private data class Outcome(val conversion: String, val kind: String, val reason: String, val verification: String)
    private data class Result(
        val rows: Map<String, Outcome>,
        val ids: Map<String, List<String>>,
        val diagnostics: List<String>,
        val skipped: Map<String, Boolean>,
        val failure: Throwable?,
        val seconds: Map<String, String>,
    )

    private fun compile(
        source: String,
        sink: VerificationSink,
        flush: () -> Unit = {},
        conversionFailure: (() -> Throwable)? = null,
        locateSolver: () -> String = { "unused-z3" },
        verificationCacheDirectory: String? = null,
        useLightTree: Boolean = false,
        checkFunctions: Boolean = false,
        nanoTime: () -> Long = { 0L },
    ): Result {
        val file = temp.resolve("Classes.kt").apply { writeText(source.trimIndent()) }
        val report = temp.resolve("classes.tsv")
        val config = PluginConfiguration(
            LogLevel.ONLY_WARNINGS, ErrorStyle.USER_FRIENDLY, TargetsSelection.ALL_TARGETS, TargetsSelection.ALL_TARGETS,
            false, MessageCollector.NONE,
            declarationReport = DeclarationReport(report, ProofSourceIndex(":test:compileKotlin", temp.toPath())),
            verificationCacheDirectory = verificationCacheDirectory,
        )
        val diagnostics = mutableListOf<String>()
        val skipped = mutableMapOf<String, Boolean>()
        var failure: Throwable? = null
        val registrar = object : FirExtensionRegistrar() {
            override fun ExtensionRegistrarContext.configurePlugin() {
                +{ session: FirSession ->
                    val programs = ClassPrograms(session, config)
                    ConstructionVerdicts(session, programs::constructionVerified)
                }
                +{ session: FirSession -> ConstantArrays(session) }
                +{ session: FirSession -> UncheckedInitializers(session) }
                +FirAdditionalCheckersExtension.Factory { session ->
                    object : FirAdditionalCheckersExtension(session) {
                        override val declarationCheckers = object : DeclarationCheckers() {
                            override val fileCheckers = setOf(object : FirFileChecker(MppCheckerKind.Common) {
                                context(context: CheckerContext, reporter: DiagnosticReporter)
                                @OptIn(DirectDeclarationsAccess::class)
                                override fun check(declaration: FirFile) {
                                    val checkReporter = object : DiagnosticReporter() {
                                        override val hasErrors: Boolean get() = false
                                        override val hasWarningsForWError: Boolean get() = false

                                        override fun report(diagnostic: KtDiagnostic?, context: DiagnosticContext) {
                                            val kind = diagnostic?.factoryName ?: return
                                            diagnostics += kind
                                            if (kind == FailureKind.UNSUPPORTED_FEATURE.name && conversionFailure != null) {
                                                throw conversionFailure()
                                            }
                                        }
                                    }
                                    val checker = ViperPoweredClassChecker(session, config, VerifierLocator(locateSolver),
                                        ReportedVerifierErrors(), sink, useVerificationFacade = false, nanoTime = nanoTime)
                                    val classes = declaration.declarations.filterIsInstance<FirRegularClass>()
                                    failure = runCatching {
                                        with(checkReporter) {
                                            classes.forEach { checker.check(it) }
                                            if (checkFunctions) {
                                                val functions = ViperPoweredDeclarationChecker(session, config,
                                                    VerifierLocator(locateSolver), ReportedVerifierErrors(), sink, useVerificationFacade = false)
                                                declaration.declarations.filterIsInstance<FirNamedFunction>().forEach { functions.check(it) }
                                            }
                                        }
                                        flush()
                                    }.exceptionOrNull()
                                    for (owner in classes) skipped[owner.name.asString()] = owner.verificationSkipped == true
                                }
                            })
                        }
                    }
                }
            }
        }
        runFrontend(file, registrar, useLightTree)
        val rows = if (report.isDirectory) emptyList() else report.readLines().drop(1).map { it.split('\t') }
        val mapped = rows.associate { "${it[2]}.${it[3]}" to Outcome(it[4], it[5], it[6], it[8]) }
        assertEquals(rows.size, mapped.size)
        val ids = rows.associate { "${it[2]}.${it[3]}" to it.drop(12) }
        val seconds = rows.associate { "${it[2]}.${it[3]}" to it[10] }
        return Result(mapped, ids, diagnostics, skipped, failure, seconds)
    }

    @Test
    fun `immediate backend errors retain class diagnostics and overflow propagates with one row`() {
        val overflow = StackOverflowError()
        val errors = listOf(
            InvalidViperProgramException(listOf("invalid")), UnsupportedFeatureException(null, "unsupported"), overflow,
        ).iterator()
        val ticks = listOf(
            Long.MAX_VALUE - 499_999_999L, Long.MIN_VALUE + 1_000_000_000L,
            -500_000_000L, -250_000_000L,
            Long.MAX_VALUE, Long.MIN_VALUE + 749_999_999L,
        ).iterator()
        val result = compile(
            "class Invalid(val n: Int)\nclass Unsupported(val n: Int)\nclass Overflow(val n: Int)",
            VerificationSink { _, replay ->
                val error = errors.next()
                replay { throw error }
            },
            nanoTime = { ticks.next() },
        )
        assertSame(overflow, result.failure)
        assertEquals(listOf(FailureKind.INTERNAL_ERROR.name, FailureKind.UNSUPPORTED_FEATURE.name), result.diagnostics)
        assertEquals(mapOf("Invalid" to false, "Unsupported" to false, "Overflow" to false), result.skipped)
        assertEquals(mapOf("Invalid.class" to backendError, "Unsupported.class" to backendError, "Overflow.class" to backendError), result.rows)
        assertEquals(mapOf("Invalid.class" to "%.3f".format(1.5), "Unsupported.class" to "%.3f".format(0.25),
            "Overflow.class" to "%.3f".format(0.75)), result.seconds)
    }

    @Test
    fun `a report append failure does not replace the backend diagnostic`() {
        val result = compileWithBrokenReport(InvalidViperProgramException(listOf("invalid")))
        assertIs<IOException>(result.failure)
        assertEquals(listOf(FailureKind.INTERNAL_ERROR.name), result.diagnostics)
    }

    @Test
    fun `a report append failure after verification is not diagnosed as a backend failure`() {
        val result = compileWithBrokenReport(null)
        assertIs<IOException>(result.failure)
        assertEquals(emptyList(), result.diagnostics)
    }

    private fun compileWithBrokenReport(backendFailure: Throwable?) = compile(
        "class Checked(val n: Int)",
        VerificationSink { _, replay ->
            breakReport()
            replay { VerificationResult(Verdict.Verified.takeIf { backendFailure == null }, backendFailure) }
        },
    )

    private fun breakReport() {
        val report = temp.resolve("classes.tsv")
        check(report.delete() && report.mkdir())
    }

    @Test
    fun `a report append failure does not replace the class conversion diagnostic`() {
        val result = compile(
            "class Stops { init { org.jetbrains.kotlin.formver.plugin.loopInvariants {} } }",
            VerificationSink { _, _ -> error("Stopped conversion submitted verification") },
            conversionFailure = {
                breakReport()
                IllegalStateException()
            },
        )
        assertIs<IOException>(result.failure)
        assertEquals(listOf(FailureKind.UNSUPPORTED_FEATURE.name, FailureKind.INTERNAL_ERROR.name), result.diagnostics)
    }

    @Test
    fun `verification overflow remains primary if its report append fails`() {
        val overflow = StackOverflowError()
        val result = compileWithBrokenReport(overflow)
        assertSame(overflow, result.failure)
        assertIs<IOException>(overflow.suppressed.single())
    }

    @Test
    fun `solver lookup exceptions produce a verification error without conversion skip`() {
        val result = compile(
            "class BadLookup(val n: Int)",
            VerificationSink { _, _ -> throw AssertionError("Verification submitted without a solver") },
            locateSolver = { throw IllegalStateException() },
        )
        assertNull(result.failure)
        assertEquals(listOf(FailureKind.INTERNAL_ERROR.name), result.diagnostics)
        assertEquals(false, result.skipped["BadLookup"])
        assertEquals(mapOf("BadLookup.class" to backendError), result.rows)
    }

    @Test
    fun `an invalid cache path records a request construction failure without conversion skip`() {
        val result = compile(
            "class BadRequest(val n: Int)",
            VerificationSink { _, _ -> throw AssertionError("Verification submitted with an invalid cache path") },
            verificationCacheDirectory = "cache\u0000directory",
        )
        assertNull(result.failure)
        assertEquals(listOf(FailureKind.INTERNAL_ERROR.name), result.diagnostics)
        assertEquals(false, result.skipped["BadRequest"])
        assertEquals(mapOf("BadRequest.class" to backendError), result.rows)
    }

    @Test
    fun `worker cancellation leaves its row alongside successful and invalid siblings`() =
        assertBatchRows(InterruptedException(), internalErrors = 2)

    @Test
    fun `worker assertion failure leaves its row and propagates unchanged`() =
        assertBatchRows(AssertionError(), internalErrors = 1)

    private fun assertBatchRows(terminal: Throwable, internalErrors: Int) {
        val failures = listOf(null, InvalidViperProgramException(listOf("invalid")), terminal).iterator()
        val ticks = listOf(Long.MAX_VALUE - 499_999_999L, Long.MIN_VALUE + 1_000_000_000L,
            -500_000_000L, -250_000_000L, Long.MAX_VALUE, Long.MIN_VALUE + 749_999_999L).iterator()
        val sink = FileVerificationSink(1, nanoTime = { ticks.next() }) {
            object : FileVerificationBackend {
                override fun verify(program: viper.silver.ast.Program): Verdict {
                    failures.next()?.let { throw it }
                    return Verdict.Verified
                }
                override fun close() = Unit
            }
        }
        val result = compile("class Good(val n: Int)\nclass Invalid(val n: Int)\nclass Terminal(val n: Int)", sink, { sink.flush() })
        assertSame(terminal, result.failure)
        assertEquals(List(internalErrors) { FailureKind.INTERNAL_ERROR.name }, result.diagnostics)
        assertEquals(mapOf("Good.class" to Outcome("converted", "", "", "verified"),
            "Invalid.class" to backendError, "Terminal.class" to backendError), result.rows)
        assertEquals(mapOf("Good.class" to "%.3f".format(1.5), "Invalid.class" to "%.3f".format(0.25),
            "Terminal.class" to "%.3f".format(0.75)), result.seconds)
    }

    @Test
    fun `an overflow during class conversion records a stopped row before escaping`() {
        val overflow = StackOverflowError()
        val result = compile("class Stops { init { org.jetbrains.kotlin.formver.plugin.loopInvariants {} } }", VerificationSink { _, _ ->
            error("Stopped conversion submitted verification")
        }, conversionFailure = { overflow })
        assertSame(overflow, result.failure)
        assertEquals(mapOf("Stops.class" to Outcome("stopped", FailureKind.INTERNAL_ERROR.name,
            InternalReason.UNEXPECTED_EXCEPTION.name, "")), result.rows)
        val ids = result.ids.getValue("Stops.class")
        val candidate = "${regionId("INIT_BLOCK", "{ org.jetbrains.kotlin.formver.plugin.loopInvariants {} }")}:${constructorId(ids[0], "primary")}"
        assertEquals(listOf(candidate, ""), ids.subList(7, 9))
        val primary = "${regionId("PRIMARY_CONSTRUCTOR", "Stops")}:${constructorId(ids[0], "primary")}"
        assertEquals(listOf(primary, ""), ids.subList(9, 11))
    }

    @Test
    fun `class outcomes retain distinct program IDs when workers complete out of order`() {
        val source = "class Good(val n: Int); class Bad(val n: Int)"
        val invalidProgram = InvalidViperProgramException(listOf("invalid"))
        var first = true
        val immediate = compile(source, VerificationSink { _, replay ->
            val failure = if (first) null else invalidProgram
            first = false
            replay { VerificationResult(Verdict.Verified.takeIf { failure == null }, failure) }
        })

        val submitted = mutableListOf<viper.silver.ast.Program>()
        val secondStored = CountDownLatch(1)
        val workers = FileVerificationSink(2) { request ->
            val isFirst = request.program === submitted.first()
            object : FileVerificationBackend {
                override fun verify(program: viper.silver.ast.Program): Verdict {
                    if (!isFirst) throw invalidProgram
                    secondStored.await()
                    return Verdict.Verified
                }

                override fun close() {
                    if (!isFirst) secondStored.countDown()
                }
            }
        }
        val batched = compile(source, VerificationSink { request, replay ->
            submitted += request.program
            workers.submit(request, replay)
        }, flush = {
            assertEquals(2, submitted.size)
            assertNotSame(submitted[0], submitted[1])
            workers.flush()
        })
        assertNull(batched.failure)
        assertEquals(listOf("Good.class", "Bad.class"), batched.rows.keys.toList())
        assertEquals(mapOf("Good.class" to Outcome("converted", "", "", "verified"), "Bad.class" to backendError), batched.rows)
        assertEquals(immediate.ids, batched.ids)
        val ids = batched.ids.values.map { it.first() }
        assertEquals(2, ids.toSet().size)
        ids.forEach { assertEquals(64, it.length) }
    }

    @Test
    fun `class-owned lambda overflow gets the lambda skip diagnostic and does not escape`() {
        val source = """
            import org.jetbrains.kotlin.formver.plugin.*
            fun interface Spec {
                @Unique @Borrowed fun invoke(x: Int): Int
                @GhostObserver @Pure fun state(): Int = ghostObserver()
            }
            interface Owner {
                val action: Spec get() = Spec { x ->
                    exposes(Spec::class) { state() == 0 }
                    preconditions { x >= 0 }
                    postconditions<Int> { it == x }
                    x
                }
            }
            """.trimIndent()
        val sink = VerificationSink { _, replay -> replay { throw StackOverflowError() } }
        val result = compile(source, sink)
        assertNull(result.failure)
        assertEquals(listOf(FailureKind.INTERNAL_ERROR.name, FailureKind.VERIFICATION_SKIPPED.name), result.diagnostics)
        assertEquals(true, result.skipped["Owner"])
        assertEquals(mapOf("Owner.lambda0" to backendError), result.rows)
        val ids = result.ids.getValue("Owner.lambda0")
        assertEquals(64, ids[0].length)
        val lambda = source.substring(source.indexOf("{ x ->"), source.lastIndexOf("    }") + "    }".length)
        val region = regionId("LAMBDA", lambda)
        assertEquals(region, ids[1])
        assertEquals(region, ids[3])
        val contracts = listOf(regionId("LAMBDA", "{ x >= 0 }") + ":PRECONDITION",
            regionId("LAMBDA", "{ it == x }") + ":POSTCONDITION").sorted().joinToString(",")
        assertEquals(listOf("", contracts, contracts), ids.subList(4, 7))

        val success = compile(source, literalAssertionSink)
        assertEquals("verified", success.rows.getValue("Owner.lambda0").verification)
        assertEquals(ids, success.ids.getValue("Owner.lambda0"))

        val missingPsi = compile(source, sink, useLightTree = true)
        val failure = assertIs<IllegalStateException>(missingPsi.failure)
        val message = assertNotNull(failure.message)
        assertTrue("Owner" in message)
        assertTrue("lambda0" in message)
        assertTrue(temp.resolve("Classes.kt").path in message)
        val reportedOffset = message.substringAfterLast(' ').removeSuffix(")").toIntOrNull()
        assertEquals(source.indexOf("{ x ->"), reportedOffset)
    }

    @Test
    fun `a failed nested body has its own emitted link and a green caller cannot fill a missing body`() {
        val specified = "{ x -> exposes(Spec::class) { state() == 0 }; x }"
        val inner = "{ verify(false); 1 }"
        val outer = "{ $inner }"
        val body = "{ val spec: @Unique Spec = Spec $specified; return $outer }"
        val result = compile(
            """
            import org.jetbrains.kotlin.formver.plugin.*

            fun interface Spec {
                @Unique @Borrowed fun invoke(x: Int): Int
                @GhostObserver @Pure fun state(): Int = ghostObserver()
            }
            fun supplier(): () -> () -> Int $body
            @NeverVerify fun opaque(): Int = 2
            fun caller(): Int { return opaque() }
            """,
            literalAssertionSink,
            checkFunctions = true,
        )
        assertNull(result.failure)
        assertEquals(listOf("supplier.body", "supplier.lambda0", "supplier.lambda1", "supplier.lambda2", "opaque.body", "caller.body"),
            result.rows.keys.toList())
        assertEquals(listOf("verified", "verified", "verified", "failed", "not_selected", "verified"),
            result.rows.values.map { it.verification })
        val expected = mapOf(
            "supplier.body" to regionId("FUNCTION", body),
            "supplier.lambda0" to regionId("LAMBDA", specified),
            "supplier.lambda1" to regionId("LAMBDA", outer),
            "supplier.lambda2" to regionId("LAMBDA", inner),
            "caller.body" to regionId("FUNCTION", "{ return opaque() }"),
        ).mapKeys { (label, region) ->
            val ids = result.ids.getValue(label)
            assertEquals(region, ids[1])
            ids[0]
        }
        val emitted = result.ids.values.filter { it[3].isNotEmpty() }.associate { it[0] to it[3] }
        assertEquals(expected, emitted)
        assertEquals(regionId("FUNCTION", "2"), result.ids.getValue("opaque.body")[1])
    }

    @Test
    fun `each class-hosted copy links the body of the source implementation`() {
        val result = compile(
            """
            import org.jetbrains.kotlin.formver.plugin.*
            open class Base {
                @Unique @Borrowed fun inc(x: Int): Int { preconditions { x >= 0 }; return x }
            }
            class First : Base()
            class Second : Base()
            """,
            VerificationSink { _, replay -> replay { VerificationResult(Verdict.Verified) } },
        )
        assertNull(result.failure)
        val first = result.ids.getValue("First.class")
        val second = result.ids.getValue("Second.class")
        assertNotEquals(first[0], second[0])
        val candidate = regionId("FUNCTION", "{ preconditions { x >= 0 }; return x }")
        val spec = regionId("LAMBDA", "{ x >= 0 }") + ":PRECONDITION"
        val bundle = DeclarationReport.SyntheticProgramReason.CLASS_OBLIGATION_BUNDLE.name
        val callableEvidence = listOf("", candidate, candidate, bundle, spec, spec)
        assertEquals(callableEvidence, first.subList(1, 7))
        assertEquals(callableEvidence, second.subList(1, 7))
        assertEquals("", result.ids.getValue("Base.class")[3])
    }

    @Test
    fun `contract lambda evidence preserves missing and failed obligations beside a verified program`() {
        val result = compile(
            """
            import org.jetbrains.kotlin.formver.plugin.*
            fun good(): Int { postconditions<Int> { it == 1 }; return 1 }
            @NeverVerify fun unchecked(): Int { postconditions<Int> { it == 2 }; return 2 }
            fun bad(): Int { postconditions<Int> { it == 3 }; verify(false); return 3 }
            """,
            literalAssertionSink,
            checkFunctions = true,
        )
        assertNull(result.failure)
        assertEquals(mapOf("good.body" to "verified", "unchecked.body" to "not_selected", "bad.body" to "failed"),
            result.rows.mapValues { it.value.verification })
        for ((owner, anchor) in mapOf("good" to "{ it == 1 }", "unchecked" to "{ it == 2 }", "bad" to "{ it == 3 }")) {
            val ids = result.ids.getValue("$owner.body")
            val spec = regionId("LAMBDA", anchor) + ":POSTCONDITION"
            assertEquals(listOf("", spec, if (owner == "unchecked") "" else spec), ids.subList(4, 7))
        }
    }

    @Test
    fun `each constructor must emit its construction links even when the class row is green`() {
        fun checkConstructors(optOut: Boolean) {
            val secondary = "${if (optOut) "@NeverVerify " else ""}constructor() : this(0)"
            val result = compile(
                """
                import org.jetbrains.kotlin.formver.plugin.*
                open class Base(val seed: Int) {
                    val count = 123
                    init { verify(true) }
                    $secondary
                }
                class Derived : Base()
                """,
                literalAssertionSink,
            )
            assertNull(result.failure)
            assertEquals(mapOf("Base.class" to "verified", "Derived.class" to "verified"),
                result.rows.mapValues { it.value.verification })
            val base = result.ids.getValue("Base.class")
            val derived = result.ids.getValue("Derived.class")
            val regions = listOf(regionId("INIT_BLOCK", "{ verify(true) }"), regionId("PROPERTY_INITIALIZER", "123"))
            val start = temp.resolve("Classes.kt").readText().indexOf(secondary)
            assertTrue(start >= 0)
            val primary = constructorId(base[0], "primary")
            val second = constructorId(base[0], "secondary:$start:${start + secondary.length}")
            fun pairs(vararg obligations: String) = regions.flatMap { id -> obligations.map { "$id:$it" } }.sorted().joinToString(",")
            assertEquals(pairs(primary, second), base[7])
            assertEquals(if (optOut) pairs(primary) else pairs(primary, second), base[8])
            val derivedObligation = constructorId(derived[0], "primary")
            val derivedPairs = pairs(derivedObligation)
            assertEquals(listOf(derivedPairs, derivedPairs), derived.subList(7, 9))

            val baseRegion = regionId("PRIMARY_CONSTRUCTOR", "(val seed: Int)")
            val basePrimary = "$baseRegion:$primary"
            val baseBoth = listOf(basePrimary, "$baseRegion:$second").sorted().joinToString(",")
            assertEquals(listOf(baseBoth, if (optOut) basePrimary else baseBoth), base.subList(9, 11))
            val derivedRegion = regionId("PRIMARY_CONSTRUCTOR", "Derived")
            val derivedPrimary = listOf("$baseRegion:$derivedObligation", "$derivedRegion:$derivedObligation").sorted().joinToString(",")
            assertEquals(listOf(derivedPrimary, derivedPrimary), derived.subList(9, 11))
        }
        checkConstructors(optOut = false)
        checkConstructors(optOut = true)
    }

    @Test
    fun `constructor coverage of lambda creation does not cover its separately emitted body`() {
        val lambda = "{ exposes(Spec::class) { state() == 0 }; verify(false); 1 }"
        val initializer = "Spec $lambda"
        val result = compile(
            """
            import org.jetbrains.kotlin.formver.plugin.*
            fun interface Spec {
                @Unique @Borrowed fun invoke(): Int
                @GhostObserver @Pure fun state(): Int = ghostObserver()
            }
            class Owner { val action = $initializer }
            """,
            literalAssertionSink,
        )
        assertNull(result.failure)
        assertEquals(mapOf("Owner.class" to "verified", "Owner.lambda0" to "failed"), result.rows.mapValues { it.value.verification })
        val owner = result.ids.getValue("Owner.class")
        val nested = result.ids.getValue("Owner.lambda0")
        val pair = "${regionId("PROPERTY_INITIALIZER", initializer)}:${constructorId(owner[0], "primary")}"
        assertEquals(listOf(pair, pair), owner.subList(7, 9))
        assertEquals(regionId("LAMBDA", lambda), nested[3])
    }

    @Test
    fun `delegated getter reporting requires a census anchor for its property`() {
        val file = temp.resolve("Classes.kt").apply {
            writeText("val delegated by lazy { 1 }\nval ordinary = 2\n")
        }
        val report = temp.resolve("getter.tsv")
        val config = PluginConfiguration(
            LogLevel.ONLY_WARNINGS, ErrorStyle.USER_FRIENDLY, TargetsSelection.ALL_TARGETS, TargetsSelection.ALL_TARGETS,
            false, MessageCollector.NONE,
            declarationReport = DeclarationReport(report, ProofSourceIndex(":test:compileKotlin", temp.toPath())),
        )
        val registrar = object : FirExtensionRegistrar() {
            override fun ExtensionRegistrarContext.configurePlugin() {
                +FirAdditionalCheckersExtension.Factory { session ->
                    object : FirAdditionalCheckersExtension(session) {
                        override val declarationCheckers = object : DeclarationCheckers() {
                            override val fileCheckers = setOf(object : FirFileChecker(MppCheckerKind.Common) {
                                context(context: CheckerContext, reporter: DiagnosticReporter)
                                @OptIn(DirectDeclarationsAccess::class)
                                override fun check(declaration: FirFile) {
                                    val (delegated, ordinary) = declaration.declarations.filterIsInstance<FirProperty>()
                                    val getter = checkNotNull(delegated.getter)
                                    checkNotNull(config.programReportSite(getter)).record { this }
                                    val missing = buildPropertyAccessorCopy(getter) {
                                        symbol = FirPropertyAccessorSymbol()
                                        propertySymbol = ordinary.symbol
                                    }
                                    assertFailsWith<IllegalStateException> {
                                        config.programReportSite(getter, target = missing)?.record { this }
                                    }
                                }
                            })
                        }
                    }
                }
            }
        }
        runFrontend(file, registrar, useLightTree = false)
        assertEquals("delegated.get", report.readLines().drop(1).single().split('\t')[2])
    }

    private fun constructorId(programId: String, spelling: String): String =
        stableId("constructor-obligation-v1", "$programId:$spelling")

    private fun regionId(kind: String, anchor: String): String {
        val start = temp.resolve("Classes.kt").readText().indexOf(anchor)
        assertTrue(start >= 0)
        return stableId("census-region-v1", "$kind:$start:${start + anchor.length}:0")
    }

    private fun stableId(domain: String, reference: String): String {
        fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).toHexString()
        val digest = digest(temp.resolve("Classes.kt").readText())
        return digest("$domain\t:test:compileKotlin\tcheckout\tClasses.kt\t$digest\t$reference")
    }

    private companion object {
        val backendError = Outcome("converted", "", "", "error")
        val literalAssertionSink = VerificationSink { request, replay ->
            val nodes = request.program.iterator()
            val errors = generateSequence { if (nodes.hasNext()) nodes.next() else null }
                .filterIsInstance<Assert>().filter { it.exp() is FalseLit }
                .map { VerificationError(AssertFailed(it, AssertionFalse(it.exp()), false)) }.toList()
            replay { VerificationResult(if (errors.isEmpty()) Verdict.Verified else Verdict.Failed(errors)) }
        }
    }
}

internal fun runFrontend(file: File, checkers: FirExtensionRegistrar, useLightTree: Boolean) {
    val compiler = K2JVMCompiler()
    val stdlib = File(KotlinVersion::class.java.protectionDomain.codeSource.location.toURI())
    val classpath = listOf(stdlib.path, System.getProperty("annotationsRuntime.classpath")).joinToString(File.pathSeparator)
    val args = compiler.createArguments()
    compiler.parseArguments(arrayOf("-no-stdlib", "-no-reflect", "-Xuse-fir-lt=$useLightTree", "-classpath", classpath, file.path), args)
    val root = Disposer.newDisposable()
    try {
        val messages = GroupingMessageCollector(MessageCollector.NONE, false, false)
        val artifact = checkNotNull(JvmConfigurationPipelinePhase.executePhase(
            ArgumentsPipelineArtifact(args, Services.EMPTY, root, messages, compiler.defaultPerformanceManager),
        ))
        artifact.configuration.add(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, object : CompilerPluginRegistrar() {
            override val supportsK2 = true
            override val pluginId = "formver.class-report-test"
            override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
                FirExtensionRegistrarAdapter.registerExtension(checkers)
                FirExtensionRegistrarAdapter.registerExtension(LocalityExtensionRegistrar())
                FirExtensionRegistrarAdapter.registerExtension(UniquenessExtensionRegistrar())
            }
        })
        assertNotNull(JvmFrontendPipelinePhase.executePhase(artifact))
    } finally {
        Disposer.dispose(root)
    }
}
