package org.jetbrains.kotlin.formver.common

import org.jetbrains.kotlin.KtLightSourceElement
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.text

private const val MAX_CLAUSE_LENGTH = 80

/** The position of [source], which says so when it has no file name and lies in another file than [primary]. */
internal fun counterexampleLocation(
    source: KtSourceElement, primary: KtSourceElement?,
): String? {
    val text = when (source) {
        is KtPsiSourceElement -> source.psi.containingFile.text
        is KtLightSourceElement -> source.treeStructure.toString(source.treeStructure.root).toString()
        else -> return null
    }
    val before = text.take(source.startOffset)
    val line = before.count { it == '\n' }.toLong() + 1
    val column = before.length.toLong() - before.lastIndexOf('\n').toLong()
    val file = (source as? KtPsiSourceElement)?.psi?.containingFile?.name
    val unnamedForeign = source is KtLightSourceElement &&
        primary is KtLightSourceElement && source.treeStructure !== primary.treeStructure
    val elsewhere = if (unnamedForeign) " in another file" else ""
    return "${file?.let { "$it:" }.orEmpty()}$line:$column$elsewhere"
}

/** The text of [source], clipped and quoted, with its location; null when it has no text. */
internal fun quoted(
    source: KtSourceElement, primary: KtSourceElement?,
): String? {
    val text = source.text?.toString()?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val shown = if (text.length > MAX_CLAUSE_LENGTH) text.take(MAX_CLAUSE_LENGTH) + "..." else text
    val location = counterexampleLocation(source, primary)?.let { " ($it)" }.orEmpty()
    return "`$shown`$location"
}
