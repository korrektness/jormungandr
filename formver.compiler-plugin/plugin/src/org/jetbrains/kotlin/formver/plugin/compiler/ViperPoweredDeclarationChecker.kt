/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.formver.core.conversion.registerTopLevelInitializer
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.KtLightSourceElement
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.diagnostics.reportOn
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirFunctionChecker
import org.jetbrains.kotlin.formver.core.conversion.WrittenLambdaBodies
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.formver.core.conversion.writtenLambdas
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.core.conversion.registerLambdaValueBody
import org.jetbrains.kotlin.formver.core.conversion.registerDefaultValue
import org.jetbrains.kotlin.formver.core.conversion.entriesWithConstructor
import org.jetbrains.kotlin.formver.core.conversion.verifiedEnumConstructors
import org.jetbrains.kotlin.formver.core.conversion.parametersWithCheckedDefault
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.formver.core.conversion.SpecifiedLambda
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.DeclarationReport
import org.jetbrains.kotlin.formver.common.ErrorStyle
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.FailureToFirRenderer
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.FoldOwnershipCondition
import org.jetbrains.kotlin.formver.common.PurityCondition
import org.jetbrains.kotlin.formver.common.TerminationCondition
import org.jetbrains.kotlin.formver.plugin.compiler.reporting.toFailure
import org.jetbrains.kotlin.formver.viper.errors.VerificationError
import org.jetbrains.kotlin.formver.common.LogLevel
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.asInternalErrorAt
import org.jetbrains.kotlin.formver.common.TargetsSelection
import org.jetbrains.kotlin.formver.core.conversion.InitializerCallback
import org.jetbrains.kotlin.formver.core.conversion.InitializerCode
import org.jetbrains.kotlin.formver.core.conversion.ProgramConverter
import org.jetbrains.kotlin.formver.core.conversion.RecordedTrust
import org.jetbrains.kotlin.formver.core.conversion.VerificationSkipReporter
import org.jetbrains.kotlin.formver.core.conversion.record
import org.jetbrains.kotlin.formver.core.conversion.specOfId
import org.jetbrains.kotlin.formver.core.conversion.skipsVerification
import org.jetbrains.kotlin.formver.core.conversion.verificationSkipReason
import org.jetbrains.kotlin.formver.core.diagnostics.ConversionErrors
import org.jetbrains.kotlin.formver.common.reportTranslation
import org.jetbrains.kotlin.formver.common.reportTool
import org.jetbrains.kotlin.formver.common.reportInternalFailure
import org.jetbrains.kotlin.formver.common.reportFailure
import org.jetbrains.kotlin.formver.core.embeddings.expression.debug.print
import org.jetbrains.kotlin.formver.core.names.SimpleNameResolver
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.locality.plugin.neverConvert
import org.jetbrains.kotlin.formver.locality.plugin.neverVerify
import org.jetbrains.kotlin.formver.core.shouldVerify
import org.jetbrains.kotlin.formver.core.viperProgram
import org.jetbrains.kotlin.formver.core.lambdaPrograms
import org.jetbrains.kotlin.formver.core.trust
import org.jetbrains.kotlin.formver.core.LambdaVerificationProgram
import org.jetbrains.kotlin.formver.plugin.compiler.reporting.ReportedVerifierErrors
import org.jetbrains.kotlin.formver.plugin.compiler.reporting.reportingPosition
import org.jetbrains.kotlin.formver.viper.SiliconFrontend
import org.jetbrains.kotlin.formver.viper.Verdict
import org.jetbrains.kotlin.formver.viper.ast.Program
import org.jetbrains.kotlin.formver.viper.ast.registerAllNames
import org.jetbrains.kotlin.formver.viper.ast.unwrapOr
import org.jetbrains.kotlin.formver.viper.mangled
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

/** What replaying a verification result needs of the conversion, without keeping its converter or program alive. */
private data class ReplayedConversion(val skips: VerificationSkipReporter, val trust: RecordedTrust?)

