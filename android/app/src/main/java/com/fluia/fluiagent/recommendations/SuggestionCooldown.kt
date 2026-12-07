package com.fluia.fluiagent.recommendations

/** Relógio monotônico: não depende da hora ajustável do aparelho e não conta tentativas falhas. */
internal class SuggestionCooldown(private val nowMs: () -> Long) {
    private var untilMs = 0L
    fun recordSuccess() { untilMs = nowMs() + 60_000L }
    fun remainingSeconds(): Int = ((untilMs - nowMs()).coerceAtLeast(0L).plus(999) / 1000).toInt()
    fun reset() { untilMs = 0L }
}
