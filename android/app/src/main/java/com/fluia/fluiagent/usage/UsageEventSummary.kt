package com.fluia.fluiagent.usage

import java.time.Instant

/** Eventos mínimos para o cálculo; não guardamos classes, intents ou conteúdo pessoal. */
internal data class UsageObservation(val at: Instant, val packageName: String?, val kind: Kind) {
    enum class Kind { RESUMED, RESET }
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
            } else {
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
