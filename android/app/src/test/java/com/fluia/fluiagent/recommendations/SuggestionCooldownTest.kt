package com.fluia.fluiagent.recommendations

import org.junit.Assert.*
import org.junit.Test

class SuggestionCooldownTest {
    @Test fun `espera comeca no recebimento com sucesso e termina automaticamente`() {
        var now = 1_000L
        val cooldown = SuggestionCooldown { now }
        assertEquals(0, cooldown.remainingSeconds())
        now += 90_000 // A espera pela rede não consome o intervalo após sucesso.
        cooldown.recordSuccess()
        assertEquals(60, cooldown.remainingSeconds())
        now += 59_001
        assertEquals(1, cooldown.remainingSeconds())
        now += 999
        assertEquals(0, cooldown.remainingSeconds())
        now += 300_000 // Retomada do app após ficar em segundo plano.
        assertEquals(0, cooldown.remainingSeconds())
    }

    @Test fun `troca de conta limpa intervalo e novo sucesso reinicia sessenta segundos`() {
        var now = 1_000L
        val cooldown = SuggestionCooldown { now }
        cooldown.recordSuccess()
        now += 1_000
        cooldown.reset()
        assertEquals(0, cooldown.remainingSeconds())
        cooldown.recordSuccess()
        assertEquals(60, cooldown.remainingSeconds())
    }
}
