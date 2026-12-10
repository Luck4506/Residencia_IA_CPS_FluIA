package com.fluia.fluiagent.usage

import java.time.Instant

/** Eventos mínimos para o cálculo; não guardamos classes, intents ou conteúdo pessoal. */
internal data class UsageObservation(val at: Instant, val packageName: String?, val kind: Kind) {
    enum class Kind { RESUMED, PAUSED, RESET }
}

internal data class ObservedEntries(val count: Int, val first: Instant)

/**
 * Heurística por sequência: conta a primeira retomada observada e retomadas após
 * outro pacote ou uma barreira (tela apagada, bloqueio ou reinício). Retomadas
 * consecutivas do mesmo pacote não contam de novo, mesmo com activities diferentes.
 * Não equivale a appLaunchCount nem reconstrói sessões: multijanela, lacunas e
 * retomadas anteriores ao início da janela podem causar diferenças.
 */
internal fun summarizeEntries(events: List<UsageObservation>, period: UsagePeriod): Map<String, ObservedEntries> {
    val result = mutableMapOf<String, ObservedEntries>()
    var previousPackage: String? = null
    events.asSequence().filter { it.at >= period.start && it.at < period.end }
        .sortedBy { it.at }.forEach { event ->
            if (event.kind == UsageObservation.Kind.RESET) {
                previousPackage = null
            } else if (event.kind == UsageObservation.Kind.RESUMED) {
                val pkg = event.packageName?.takeIf { it.isNotBlank() } ?: return@forEach
                if (pkg != previousPackage) {
                    val old = result[pkg]
                    result[pkg] = ObservedEntries((old?.count ?: 0) + 1, old?.first ?: event.at)
                }
                previousPackage = pkg
            }
        }
    return result
}

/**
 * Estima um único app em primeiro plano e recorta a duração em [start, end).
 * Eventos anteriores só reconstituem o app ativo na borda: não somam uso de ontem.
 * Sem retomada conhecida não inferimos uso. Lacunas e multijanela limitam a estimativa.
 */
internal fun summarizeDurations(events: List<UsageObservation>, period: UsagePeriod): Map<String, Long> {
    val totals = mutableMapOf<String, Long>()
    var active: String? = null
    var since = period.start
    fun close(at: Instant) {
        val end = minOf(at, period.end)
        val start = maxOf(since, period.start)
        active?.let { pkg ->
            if (end > start) totals[pkg] = (totals[pkg] ?: 0) + java.time.Duration.between(start, end).toMillis()
        }
        since = at
    }
    events.sortedBy { it.at }.takeWhile { it.at < period.end }.forEach { event ->
        when (event.kind) {
            UsageObservation.Kind.RESUMED -> {
                val pkg = event.packageName?.takeIf { it.isNotBlank() } ?: return@forEach
                close(event.at)
                active = pkg
            }
            UsageObservation.Kind.PAUSED -> if (event.packageName == active) {
                close(event.at)
                active = null
            }
            UsageObservation.Kind.RESET -> {
                close(event.at)
                active = null
            }
        }
    }
    close(period.end)
    return totals.filterValues { it > 0 }
}
