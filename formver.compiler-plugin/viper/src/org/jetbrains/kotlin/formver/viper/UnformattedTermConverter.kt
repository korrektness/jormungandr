package org.jetbrains.kotlin.formver.viper

import scala.Function1
import scala.Tuple2
import scala.collection.immutable.Queue
import viper.silicon.decider.TermToSMTLib2Converter
import viper.silicon.state.terms.Decl
import viper.silicon.state.terms.Sort
import viper.silicon.state.terms.Term
import viper.silver.ast.pretty.Bounce
import viper.silver.ast.pretty.FastPrettyPrinterBase
import scala.collection.immutable.Seq as ScalaSeq

private typealias Out = Function1<Any, Bounce<ScalaSeq<String>>>
private typealias OutGroup = Function1<Any, Function1<Out, Bounce<Out>>>
private typealias TreeCont = Function1<Any, Function1<Queue<Tuple2<Any, OutGroup>>, Bounce<Out>>>
private typealias Cont = Function1<Tuple2<Any, Any>, Function1<TreeCont, Bounce<TreeCont>>>

/**
 * Converts to the same SMT-LIB tokens as [TermToSMTLib2Converter], but breaks the line wherever that converter may break it
 * and does not indent, instead of fitting the text into 80 columns. Z3 reads both alike.
 */
internal class UnformattedTermConverter : TermToSMTLib2Converter() {
    override fun convert(s: Sort): String = render(s).unformatted()
    override fun convertSanitized(s: Sort): String = doRender(s, true).unformatted()
    override fun convert(d: Decl): String = render(d).unformatted()
    override fun convert(t: Term): String = render(t).unformatted()

    override fun text(t: String): Cont = if (t.isEmpty()) Document.Empty else Document.Text(t)
    override fun line(repl: String): Cont = Document.Line
    override fun nil(): Cont = Document.Empty
    override fun group(d: Cont): Cont = d
    override fun nest(j: Int, d: Cont): Cont = d
    override fun ContOps(dl: Cont): FastPrettyPrinterBase.ContOps = Concatenation(dl)

    private inner class Concatenation(private val left: Cont) : FastPrettyPrinterBase.ContOps(left) {
        override fun `$less$greater`(dr: Cont): Cont = Document.Pair(left, dr)
    }
}

private sealed class Document : Cont {
    override fun apply(widths: Tuple2<Any, Any>): Function1<TreeCont, Bounce<TreeCont>> =
        error("Silicon's printer laid out a document of UnformattedTermConverter.")

    object Empty : Document()
    object Line : Document()
    class Text(val text: String) : Document()
    class Pair(val left: Cont, val right: Cont) : Document()
}

private fun Cont.unformatted(): String {
    val result = StringBuilder()
    val pending = ArrayDeque<Cont>()
    pending.addLast(this)
    while (pending.isNotEmpty()) {
        when (val next = pending.removeLast() as Document) {
            Document.Empty -> {}
            Document.Line -> result.append('\n')
            is Document.Text -> result.append(next.text)
            is Document.Pair -> {
                pending.addLast(next.right)
                pending.addLast(next.left)
            }
        }
    }
    return result.toString()
}
