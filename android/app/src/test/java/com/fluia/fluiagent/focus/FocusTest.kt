package com.fluia.fluiagent.focus

import org.junit.Assert.*
import org.junit.Test

/** Regras com eventos sintéticos, sem coletar dados do emulador. */
class FocusTest {
    private fun resume(at: Long, pkg: String) = FocusEvent(at, pkg, FocusEvent.Kind.RESUME)
    private fun pause(at: Long, pkg: String) = FocusEvent(at, pkg, FocusEvent.Kind.PAUSE)

    @Test fun `recorta sessao e nao importa uso anterior`() {
        val events = listOf(resume(0, "old"), resume(150, "study"), pause(250, "study"), resume(400, "outside"))
        assertEquals(mapOf("study" to 100L), sessionUsage(events, 100, 300))
    }
    @Test fun `troca de app tela apagada e fim aberto sao limitados`() {
        val events = listOf(resume(100, "study"), resume(200, "outside"),
            FocusEvent(240, null, FocusEvent.Kind.RESET), resume(300, "study"))
        assertEquals(mapOf("study" to 200L, "outside" to 40L), sessionUsage(events, 100, 400))
    }
    @Test fun `pausa atrasada de outro pacote nao encerra o app atual`() {
        val events = listOf(resume(0, "a"), resume(100, "b"), pause(150, "a"), pause(200, "b"))
        assertEquals(mapOf("a" to 100L, "b" to 100L), sessionUsage(events, 0, 300))
    }
    @Test fun `retomada repetida e recalculo nao duplicam tempo`() {
        val events = listOf(resume(0, "a"), resume(100, "a"))
        assertEquals(mapOf("a" to 200L), sessionUsage(events, 0, 200))
        assertEquals(mapOf("a" to 300L), sessionUsage(events, 0, 300))
    }
    @Test fun `inicio desconhecido nao inventa uso`() {
        assertTrue(sessionUsage(emptyList(), 0, 300).isEmpty())
        assertTrue(sessionUsage(listOf(pause(200, "a")), 0, 300).isEmpty())
    }
    @Test fun `somente pacotes fora do foco e nao neutros contam`() {
        assertEquals(100L, outsideFocusMs(mapOf("a" to 100L, "b" to 100L, "home" to 50L), setOf("a"), setOf("home")))
        val config = FocusConfig(distractionLimitMinutes = 1)
        assertFalse(exceededLimit(60_000, config))
        assertTrue(exceededLimit(60_001, config))
        assertFalse(exceededLimit(0, config.copy(distractionLimitMinutes = 0)))
        assertTrue(exceededLimit(1, config.copy(distractionLimitMinutes = 0)))
    }
    @Test fun `configuracao rejeita limite maior que sessao e pacote invalido`() {
        assertThrows(IllegalArgumentException::class.java) { FocusConfig(durationMinutes = 0) }
        assertThrows(IllegalArgumentException::class.java) { FocusConfig(durationMinutes = 5, distractionLimitMinutes = 6) }
        assertThrows(IllegalArgumentException::class.java) { FocusConfig(allowedPackages = setOf("Google Docs")) }
        assertThrows(IllegalArgumentException::class.java) { FocusConfig(objective = " ") }
    }
    @Test fun `json preserva unidades pacotes e configuracao da sessao`() {
        val config = FocusConfig(objective = "Estudar Python: listas e funções")
        assertEquals(config, configFromJson(config.toJson()))
        assertFalse(validationArmedFromJson(config.toJson()))
        assertTrue(validationArmedFromJson(config.toJson(validationArmed = true)))
        val session = FocusSession("teste", config, 1000, 61000, updatedMs = 31000,
            usageMs = mapOf("com.example.study" to 15000), outsideMs = 15000, alerted = true, eventCount = 2)
        assertEquals(session, sessionFromJson(session.toJson()))
        assertEquals(0.25, session.toJson().getJSONObject("minutos_por_app").getDouble("com.example.study"), 0.00001)
        assertEquals("android_usage_events", session.toJson().getString("origem"))
    }
}
