/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.runners


import org.jetbrains.kotlin.formver.common.services.DiagnosticsCollector
import org.jetbrains.kotlin.formver.common.services.PluginAnnotationsProvider
import org.jetbrains.kotlin.formver.common.services.TagCollector
import org.jetbrains.kotlin.diagnostics.KtDiagnostic
import org.jetbrains.kotlin.formver.plugin.compiler.PluginErrors
import org.jetbrains.kotlin.formver.plugin.services.*
import org.jetbrains.kotlin.test.builders.TestConfigurationBuilder
import org.jetbrains.kotlin.formver.common.services.configureJvmFirEnvironment
import org.jetbrains.kotlin.test.directives.DiagnosticsDirectives.RENDER_DIAGNOSTICS_FULL_TEXT
import org.jetbrains.kotlin.test.directives.FirDiagnosticsDirectives.ENABLE_PLUGIN_PHASES
import org.jetbrains.kotlin.test.directives.JvmEnvironmentConfigurationDirectives.FULL_JDK
import org.jetbrains.kotlin.test.directives.TestPhaseDirectives.LATEST_PHASE_IN_PIPELINE
import org.jetbrains.kotlin.test.frontend.fir.FirCliJvmFacade
import org.jetbrains.kotlin.test.model.FrontendKinds
import org.jetbrains.kotlin.test.model.TestFile
import org.jetbrains.kotlin.test.runners.AbstractKotlinCompilerJvmTest
import org.jetbrains.kotlin.test.services.*
import java.io.File
import java.nio.file.Path

enum class TestMode {
    CHECK_CONVERSION, UPDATE, FULL
}

fun getTestMode(): TestMode {
    return when (System.getProperty("formver.testMode")) {
        "CHECK_CONVERSION" -> TestMode.CHECK_CONVERSION
        "UPDATE" -> TestMode.UPDATE
        "FULL" -> TestMode.FULL
        null -> TestMode.FULL
        else -> error("Unknown test mode: ${System.getProperty("formver.testMode")}")
    }
}

/** Whether [file] is a spec that a module of the test names with [FormVerDirectives.EXTERNAL_SPEC]. */
private fun TestServices.namesExternalSpec(file: TestFile): Boolean {
    val canonical = file.originalFile.canonicalFile
    return moduleStructure.modules.any { module -> module.directives[FormVerDirectives.EXTERNAL_SPEC].any { File(it).canonicalFile == canonical } }
}

abstract class KindOrMessageDiagnosticsCollector(testServices: TestServices) : DiagnosticsCollector(testServices) {
    override fun recordsAdditionalFile(file: TestFile): Boolean = testServices.namesExternalSpec(file)
    override fun renderMessage(diagnostic: KtDiagnostic): String =
        if (testServices.moduleStructure.modules.any { FormVerDirectives.DIAGNOSTIC_KINDS in it.directives }) {
            diagnostic.factory.name
        } else {
            super.renderMessage(diagnostic)
        }
}

class ConversionDiagnosticsCollector(testServices: TestServices) : KindOrMessageDiagnosticsCollector(testServices) {
    override val fileExtension: String = ".fir.diag.txt"
    override fun records(diagnostic: KtDiagnostic): Boolean = diagnostic.factory != PluginErrors.VIPER_TEXT
}

/**
 * The generated Viper text, kept apart from [ConversionDiagnosticsCollector] so that the diagnostics stay readable.
 */
class ViperTextCollector(testServices: TestServices) : DiagnosticsCollector(testServices) {
    override fun recordsAdditionalFile(file: TestFile): Boolean = testServices.namesExternalSpec(file)
    override val fileExtension: String = ".viper.txt"
    override fun records(diagnostic: KtDiagnostic): Boolean = diagnostic.factory == PluginErrors.VIPER_TEXT
}

