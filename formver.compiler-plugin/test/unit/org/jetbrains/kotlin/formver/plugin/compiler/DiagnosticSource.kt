package org.jetbrains.kotlin.formver.plugin.compiler

import com.intellij.lang.LighterASTNode
import com.intellij.openapi.util.Ref
import com.intellij.util.diff.FlyweightCapableTreeStructure
import org.jetbrains.kotlin.KtLightSourceElement
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.jetbrains.kotlin.diagnostics.KtDiagnosticWithParameters1
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureToFirRenderer
import org.jetbrains.kotlin.lexer.KtTokens
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun node(offset: Int) = object : LighterASTNode {
    override fun getTokenType() = KtTokens.IDENTIFIER
    override fun getStartOffset() = offset
    override fun getEndOffset() = offset + 1
}

/** A source file with its own identity: two files are distinct even if their [text] is equal. */
internal fun diagnosticFile(text: String = "x"): FlyweightCapableTreeStructure<LighterASTNode> =
    object : FlyweightCapableTreeStructure<LighterASTNode> {
        private val root = node(0)
        override fun getRoot() = root
        override fun getParent(node: LighterASTNode): LighterASTNode? = null
        override fun getChildren(node: LighterASTNode, into: Ref<Array<LighterASTNode>>): Int {
            into.set(emptyArray())
            return 0
        }
        override fun disposeChildren(nodes: Array<LighterASTNode>, count: Int) {}
        override fun toString(node: LighterASTNode): CharSequence = text
        override fun getStartOffset(node: LighterASTNode) = node.startOffset
        override fun getEndOffset(node: LighterASTNode) = node.endOffset
    }

/** A one-character element of [file], which is a new file unless the caller passes one. */
internal fun diagnosticSource(
    offset: Int, file: FlyweightCapableTreeStructure<LighterASTNode> = diagnosticFile(),
): KtSourceElement = KtLightSourceElement(node(offset), offset, offset + 1, file)

/** Asserts that the FIR adapter reports [failure] unchanged, at its primary location and as its kind's diagnostic. */
internal fun assertFirDiagnostic(failure: Failure) {
    val diagnostic = assertIs<KtDiagnosticWithParameters1<*>>(
        FailureToFirRenderer.diagnostic(failure, LanguageVersionSettingsImpl.DEFAULT))
    assertSame(failure.kind.factory, diagnostic.factory)
    assertEquals(failure.kind.severity, diagnostic.severity)
    assertSame(failure, diagnostic.a)
    assertSame<Any?>(failure.primary, diagnostic.element)
    assertEquals(failure.primary!!.startOffset, diagnostic.firstRange.startOffset)
    assertEquals(failure.primary!!.endOffset, diagnostic.firstRange.endOffset)
    assertTrue(FailureToFirRenderer.message(failure).isNotBlank())
}
