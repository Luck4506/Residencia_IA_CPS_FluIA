package com.fluia.fluiagent.recommendations

import org.junit.Assert.*
import org.junit.Test

class SessionRecommendationAttemptsTest {
    @Test fun `falha pode repetir com intervalo mas nao em loop`() {
        val attempts = SessionRecommendationAttempts()
        assertTrue(attempts.start("s1", 0))
        assertFalse(attempts.start("s1", 59_999))
        assertTrue(attempts.start("s1", 60_000))
        assertTrue(attempts.start("s1", 120_000))
        assertFalse(attempts.start("s1", 180_000))
    }

    @Test fun `sucesso encerra tentativas e troca de escopo reinicia`() {
        val attempts = SessionRecommendationAttempts()
        assertTrue(attempts.start("s1", 0))
        attempts.complete("s1")
        assertFalse(attempts.start("s1", 60_000))
        assertTrue(attempts.start("s2", 60_000))
        attempts.reset()
        assertTrue(attempts.start("s2", 60_001))
    }
}
