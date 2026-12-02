package com.fluia.fluiagent.focus

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FocusChatContextTest {
    @Test fun `configuracao inicial e incluida antes de persistir sem iniciar sessao`() {
        val json = JSONObject(focusChatContext(FocusState(), 1000, true))
        assertFalse(json.getBoolean("configuration_saved"))
        assertFalse(json.getBoolean("validation_armed"))
        assertEquals("Estudar Python", json.getJSONObject("configuration").getString("objetivo"))
        assertEquals(50, json.getJSONObject("configuration").getInt("duracao_minutos"))
        assertTrue(json.isNull("session"))
    }

    @Test fun `revogacao omite uso e snapshot nao exporta pacotes observados`() {
        val state = FocusState(session = FocusSession("teste", FocusConfig(), 0, 60000,
            usageMs = mapOf("com.example.private" to 2000), outsideMs = 2000), configSaved = true)
        assertTrue(JSONObject(focusChatContext(state, 1000, false)).isNull("session"))
        val json = focusChatContext(state, 1000, true)
        assertFalse(json.contains("com.example.private"))
        assertEquals(2000L, JSONObject(json).getJSONObject("session").getLong("outside_ms"))
    }
}
