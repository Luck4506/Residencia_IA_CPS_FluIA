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

    @Test fun `hoje recorta sessao de ontem e difere de ultimas 24 horas`() {
        val events = listOf(resume(-3600, "a"),
            UsageObservation(start.plusSeconds(10), "a", UsageObservation.Kind.PAUSED))
        assertEquals(10_000L, summarizeDurations(events, period)["a"])
        val last24h = UsagePeriod(period.end.minusSeconds(86400), period.end)
        assertEquals(3_610_000L, summarizeDurations(events, last24h)["a"])
    }

    @Test fun `duracao respeita pausa bloqueio duplicatas e fim aberto`() {
        val events = listOf(resume(0, "a"), resume(1, "a"),
            UsageObservation(start.plusSeconds(10), "b", UsageObservation.Kind.PAUSED),
            UsageObservation(start.plusSeconds(20), null, UsageObservation.Kind.RESET),
            resume(30, "b"), resume(60, "c"))
        assertEquals(mapOf("a" to 20_000L, "b" to 30_000L), summarizeDurations(events.reversed(), period))
        assertTrue(summarizeDurations(emptyList(), period).isEmpty())
        assertTrue(summarizeDurations(listOf(
            UsageObservation(start, "a", UsageObservation.Kind.PAUSED)), period).isEmpty())
    }

    @Test fun `pausa anterior a janela nao carrega uso antigo`() {
        val events = listOf(resume(-60, "a"),
            UsageObservation(start.minusSeconds(10), "a", UsageObservation.Kind.PAUSED), resume(50, "b"))
        assertEquals(mapOf("b" to 10_000L), summarizeDurations(events, period))
    }
}
