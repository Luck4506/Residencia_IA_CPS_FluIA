package com.fluia.fluiagent.recommendations

/** Reavalia falhas em eventos futuros do monitor, com intervalo e limite por sessão.
 * O relógio é monotônico; sucesso encerra tentativas até mudar de sessão/conta.
 */
internal class SessionRecommendationAttempts {
    private var session: String? = null
    private var attempts = 0
    private var nextAttemptAt = 0L
    private var completed = false

    fun start(id: String, nowMs: Long): Boolean {
        if (session != id) {
            reset()
            session = id
        }
        if (completed || attempts >= 3 || nowMs < nextAttemptAt) return false
        attempts++
        nextAttemptAt = nowMs + 60_000L
        return true
    }

    fun complete(id: String) {
        if (session == id) completed = true
    }

    fun reset() {
        session = null
        attempts = 0
        nextAttemptAt = 0L
        completed = false
    }
}
