/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.analysis.extensions.FirAdditionalCheckersExtension
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.formver.locality.contract.plugin.ExpressionLocalityContractResolver
import org.jetbrains.kotlin.formver.locality.contract.plugin.LocalityContractAdditionalCheckers
import org.jetbrains.kotlin.formver.uniqueness.attribute.ImmutabilityAttributeExtension
import org.jetbrains.kotlin.formver.uniqueness.attribute.UniquenessAttributeExtension
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

internal val defaultLocalityAnnotationId =
    ClassId(
        FqName("org.jetbrains.kotlin.formver.plugin"),
        Name.identifier("Borrowed")
    )

/** `@Held` on a parameter borrows it, as `@Borrowed` does. */
val defaultHeldAnnotationId =
    ClassId(
        FqName("org.jetbrains.kotlin.formver.plugin"),
        Name.identifier("Held")
    )

val defaultUniquenessAnnotationId =
    ClassId(
        FqName("org.jetbrains.kotlin.formver.plugin"),
        Name.identifier("Unique")
    )

private val defaultImmutabilityAnnotationId =
    ClassId(
        FqName("org.jetbrains.kotlin.formver.plugin"),
        Name.identifier("Immutable")
    )

/**
 * The checker extensions that report locality diagnostics.
 */
val localityCheckerFactories: List<FirAdditionalCheckersExtension.Factory> = listOf(
    LocalityAdditionalCheckers.getFactory(),
    LocalityContractAdditionalCheckers.getFactory(),
)

/**
 * Registers the locality checker, and the `@Borrowed`, `@Unique` and `@Immutable` type attributes. Locality reads `@Unique` to find
 * the parameters that read-only callees borrow.
 */
class LocalityExtensionRegistrar(
    private val localityAnnotationId: ClassId = defaultLocalityAnnotationId,
    private val uniquenessAnnotationId: ClassId = defaultUniquenessAnnotationId,
    private val immutabilityAnnotationId: ClassId = defaultImmutabilityAnnotationId,
) : FirExtensionRegistrar() {
    override fun ExtensionRegistrarContext.configurePlugin() {
        registerDiagnosticContainers(org.jetbrains.kotlin.formver.common.FailureDiagnostics)
        +LocalityAttributeExtension.getFactory(setOf(localityAnnotationId, defaultHeldAnnotationId))
        +UniquenessAttributeExtension.getFactory(uniquenessAnnotationId)
        +ImmutabilityAttributeExtension.getFactory(immutabilityAnnotationId)
        +ExpressionLocalityContractResolver.getFactory()
        +ExpressionLocalityResolver.getFactory()
        +GraphDeclaredSymbolsResolver.getFactory()
        +GraphCapturedSymbolsResolver.getFactory()
        +GraphScopeLocalityResolver.getFactory()
        localityCheckerFactories.forEach { +it }
    }
}
