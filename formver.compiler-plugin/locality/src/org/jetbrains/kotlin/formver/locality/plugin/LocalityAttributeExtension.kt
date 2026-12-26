/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.extensions.FirTypeAttributeExtension
import org.jetbrains.kotlin.fir.expressions.FirAnnotation
import org.jetbrains.kotlin.fir.types.ConeAttribute
import org.jetbrains.kotlin.name.ClassId

internal class LocalityAttributeExtension(
    session: FirSession,
    private val annotationIds: Set<ClassId>
) : FirTypeAttributeExtension(session) {
    companion object {
        fun getFactory(annotationIds: Set<ClassId>): Factory {
            return Factory { session -> LocalityAttributeExtension(session, annotationIds) }
        }
    }

    override fun extractAttributeFromAnnotation(annotation: FirAnnotation): ConeAttribute<*>? {
        if (annotation.toAnnotationClassId(session) !in annotationIds) return null

        return LocalityAttribute
    }

    override fun convertAttributeToAnnotation(attribute: ConeAttribute<*>): FirAnnotation? {
        return null
    }
}
