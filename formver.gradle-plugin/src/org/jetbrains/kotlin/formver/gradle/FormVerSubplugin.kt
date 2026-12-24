/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.gradle

import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.PathSensitivity
import org.gradle.tooling.provider.model.ToolingModelBuilderRegistry
import org.jetbrains.kotlin.formver.BuildConfig
import org.jetbrains.kotlin.formver.common.FormalVerificationPluginNames
import org.jetbrains.kotlin.formver.gradle.model.builder.FormVerModelBuilder
import org.jetbrains.kotlin.gradle.plugin.FilesOptionKind
import org.jetbrains.kotlin.gradle.plugin.FilesSubpluginOption
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilerPluginSupportPlugin
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.SubpluginArtifact
import org.jetbrains.kotlin.gradle.plugin.SubpluginOption
import javax.inject.Inject

class FormVerGradleSubplugin
@Inject internal constructor(
    private val registry: ToolingModelBuilderRegistry,
) : KotlinCompilerPluginSupportPlugin {
    override fun apply(target: Project) {
        target.extensions.create("formver", FormVerExtension::class.java)
        registry.register(FormVerModelBuilder())
    }

    override fun isApplicable(kotlinCompilation: KotlinCompilation<*>): Boolean = true

    override fun applyToCompilation(kotlinCompilation: KotlinCompilation<*>): Provider<List<SubpluginOption>> {
        val project = kotlinCompilation.target.project

        kotlinCompilation.defaultSourceSet.dependencies {
            implementation(BuildConfig.ANNOTATIONS_LIBRARY_COORDINATES)
        }

        val formVerExtension = project.extensions.getByType(FormVerExtension::class.java)
        val externalSpecs = project.files(formVerExtension.myExternalSpecs)
        // KGP does not track files options as task inputs; without this, an edited spec leaves the compilation
        // up to date and lets the build cache restore output verified against the old spec.
        kotlinCompilation.compileTaskProvider.configure { task ->
            task.inputs.files(externalSpecs)
                .withPropertyName("formverExternalSpecs")
                .withPathSensitivity(PathSensitivity.RELATIVE)
            // The compiler drops warnings from a compilation that has errors, which would hide the declarations
            // that were not verified behind a failure elsewhere.
            task.compilerOptions.freeCompilerArgs.add("-Xreport-all-warnings")
        }

        // A metadata compilation generates no code, so it never writes the report.
        val trustReportDirectory = if (kotlinCompilation.platformType == KotlinPlatformType.common) null else
            project.layout.buildDirectory.dir("formver/${kotlinCompilation.compileKotlinTaskName}")
        val trustReport = trustReportDirectory?.let { configureTrustReport(kotlinCompilation, it) }

        return project.provider { compilationOptions(project, formVerExtension, trustReport, externalSpecs) }
    }

    private fun configureTrustReport(
        kotlinCompilation: KotlinCompilation<*>,
        trustReportDirectory: Provider<Directory>,
    ): Provider<RegularFile> {
        val trustReport = trustReportDirectory.map { it.file("trust-report.txt") }
        kotlinCompilation.compileTaskProvider.configure { task ->
            task.outputs.dir(trustReportDirectory).withPropertyName("formverTrustReport")
            task.doLast { action ->
                val report = trustReport.get().asFile
                check(report.isFile) { "SnaKt wrote no trust report at $report." }
                action.logger.lifecycle("${report.readText().substringBefore('\n')} Details: $report")
            }
        }
        return trustReport
    }

    private fun compilationOptions(
        project: Project,
        formVerExtension: FormVerExtension,
        trustReport: Provider<RegularFile>?,
        externalSpecs: FileCollection,
    ): List<SubpluginOption> {
        val options = mutableListOf<SubpluginOption>()

        if (trustReport != null) {
            options += FilesSubpluginOption(
                FormalVerificationPluginNames.TRUST_REPORT_OPTION_NAME, listOf(trustReport.get().asFile), FilesOptionKind.INTERNAL
            )
        }

        options.addOption(FormalVerificationPluginNames.COUNTEREXAMPLES_OPTION_NAME, formVerExtension.myCounterexamples?.toString())
        options.addOption(FormalVerificationPluginNames.EXCEPTION_FREE_BY_DEFAULT_OPTION_NAME, formVerExtension.myExceptionFreeByDefault?.toString())
        options.addOption(FormalVerificationPluginNames.OVERFLOW_CHECKS_OPTION_NAME, formVerExtension.myOverflowChecks)
        formVerExtension.myVerifyOnly.forEach { options += SubpluginOption(FormalVerificationPluginNames.VERIFY_ONLY_OPTION_NAME, it) }
        val cacheDirectory = formVerExtension.myVerificationCacheDirectory
        if (cacheDirectory != null) {
            options += SubpluginOption(FormalVerificationPluginNames.VERIFICATION_CACHE_DIRECTORY_OPTION_NAME, project.file(cacheDirectory).absolutePath)
        }
        options.addOption(FormalVerificationPluginNames.VERIFICATION_TIMEOUT_OPTION_NAME, formVerExtension.myVerificationTimeout?.toString())
        options += formVerExtension.verificationWorkersOption()
        options.addOption(FormalVerificationPluginNames.LOG_LEVEL_OPTION_NAME, formVerExtension.myLogLevel)
        options.addOption(FormalVerificationPluginNames.ERROR_STYLE_NAME, formVerExtension.myErrorStyle)
        options.addOption(FormalVerificationPluginNames.CONVERSION_TARGETS_SELECTION_OPTION_NAME, formVerExtension.myConversionTargetsSelection)
        options.addOption(FormalVerificationPluginNames.VERIFICATION_TARGETS_SELECTION_OPTION_NAME, formVerExtension.myVerificationTargetsSelection)
        options.addOption(FormalVerificationPluginNames.DUMP_UNIQUENESS_CFG_OPTION_NAME, formVerExtension.myDumpUniquenessCFG?.toString())

        for (spec in externalSpecs.files.sorted()) {
            options += FilesSubpluginOption(
                FormalVerificationPluginNames.EXTERNAL_SPEC_OPTION_NAME, listOf(spec), FilesOptionKind.INTERNAL
            )
        }
        return options
    }

    private fun MutableList<SubpluginOption>.addOption(name: String, value: String?) {
        if (value != null) add(SubpluginOption(name, value))
    }

    override fun getCompilerPluginId(): String = FormalVerificationPluginNames.PLUGIN_ID

    override fun getPluginArtifact(): SubpluginArtifact =
        SubpluginArtifact(
            BuildConfig.COMPILER_PLUGIN_GROUP,
            BuildConfig.COMPILER_PLUGIN_NAME,
            BuildConfig.COMPILER_PLUGIN_VERSION
        )
}
