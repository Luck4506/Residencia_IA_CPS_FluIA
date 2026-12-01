package com.fluia.fluiagent.usage

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

/** Testa a definição da métrica observada, sem equipará-la a sessões completas. */
class UsageEventSummaryTest {
    private val start = Instant.parse("2026-11-26T10:00:00Z")
    private val period = UsagePeriod(start, start.plusSeconds(60))
    private fun resume(second: Long, pkg: String) = UsageObservation(start.plusSeconds(second), pkg, UsageObservation.Kind.RESUMED)

    @Test fun `telas internas e retomadas duplicadas nao viram novas entradas`() {
        val result = summarizeEntries(listOf(resume(0, "a"), resume(1, "a"), resume(2, "b"), resume(3, "a")), period)
        assertEquals(2, result["a"]!!.count)
        assertEquals(start, result["a"]!!.first)
        assertEquals(1, result["b"]!!.count)
    }

    @Test fun `barreira permite nova entrada no mesmo pacote`() {
        val reset = UsageObservation(start.plusSeconds(2), null, UsageObservation.Kind.RESET)
        assertEquals(2, summarizeEntries(listOf(resume(0, "a"), reset, resume(3, "a")), period)["a"]!!.count)
    }

    @Test fun `respeita bordas ordena eventos e ignora pacote ausente`() {
        val events = listOf(resume(60, "fim"), resume(5, "a"), resume(-1, "antes"), resume(0, "a"), resume(1, ""))
        val result = summarizeEntries(events, period)
        assertEquals(setOf("a"), result.keys)
        assertEquals(1, result["a"]!!.count)
        assertEquals(start, result["a"]!!.first)
        assertTrue(summarizeEntries(emptyList(), period).isEmpty())
    }
}
