/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType

/** Whether the token [subject] is live, or whether the value [subject] is frozen, in the current state. */
data class OwnerMarkQuery(val subject: ExpEmbedding, val kind: Kind) : ExpEmbedding {
    enum class Kind(val functionName: String) { LIVE("live"), FROZEN("frozen") }

    override val type = buildType { boolean() }
    override fun children() = sequenceOf(subject)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitOwnerMarkQuery(this)
}