/** Converts selected functions to Viper and submits their verification to [sink]. */
internal class ViperPoweredDeclarationChecker(
    private val session: FirSession,
    private val config: PluginConfiguration,
    private val verifierLocator: VerifierLocator,
    private val reportedErrors: ReportedVerifierErrors,
    private val sink: VerificationSink = ImmediateVerificationSink,
    private val processedLambdas: MutableSet<org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol> = mutableSetOf(),
    private val useVerificationFacade: Boolean = System.getProperty("formver.testRun").toBoolean(),
    private val nanoTime: () -> Long = System::nanoTime,
) : FirFunctionChecker(MppCheckerKind.Common) {
    private val progress = VerificationProgress(config.messageCollector)

    context(context: CheckerContext)
    private fun shouldSkip(): Boolean =
        session.externalSpecifications?.errors?.isNotEmpty() == true ||
            config.externalSpecs.isExternalSpec(context.containingFilePath) ||
            !config.selects(context.containingFilePath)

    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirFunction) {
        if (shouldSkip()) return
        when (declaration) {
            is FirNamedFunction -> {}
            is FirPropertyAccessor -> {
                val property = declaration.propertySymbol
                val isLocalVariable = property.isLocal && property.dispatchReceiverType == null
                if (declaration.body == null || isLocalVariable) return
            }
            else -> return
        }
        if (declaration.origin != FirDeclarationOrigin.Source ||
            declaration.source?.kind is KtFakeSourceElementKind.EnumGeneratedDeclaration
        ) return
        config.exclusion(declaration)?.let { reason ->
            config.programReportSite(declaration)?.record { copy(conversion = "excluded", conversionReason = reason) }
            return
        }
        declaration.lambdaPrograms = emptyList()
        val written = declaration.writtenLambdas()
        val root = functionProgram(written)
        val dumps = mutableListOf<String>()
        val rootSite = config.programReportSite(declaration)
        reportConversionErrors(declaration, root, rootSite, Unit) {
            val pureGetter = declaration is FirPropertyAccessor && declaration.isGetter && declaration.symbol.isPure(session)
            if (declaration is FirPropertyAccessor && !pureGetter) root.registerAccessor(declaration)
            else root.register(declaration)
            convert(declaration, root, null, dumps, rootSite)
        }
        val converters = mutableListOf(root)
        val specified = root.specifiedLambdas
        specified.forEachIndexed { index, lambda ->
            if (!processedLambdas.add(lambda.function.symbol)) return@forEachIndexed
            val converter = functionProgram(written)
            converters += converter
            convertSpecifiedLambda(declaration, converter, lambda, root.specifiedLambdas, index, dumps)
        }
        converters += convertDefaultValues(declaration, declaration, written, dumps)
        convertLambdaValues(declaration, { declaration.symbol.embedName(it) }, written, converters, specified.size, dumps)
        if (dumps.isNotEmpty()) {
            reporter.reportOn(declaration.source, PluginErrors.VIPER_TEXT, declaration.verificationName, dumps.joinToString("\n\n"))
        }
    }

    /**
     * Converts the body of each callback in [callbacks] and of each lambda in [written] that [converters] create as a
     * function value into a program of its own, with zero-based labels starting at [firstIndex]; the lambda values in
     * [written] that those programs create in turn follow. With [checksCreation], the creation of each callback is
     * checked first, as no checker covers it.
     */
    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun convertLambdaValues(
        declaration: FirDeclaration, ownerName: (ProgramConverter) -> ScopedName, written: WrittenLambdaBodies, converters: List<ProgramConverter>,
        firstIndex: Int, dumps: MutableList<String>, callbacks: List<InitializerCallback> = emptyList(), checksCreation: Boolean = false,
    ) {
        fun ProgramConverter.created() = lambdaValues.filter { it in written }.map { InitializerCallback(it) }
        val pending = ArrayDeque(callbacks + converters.flatMap { it.created() })
        var index = firstIndex
        while (pending.isNotEmpty()) {
            val callback = pending.removeFirst()
            if (callback.function?.let { processedLambdas.add(it.symbol) } == false) continue
            val current = index++
            val converter = functionProgram(written)
            val target = callback.function ?: declaration
            val site = config.programReportSite(declaration, ProgramPart.lambda(current), target)
            reportConversionErrors(target, converter, site, current) { index ->
                val function = if (checksCreation) context(converter) { callback.checkedFunction() } else checkNotNull(callback.function)
                converter.registerLambdaValueBody(function, ownerName(converter), index)
                convert(declaration, converter, ProgramPart.lambda(index), dumps, site)
            }
            pending += converter.created()
        }
    }

    /**
     * Converts each default value of [function] into a program of its own. [function] is [declaration], or the constructor with
     * index [constructorIndex] of the class [declaration].
     */
    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun convertDefaultValues(
        declaration: FirDeclaration, function: FirFunction, written: WrittenLambdaBodies, dumps: MutableList<String>,
        constructorIndex: Int? = null,
    ): List<ProgramConverter> {
        if (function.symbol.neverVerify(session)) return emptyList()
        return function.parametersWithCheckedDefault.map { parameter ->
            val converter = functionProgram(written)
            val part = ProgramPart.defaultOf(parameter, constructorIndex)
            val site = config.programReportSite(declaration, part, parameter)
            reportConversionErrors(function, converter, site, parameter) {
                converter.registerDefaultValue(it, function)
                convert(declaration, converter, part, dumps, site)
            }
            converter
        }
    }

    /**
     * Converts the initialization code of the top-level [declaration] that [code] lists as converted into a program of its
     * own. Returns `null` when there is none, or when the file or [declaration] is not selected or is opted out.
     */
    context(context: CheckerContext, reporter: DiagnosticReporter)
    fun convertTopLevelInitializer(
        declaration: FirProperty, scopeName: ScopedName, code: InitializerCode, dumps: MutableList<String>,
    ): ProgramConverter? {
        if (code.converted.isEmpty() || shouldSkip() || !config.schedulesInitializerCallbacks(declaration)) return null
        if (declaration.symbol.neverVerify(session)) return null
        val converter = functionProgram(code.writtenLambdas)
        val site = config.programReportSite(declaration, ProgramPart.initializer)
        reportConversionErrors(declaration, converter, site, Unit) {
            converter.registerTopLevelInitializer(declaration, scopeName)
            convert(declaration, converter, ProgramPart.initializer, dumps, site)
        }
        return converter
    }

    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun functionProgram(written: WrittenLambdaBodies): ProgramConverter =
        ProgramConverter(session, config, context, reporter).also { it.schedulableBodies = written }

    /**
     * Converts the specified lambdas of [declaration] that no function contains, and the callbacks that [code] creates.
     * [convertConstructors] gives the program that converted [InitializerCode.converted], if any; it always runs, after
     * the specified lambdas and before the callbacks.
     */
    @OptIn(DirectDeclarationsAccess::class)
    context(context: CheckerContext, reporter: DiagnosticReporter)
    fun convertInitializerLambdas(
        declaration: FirDeclaration, scopeName: ScopedName, code: InitializerCode, dumps: MutableList<String>,
        convertConstructors: () -> ProgramConverter? = { null },
    ) {
        if (shouldSkip() || !config.schedulesInitializerCallbacks(declaration)) {
            convertConstructors()
            return
        }
        declaration.lambdaPrograms = emptyList()
        val collector = ProgramConverter(session, config, context, reporter)
        val lambdas = with(collector) { SpecifiedLambda.collect(declaration, scopeName) }
        val written = code.writtenLambdas
        val converters = mutableListOf<ProgramConverter>()
        for (index in lambdas.indices) {
            val lambda = lambdas[index]
            if (!processedLambdas.add(lambda.function.symbol)) continue
            val converter = functionProgram(written)
            converters += converter
            convertSpecifiedLambda(declaration, converter, lambda, lambdas, index, dumps)
        }
        convertConstructors()?.let { converters += it }
        if (declaration.symbol.neverVerify(session)) return
        if (declaration is FirRegularClass && declaration.classKind != ClassKind.ANNOTATION_CLASS) {
            val runByEntries = declaration.symbol.entriesWithConstructor.flatMapTo(mutableSetOf()) { it.verifiedEnumConstructors(session) }
            declaration.declarations.filterIsInstance<FirConstructor>().forEachIndexed { index, constructor ->
                if (constructor.symbol in runByEntries) return@forEachIndexed
                converters += convertDefaultValues(declaration, constructor, written, dumps, index)
            }
        }
        val callbacks = context(collector) { code.unconvertedCallbacks() }
        convertLambdaValues(declaration, { scopeName }, written, converters, lambdas.size, dumps, callbacks, checksCreation = true)
    }

    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun convertSpecifiedLambda(
        declaration: FirDeclaration, converter: ProgramConverter, lambda: SpecifiedLambda, lambdas: List<SpecifiedLambda>,
        index: Int, dumps: MutableList<String>,
    ) {
        val site = config.programReportSite(declaration, ProgramPart.lambda(index), lambda.function)
        reportConversionErrors(declaration, converter, site, lambdas) { specified ->
            converter.registerLambda(lambda, specified)
            convert(declaration, converter, ProgramPart.lambda(index), dumps, site)
        }
    }

    /** Reports the Viper [dumps] of [declaration] as one diagnostic. */
    context(context: CheckerContext, reporter: DiagnosticReporter)
    fun reportViperText(declaration: FirDeclaration, dumps: List<String>) {
        if (dumps.isNotEmpty()) {
            reporter.reportOn(declaration.source, PluginErrors.VIPER_TEXT, declaration.verificationName, dumps.joinToString("\n\n"))
        }
    }

    private val FirDeclaration.verificationName: String
        get() = when (this) {
            is FirNamedFunction -> name.asString()
            is FirPropertyAccessor -> symbol.propertySymbol.name.asString()
            is FirRegularClass -> name.asString()
            is FirProperty -> name.asString()
            else -> error("Unexpected verification owner: ${this::class.simpleName}")
        }

    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun convert(
        declaration: FirDeclaration, programConversionContext: ProgramConverter, part: ProgramPart?, dumps: MutableList<String>,
        site: ProgramReportSite?,
    ) {
        programConversionContext.validateAll()
        if (shouldDumpExpEmbeddings(declaration)) {
            with(SimpleNameResolver()) {
                for ((name, embedding) in programConversionContext.debugExpEmbeddings) {
                    reporter.reportOn(declaration.source, PluginErrors.EXP_EMBEDDING, name.mangled, embedding.debugTreeView.print())
                }
            }
        }
        programConversionContext.firstConversionError?.let { failure ->
            recordConversionStop(site, failure)
            return
        }
        programConversionContext.linearizeAll()
        val program = programConversionContext.buildProgram()
        with(programConversionContext.nameResolver) { program.registerAllNames() }
        programConversionContext.nameResolver.resolve()
        getProgramForLogging(program)?.let {
            val heading = if (part == null) "" else "${declaration.verificationName}.${part.heading}:\n"
            dumps += heading + with(programConversionContext.nameResolver) { it.toDebugOutput() }
        }
        val viperProgram = with(programConversionContext.nameResolver) { program.toSilver() }
        SiliconFrontend.checkConsistency(viperProgram)
        val shouldVerify = config.shouldVerify(declaration) && !programConversionContext.skipsVerification
        if (!declaration.symbol.neverVerify(session) && !programConversionContext.skipsVerification) programConversionContext.executionAudit.check()
        val name = declaration.verificationLabel + if (part == null) "" else ".${part.label}"
        if (useVerificationFacade) {
            // The test facade verifies the program later.
            val trusted = programConversionContext.trust
            if (part == null) {
                declaration.viperProgram = viperProgram
                declaration.shouldVerify = shouldVerify
                declaration.trust = trusted
            } else {
                declaration.lambdaPrograms = declaration.lambdaPrograms.orEmpty() +
                    LambdaVerificationProgram(viperProgram, shouldVerify, trusted, name)
            }
        } else {
            val emittedSite = site?.takeIf { it.tracksBodies }
                ?.withEmittedEvidence(programConversionContext.emittedCallableEvidence(program)) ?: site
            if (shouldVerify) {
                verifyProgram(declaration, programConversionContext, isRoot = part == null, viperProgram, name, emittedSite)
            } else {
                val skip = programConversionContext.verificationSkipReason
                emittedSite?.record {
                    if (skip == null) copy(verification = "not_selected") else copy(verification = "skipped", verificationDetail = skip.name)
                }
            }
        }
    }

    /** Submits a program of [declaration]. Returns false when a class setup error prevents submission. */
    context(context: CheckerContext, reporter: DiagnosticReporter)
    fun verifyProgram(
        declaration: FirDeclaration,
        programConversionContext: ProgramConverter,
        isRoot: Boolean,
        viperProgram: viper.silver.ast.Program,
        name: String,
        site: ProgramReportSite?,
    ): Boolean {
        val classProgram = isRoot && declaration is FirRegularClass
        var unavailableReason: String? = null
        val request = try {
            val z3Exe = verifierLocator.z3Exe(recordUnavailable = { unavailableReason = it }) { reason ->
                reporter.reportTool(declaration.source, PluginErrors.VERIFIER_UNAVAILABLE, "SOLVER_UNAVAILABLE", reason)
            }
            z3Exe?.let { config.verificationRequest(viperProgram, it) }
        } catch (error: Throwable) {
            if (!classProgram) throw error
            fun recordError(detail: String) = site?.record {
                copy(verification = "error", verificationDetail = detail)
            }
            when (error) {
                is UnsupportedFeatureException -> {
                    reporter.reportTranslation(declaration.source, ConversionErrors.UNSUPPORTED_FEATURE, error.message, error.reason.name)
                    recordError("${error.reason.name}: ${error.message}")
                }
                is Exception, is NotImplementedError -> {
                    val internal = (error as? SnaktInternalException) ?: error.asInternalErrorAt(declaration.source)
                    reportClassInternalError(error, internal, declaration)
                    recordError("${internal.reason.name}: ${internal.message}")
                }
                else -> {
                    if (config.declarationReport == null) throw error
                    error.rethrowAfterRecording {
                        val internal = error.asInternalErrorAt(declaration.source)
                        recordError("${internal.reason.name}: ${internal.message}")
                    }
                }
            }
            return false
        }
        if (request == null) {
            val reason = checkNotNull(unavailableReason)
            site?.record { copy(verification = "error", verificationDetail = "SOLVER_UNAVAILABLE: $reason") }
        } else {
            val conversion = ReplayedConversion(
                programConversionContext.skips, config.trustLedger?.let { programConversionContext.trust.detach() },
            )
            sink.submit(request) { obtainResult ->
                replayVerification(declaration, conversion, isRoot, name, classProgram, site, obtainResult)
            }
        }
        return true
    }

    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun replayVerification(
        declaration: FirDeclaration,
        conversion: ReplayedConversion,
        isRoot: Boolean,
        name: String,
        classProgram: Boolean,
        site: ProgramReportSite?,
        obtainResult: () -> VerificationResult,
    ) {
        var elapsedNanos: Long? = null
        val start = nanoTime()
        val durationNanos = { elapsedNanos ?: elapsedNanoseconds(start, nanoTime()) }
        fun errorRow(detail: String): DeclarationReport.Row.() -> DeclarationReport.Row = {
            copy(verification = "error", verificationDetail = detail)
        }
        val outcome: DeclarationReport.Row.() -> DeclarationReport.Row = try {
            val failedKinds = mutableListOf<String>()
            val exceptionCallees = mutableListOf<String>()
            val verdict = progress.run(name, { elapsedNanos }) {
                val result = obtainResult()
                elapsedNanos = result.elapsedNanos
                result.errors.forEach { err ->
                    val error = when (err) { is VerificationError -> err }
                    val source = error.reportingPosition(declaration.source).unwrapOr { declaration.source }
                    val failure = error.toFailure(source)
                    failedKinds += failure.kind.name
                    failure.exceptionCallee?.let { exceptionCallees += it }
                    if (reportedErrors.add(error, failure)) reporter.reportFailure(failure.copy(errorStyle = config.errorStyle))
                }
                result.verdictOrThrow()
            }
            when (verdict) {
                Verdict.Verified -> {
                    val trust = conversion.trust
                    if (trust != null) config.trustLedger?.record(context.containingFilePath!!, name, trust)
                    if (isRoot) config.verifiedDeclarations?.record(declaration.symbol)
                    ({ copy(verification = "verified") })
                }
                is Verdict.Failed -> ({
                    copy(
                        verification = "failed",
                        verificationDetail = failedKinds.sorted().joinToString(","),
                        exceptionCallees = exceptionCallees.sorted().joinToString(","),
                    )
                })
                is Verdict.TimedOut -> {
                    reporter.reportFailure(timeoutFailure(name, declaration.source, verdict))
                    ({ copy(verification = "timeout") })
                }
            }
        } catch (e: Throwable) {
            when {
                e is UnsupportedFeatureException -> {
                    val source = if (classProgram) declaration.source else reportingSource(e.source, declaration)
                    reporter.reportTranslation(source, ConversionErrors.UNSUPPORTED_FEATURE, e.message, e.reason.name)
                    if (!classProgram) {
                        conversion.skips.reportConversionStopped(declaration, KotlinCondition.SkipReason.CONVERSION_ERRORS)
                    }
                    errorRow("${e.reason.name}: ${e.message}")
                }
                e is Exception || e is NotImplementedError || (!classProgram && e is StackOverflowError) -> {
                    val internal = (e as? SnaktInternalException) ?: e.asInternalErrorAt(declaration.source)
                    if (classProgram) reportClassInternalError(e, internal, declaration)
                    else reportInternalError(internal, declaration, conversion.skips)
                    errorRow("${internal.reason.name}: ${internal.message}")
                }
                else -> {
                    if (!classProgram || config.declarationReport == null) throw e
                    e.rethrowAfterRecording {
                        val internal = e.asInternalErrorAt(declaration.source)
                        site?.recordTimed(durationNanos, errorRow("${internal.reason.name}: ${internal.message}"))
                    }
                }
            }
        }
        site?.recordTimed(durationNanos, outcome)
    }

    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun reportClassInternalError(error: Throwable, internal: SnaktInternalException, declaration: FirDeclaration) {
        reporter.reportInternalFailure(declaration.source, internal)
        config.messageCollector.report(CompilerMessageSeverity.LOGGING, error.stackTraceToString())
    }

    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun <T> reportConversionErrors(
        declaration: FirDeclaration, converter: ProgramConverter, site: ProgramReportSite?, input: T, convert: (T) -> Unit,
    ) {
        try {
            convert(input)
        } catch (e: ReportAppendException) {
            throw e
        } catch (e: UnsupportedFeatureException) {
            reporter.reportTranslation(reportingSource(e.source, declaration), ConversionErrors.UNSUPPORTED_FEATURE, e.message, e.reason.name)
            converter.skips.reportConversionStopped(declaration, KotlinCondition.SkipReason.CONVERSION_ERRORS)
            recordTranslationStop(site, e)
        } catch (e: SnaktInternalException) {
            reportInternalError(e, declaration, converter.skips)
            recordInternalStop(site, e)
        } catch (e: Exception) {
            val internal = e.asInternalErrorAt(declaration.source)
            reportInternalError(internal, declaration, converter.skips)
            recordInternalStop(site, internal)
        } catch (e: NotImplementedError) {
            val internal = e.asInternalErrorAt(declaration.source)
            reportInternalError(internal, declaration, converter.skips)
            recordInternalStop(site, internal)
        }
    }

    fun recordTranslationStop(site: ProgramReportSite?, e: UnsupportedFeatureException) =
        site?.record { stoppedBy(FailureKind.UNSUPPORTED_FEATURE.name, e.reason.name, e.message) }

    fun recordInternalStop(site: ProgramReportSite?, e: SnaktInternalException) =
        site?.record { stoppedBy(FailureKind.INTERNAL_ERROR.name, e.reason.name, e.message) }

    fun recordConversionStop(site: ProgramReportSite?, failure: Failure) =
        site?.record { stoppedBy(failure.kind.name, failure.reasonCode, failure.detail) }

    private fun DeclarationReport.Row.stoppedBy(kind: String, reason: String, detail: String) =
        copy(conversion = "stopped", conversionKind = kind, conversionReason = reason, conversionDetail = detail)

    private val Failure.reasonCode: String
        get() = when (val condition = condition) {
            is KotlinCondition.Translation -> condition.reason
            is KotlinCondition.Tool -> condition.reason
            is KotlinCondition.SpecOf -> condition.rule.name
            is KotlinCondition.Exposes -> condition.rule.name
            is KotlinCondition.ExternalSpec -> condition.rule.name
            is KotlinCondition.Law -> condition.rule.name
            is KotlinCondition.Lemma -> condition.rule.name
            is KotlinCondition.OwnerMark -> condition.rule.name
            is KotlinCondition.Observer -> condition.rule.name
            is KotlinCondition.Skipped -> condition.reason.name
            is KotlinCondition.OpaqueCall -> condition.reason.name
            is PurityCondition -> condition.rule.name
            is TerminationCondition -> condition.rule.name
            is FoldOwnershipCondition -> condition.rule.name
            is ConversionOwnershipCondition.MissingFacts -> condition.rule.name
            is ConversionOwnershipCondition.Read -> condition.reason.name
            else -> condition::class.java.simpleName
        }

    /**
     * The `exception_callees` entry of this failure, `KIND:origin:callee`, when it is an escaping exception that a call
     * raises; see docs/configuration.md#declaration-reports.
     */
    private val Failure.exceptionCallee: String?
        get() {
            val escape = condition as? KotlinCondition.ExceptionEscape ?: return null
            return "${kind.name}:${escape.calleeOrigin ?: return null}:${escape.calleeName}"
        }

    private val Failure.detail: String
        get() = when (val condition = condition) {
            is KotlinCondition.Translation -> condition.detail
            is KotlinCondition.Tool -> condition.detail
            else -> FailureToFirRenderer.message(this, ErrorStyle.USER_FRIENDLY)
        }

    context(context: CheckerContext, reporter: DiagnosticReporter)
    private fun reportInternalError(e: SnaktInternalException, declaration: FirDeclaration, skips: VerificationSkipReporter) {
        reporter.reportInternalFailure(reportingSource(e.source, declaration), e)
        skips.reportConversionStopped(declaration, KotlinCondition.SkipReason.INTERNAL_ERROR)
        config.messageCollector.report(CompilerMessageSeverity.LOGGING, e.stackTraceToString())
    }

    /**
     * Where to report an error that stopped the conversion of [declaration]. The error may come from a callee, a class or
     * a library declaration that the conversion embeds; it is reported at [source] only when that lies inside
     * [declaration], so that the declaration whose conversion stopped always carries it.
     */
    internal fun reportingSource(source: KtSourceElement?, declaration: FirDeclaration): KtSourceElement? {
        val outer = declaration.source ?: return source
        return source?.takeIf { it.isWithin(outer) } ?: outer
    }

    private fun KtSourceElement.isWithin(outer: KtSourceElement): Boolean {
        val sameFile = when {
            this is KtPsiSourceElement && outer is KtPsiSourceElement -> psi.containingFile == outer.psi.containingFile
            this is KtLightSourceElement && outer is KtLightSourceElement -> treeStructure === outer.treeStructure
            else -> false
        }
        return sameFile && startOffset >= outer.startOffset && endOffset <= outer.endOffset
    }

    private fun getProgramForLogging(program: Program): Program? = when (config.logLevel) {
        LogLevel.ONLY_WARNINGS -> null
        LogLevel.SHORT_VIPER_DUMP -> program.toShort().withoutPredicates()
        LogLevel.SHORT_VIPER_DUMP_WITH_PREDICATES -> program.toShort()
        LogLevel.FULL_VIPER_DUMP -> program
    }

    private fun getAnnotationId(name: String): ClassId =
        ClassId(FqName.fromSegments(listOf("org", "jetbrains", "kotlin", "formver", "plugin")), Name.identifier(name))

    private val dumpExpEmbeddingsId: ClassId = getAnnotationId("DumpExpEmbeddings")

    /** Why the source function [declaration] is not converted, or null when it is. */
    private fun PluginConfiguration.exclusion(declaration: FirFunction): String? = when {
        declaration.symbol.neverConvert(session) -> "NEVER_CONVERT"
        declaration.hasAnnotation(specOfId, session) -> "SPEC_OF"
        declaration.symbol.isLaw(session) -> "LAW"
        conversionSelection != TargetsSelection.ALL_TARGETS -> "NOT_SELECTED"
        else -> null
    }

    private fun PluginConfiguration.shouldVerify(declaration: FirDeclaration): Boolean = when {
        declaration.symbol.neverVerify(session) -> false
        else -> verificationSelection == TargetsSelection.ALL_TARGETS
    }

    private fun shouldDumpExpEmbeddings(declaration: FirDeclaration): Boolean =
        declaration.hasAnnotation(dumpExpEmbeddingsId, session)
}
