/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.formver.core.conversion.ConstructionVerdicts
import org.jetbrains.kotlin.formver.core.conversion.ConstantArrays
import org.jetbrains.kotlin.formver.core.conversion.OverflowSites
import org.jetbrains.kotlin.formver.core.conversion.UncheckedInitializers
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.formver.common.SelectedFilesComponent
import org.jetbrains.kotlin.formver.common.FailureDiagnostics
import org.jetbrains.kotlin.formver.common.ExternalSpecificationRegistry

class FormalVerificationPluginExtensionRegistrar(private val config: PluginConfiguration) : FirExtensionRegistrar() {
    override fun ExtensionRegistrarContext.configurePlugin() {
        registerDiagnosticContainers(PluginErrors)
        registerDiagnosticContainers(VerificationErrors)
        registerDiagnosticContainers(FailureDiagnostics)
        +{ session: org.jetbrains.kotlin.fir.FirSession -> ExternalSpecificationRegistry(session, config.externalSpecs) }
        +{ session: org.jetbrains.kotlin.fir.FirSession ->
            val programs = ClassPrograms(session, config)
            ConstructionVerdicts(session, programs::constructionVerified)
        }
        +{ session: org.jetbrains.kotlin.fir.FirSession -> SelectedFilesComponent(session, config.selectedFiles) }
        +{ session: org.jetbrains.kotlin.fir.FirSession -> OverflowSites(session) }
        +{ session: org.jetbrains.kotlin.fir.FirSession -> ConstantArrays(session) }
        +{ session: org.jetbrains.kotlin.fir.FirSession -> UncheckedInitializers(session) }
        +PluginAdditionalCheckers.getFactory(config)
    }
}