class VerificationDiagnosticsCollector(testServices: TestServices) : KindOrMessageDiagnosticsCollector(testServices) {
    override val fileExtension: String = ".viper.diag.txt"
}

class ConversionTagCollector(testService: TestServices) : TagCollector(testService) {
    override val tagsToConsider: List<String> = PluginErrors.tags()
}

class AllTagCollector(testService: TestServices) : TagCollector(testService)


val TestServices.conversionDiagnosticsCollector: ConversionDiagnosticsCollector by TestServices.testServiceAccessor()
val TestServices.viperTextCollector: ViperTextCollector by TestServices.testServiceAccessor()
val TestServices.verificationDiagnosticsCollector: VerificationDiagnosticsCollector by TestServices.testServiceAccessor()
val TestServices.conversionTagCollector: ConversionTagCollector by TestServices.testServiceAccessor()
val TestServices.allTagCollector: AllTagCollector by TestServices.testServiceAccessor()
val TestServices.trustReportCollector: TrustReportCollector by TestServices.testServiceAccessor()
val TestServices.vacuityContextCollector: VacuityContextCollector by TestServices.testServiceAccessor()

/**
 * Runs tests with different modes based on the formver.testMode system property.
 * This test driver divides each test into two phases: conversion and verification.
 *
 * The conversion phase includes: uniqueness, conversion, purity, and viper consistency
 * The verification phase includes: viper verification
 *
 * The following modes exist:
 *
 * - CHECK_CONVERSION: runs only the conversion phase.
 * Use case: Check that code modification did not change the output of the conversion
 *
 * - UPDATE: runs the conversion and for those tests that changed, run the verification as well
 * Use case: After modifications check if the output is correct
 *
 * - FULL: runs all conversions and verification
 * Use case: Use before open PR and in the CI
 */
abstract class AbstractPhasedDiagnosticTest : AbstractKotlinCompilerJvmTest() {
    override fun runTest(filePath: String) {
        val cache = if (getTestMode() == TestMode.CHECK_CONVERSION) ConversionResultCache.forRequest() else null
        if (cache == null) super.runTest(filePath) else cache.run(Path.of(filePath)) { super.runTest(filePath) }
    }

    override fun configure(builder: TestConfigurationBuilder) = with(builder) {
        defaultDirectives {
            LATEST_PHASE_IN_PIPELINE with TestPhase.FRONTEND
            +ENABLE_PLUGIN_PHASES
            +RENDER_DIAGNOSTICS_FULL_TEXT
            +FULL_JDK
        }
        configureJvmFirEnvironment()

        facadeStep(::FirCliJvmFacade)
        handlersStep(FrontendKinds.FIR, compilationStage = CompilationStage.FIRST) {
            useHandlers(::AfterConversionHandler)
        }

        // These special services are used to divide the conversion and verification diagnostics/tags
        useAdditionalService(::ConversionDiagnosticsCollector)
        useAdditionalService(::ViperTextCollector)
        useAdditionalService(::VerificationDiagnosticsCollector)
        useAdditionalService(::ConversionTagCollector)
        useAdditionalService(::AllTagCollector)
        useAdditionalService(::VerificationOutcomes)
        useAdditionalService(::TrustReportCollector)
        useAdditionalService(::VacuityContextCollector)

        // This facade might verify the programs. This depends on the testMode and the result of the conversion check.
        facadeStep(::ViperProgramVerificationFacade)
        handlersStep(
            FrontendKinds.FIR, compilationStage = CompilationStage.FIRST
        ) {
            useHandlers(::ViperResultHandler)
        }

        useAdditionalSourceProviders(::StdlibReplacementsProvider, ::ExternalSpecProvider)

        useConfigurators(
            ::PluginAnnotationsProvider, ::ExtensionRegistrarConfigurator
        )
    }

    override fun createKotlinStandardLibrariesPathProvider(): KotlinStandardLibrariesPathProvider {
        return EnvironmentBasedStandardLibrariesPathProvider
    }
}
