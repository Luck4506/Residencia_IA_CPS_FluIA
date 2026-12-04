package com.fluia.fluiagent.ui

import org.junit.Assert.*
import org.junit.Test

class SuggestionTest {
    @Test fun aboveGoalOffersOptionalBreakWithoutCallingItIllustrative() {
        val suggestion = buildSuggestion(200, 180, true, "Estudar", "Instagram 55 min", illustrative = true)
        assertTrue(suggestion.illustrative)
        assertTrue(suggestion.text.contains("intervalo sem celular"))
        assertFalse(suggestion.text.contains("ilustrativa"))
        assertTrue(suggestion.sourceNote.contains("exemplo da demonstração"))
    }

    @Test fun deviceUsageWithinGoalCitesAndroidAndIsNotIllustrative() {
        val suggestion = buildSuggestion(100, 180, true, "Descansar", "Leitor 40 min", illustrative = false)
        assertFalse(suggestion.illustrative)
        assertTrue(suggestion.text.contains("intervalo sem celular"))
        assertTrue(suggestion.sourceNote.contains("Android"))
        assertTrue(suggestion.observation.contains("neste aparelho"))
    }

    @Test fun eachSuggestedPromptKeepsItsOwnLocalReply() {
        val comparison = "20 min acima da meta que você definiu."
        val compare = offlineCommandReply(suggestedPrompts[0], "3 h 20 min", comparison, "Estudar", "intervalo", true)
        val study = offlineCommandReply(suggestedPrompts[1], "3 h 20 min", comparison, "Estudar", "intervalo", true)
        val change = offlineCommandReply(suggestedPrompts[2], "3 h 20 min", comparison, "Estudar", "Reserve um intervalo sem celular.", true)
        assertTrue(compare.content.contains("Sobre seus dados"))
        assertNull(compare.action)
        assertTrue(study.content.contains("período de estudo"))
        assertEquals("sources", study.action)
        assertTrue(change.content.contains("Reserve um intervalo sem celular."))
        assertEquals("sources", change.action)
        assertFalse(change.content.contains("ilustrativa"))
    }

    @Test fun missingGoalDoesNotInventAComparison() {
        val suggestion = buildSuggestion(40, null, true, null, "Mapas 10 min", illustrative = false)
        assertTrue(suggestion.relation.contains("Sem meta"))
        assertTrue(suggestion.text.contains("definir sua meta"))
        assertEquals("Definir meta", suggestion.actionLabel)
        assertEquals(SuggestionActionTarget.GOALS, suggestion.actionTarget)
    }
}
