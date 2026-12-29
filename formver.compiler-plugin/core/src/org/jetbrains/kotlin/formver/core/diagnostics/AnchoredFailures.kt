package org.jetbrains.kotlin.formver.core.diagnostics

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.core.purity.isInFileOf

/**
 * This failure as the check of the declaration at [anchor] reports it. A diagnostic takes its file from the check that
 * reports it, so a failure located in another file moves to [anchor] and keeps its location as [Failure.foreignOrigin].
 */
fun Failure.anchoredIn(anchor: KtSourceElement?): Failure {
    val source = primary ?: return this
    if (anchor == null || source.isInFileOf(anchor)) return this
    return copy(primary = anchor, foreignOrigin = source)
}
