package org.jetbrains.kotlin.formver.plugin.compiler

import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSourceLocation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.viper.VerificationTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VerificationProgressTest {
    private class RecordingCollector : MessageCollector {
        val messages = mutableListOf<Pair<CompilerMessageSeverity, String>>()
        override fun clear() = messages.clear()
        override fun hasErrors(): Boolean = false
        override fun report(severity: CompilerMessageSeverity, message: String, location: CompilerMessageSourceLocation?) {
            messages += severity to message
        }
    }

    @Test
    fun `replay uses backend duration and starts before obtaining the result`() {
        val collector = RecordingCollector()
        val ticks = listOf(Long.MAX_VALUE).iterator()
        val progress = VerificationProgress(collector) { ticks.next() }
        var elapsed: Long? = null
        progress.run("queued", null, { elapsed }) {
            val (severity, message) = collector.messages.single()
            assertEquals(CompilerMessageSeverity.INFO, severity)
            assertTrue("queued" in message)
            elapsed = 42_000_000L
        }
        assertEquals(List(2) { CompilerMessageSeverity.INFO }, collector.messages.map { it.first })
        val finished = collector.messages.last().second
        assertTrue("queued" in finished)
        assertEquals(42L, reportedMillis(finished))
    }

    @Test
    fun `a timed-out declaration yields a timeout failure naming it and the next declaration still runs`() {
        val collector = RecordingCollector()
        val ticks = listOf(Long.MAX_VALUE - 499_999_999L, Long.MIN_VALUE + 1_000_000_000L,
            -500_000_000L, -250_000_000L).iterator()
        val progress = VerificationProgress(collector) { ticks.next() }
        var nextRan = false

        val timeout = progress.run("a.Slow.f", null) { throw VerificationTimeoutException(7) }
        val next = progress.run("a.fast", null) { nextRan = true }

        assertEquals(FailureKind.VERIFICATION_TIMEOUT, timeout?.kind)
        assertEquals(KotlinCondition.Timeout("a.Slow.f", 7), timeout?.condition)
        assertNull(next)
        assertTrue(nextRan)
        assertEquals(List(4) { CompilerMessageSeverity.INFO }, collector.messages.map { it.first })
        val (slowStart, slowEnd, fastStart, fastEnd) = collector.messages.map { it.second }
        assertTrue("a.Slow.f" in slowStart && "a.fast" !in slowStart)
        assertTrue("a.Slow.f" in slowEnd)
        assertEquals(1500L, reportedMillis(slowEnd))
        assertTrue("a.fast" in fastStart)
        assertTrue("a.fast" in fastEnd)
        assertEquals(250L, reportedMillis(fastEnd))
    }

    @Test
    fun `interruption propagates after reporting elapsed time`() {
        val collector = RecordingCollector()
        val ticks = listOf(Long.MAX_VALUE, Long.MIN_VALUE + 5_999_999L).iterator()
        val progress = VerificationProgress(collector) { ticks.next() }
        val interrupted = InterruptedException()

        val thrown = assertFailsWith<InterruptedException> {
            progress.run("cancelled", null) { throw interrupted }
        }

        assertSame(interrupted, thrown)
        assertEquals(2, collector.messages.size)
        assertEquals(6L, reportedMillis(collector.messages.last().second))
    }

    private fun reportedMillis(message: String): Long = Regex("-?\\d+").find(message)!!.value.toLong()
}
