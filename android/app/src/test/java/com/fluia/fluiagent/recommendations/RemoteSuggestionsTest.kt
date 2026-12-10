package com.fluia.fluiagent.recommendations

import com.fluia.fluiagent.ui.SuggestionActionTarget
import org.junit.Assert.*
import org.junit.Test

class RemoteSuggestionsTest {
    @Test
    fun `url de recomendacoes troca o sufixo chat`() {
        assertEquals(
            "https://exemplo.up.railway.app/recommendations/initial",
            recommendationsUrl("https://exemplo.up.railway.app/chat", "/recommendations/initial"),
        )
    }

    @Test
    fun `json preserva atalho tool e applyConfig`() {
        val item = RemoteSuggestion(
            id = "s1",
            title = "Meta",
            body = "Defina uma meta",
            motivo = "ok",
            refs = listOf("01"),
            chunkIds = listOf("01"),
            origin = "agents",
            actionTarget = SuggestionActionTarget.GOALS,
            proposedTool = ProposedTool("enviar_notificacao", mapOf("mensagem" to "Oi", "prioridade" to "media")),
            applyConfig = ApplyConfig("daily_goal", 120, "Estudar", true),
        )
        val roundTrip = RemoteSuggestionJson.decodeList(RemoteSuggestionJson.encodeList(listOf(item))).single()
        assertEquals(item.copy(dismissed = false), roundTrip.copy(dismissed = false))
        assertEquals(SuggestionActionTarget.GOALS, roundTrip.actionTarget)
        assertEquals("enviar_notificacao", roundTrip.proposedTool?.name)
        assertEquals(120, roundTrip.applyConfig?.minutes)
    }
    @Test
    fun `chunk tres antigo usa configuracao mesmo que tenha tool de aviso`() {
        val old = RemoteSuggestion(id = "s3", title = "Alertas", body = "Ajuste notificações",
            motivo = "", refs = listOf("CHUNK 03"), chunkIds = listOf("CHUNK 03"), origin = "agents",
            proposedTool = ProposedTool("enviar_notificacao", mapOf("prioridade" to "media")))
        assertTrue(old.configuresNotifications())
        assertFalse(old.copy(chunkIds = listOf("CHUNK 02")).configuresNotifications())
        val updated = old.copy(chunkIds = emptyList(), actionTarget = SuggestionActionTarget.NOTIFICATION_SETTINGS,
            proposedTool = null)
        val decoded = RemoteSuggestionJson.decodeList(RemoteSuggestionJson.encodeList(listOf(updated))).single()
        assertTrue(decoded.configuresNotifications())
        assertEquals(updated, decoded)
    }


    @Test fun `payload v2 preserva todas as escolhas do perfil`() {
        val profile = com.fluia.fluiagent.profile.UserProfile()
            .withPreferredName("Niko")
            .answer("priority", listOf("study", "night"))
        val payload = buildInitialRecommendationsPayload(profile, null, null, null, null, null, null, emptyList(), true)
        val encoded = payload.getJSONObject("profile")
        assertEquals(2, encoded.getInt("schemaVersion"))
        assertFalse(encoded.has("preferredName"))
        val choices = encoded.getJSONObject("answers").getJSONArray("priority")
        assertEquals(2, choices.length())
        assertEquals("study", choices.getString(0))
        assertEquals("night", choices.getString(1))
    }
}
