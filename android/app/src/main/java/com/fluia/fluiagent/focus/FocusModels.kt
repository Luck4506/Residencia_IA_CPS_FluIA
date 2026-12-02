package com.fluia.fluiagent.focus

/** Configuração editável. Pacotes, e não rótulos traduzidos, identificam os apps. */
data class FocusConfig(
    val objective: String = "Estudar Python",
    val durationMinutes: Int = 50,
    val distractionLimitMinutes: Int = 5,
    val allowedPackages: Set<String> = setOf(
        "com.google.android.apps.docs.editors.docs", // Google Docs
        "com.google.android.apps.docs", // Google Drive
        "ru.iiec.pydroid3", // Pydroid 3; sugestão, não pressupõe instalação
    ),
) {
    init {
        require(objective.isNotBlank() && objective.length <= 200) { "Informe um objetivo de até 200 caracteres." }
        require(durationMinutes in 1..240) { "Duração: de 1 a 240 minutos." }
        require(distractionLimitMinutes in 0..durationMinutes) { "O limite deve estar entre zero e a duração da sessão." }
        require(allowedPackages.size in 1..100 && allowedPackages.all {
            it.length <= 200 && it.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))
        }) { "Informe de 1 a 100 nomes de pacote válidos, um por linha." }
    }
}

/** Um único relatório local é mantido. A próxima sessão substitui o anterior. */
data class FocusSession(
    val id: String,
    val config: FocusConfig,
    val startMs: Long,
    val endMs: Long,
    val updatedMs: Long = startMs,
    val status: String = "ativo",
    val usageMs: Map<String, Long> = emptyMap(),
    val outsideMs: Long = 0,
    val alerted: Boolean = false,
    val eventCount: Int = 0,
    val message: String = "Aguardando eventos do Android.",
)

data class FocusState(
    val config: FocusConfig = FocusConfig(),
    val session: FocusSession? = null,
    val error: String? = null,
    val configSaved: Boolean = false,
    /** Só true após a pessoa salvar/ativar objetivo, tempo e apps em Metas. */
    val validationArmed: Boolean = false,
)

/** Recorte mínimo de um evento. Classes de activity não são persistidas. */
data class FocusEvent(val atMs: Long, val packageName: String?, val kind: Kind) {
    enum class Kind { RESUME, PAUSE, RESET }
}

/**
 * Estimativa de um único app em primeiro plano, limitada à sessão [início, fim).
 * Recalcular toda a janela evita somar duas vezes eventos nas consultas sucessivas.
 * Antes da primeira retomada observada não inferimos qual app estava em uso.
 * Multijanela e eventos ausentes limitam a precisão: isto não mede atenção.
 */
fun sessionUsage(events: List<FocusEvent>, start: Long, end: Long): Map<String, Long> {
    require(end >= start)
    val result = mutableMapOf<String, Long>()
    var active: String? = null
    var since = start
    fun close(at: Long) {
        active?.let { result[it] = (result[it] ?: 0) + (at - since).coerceAtLeast(0) }
        since = at
    }
    events.filter { it.atMs in start until end }.sortedBy { it.atMs }.forEach { event ->
        when (event.kind) {
            FocusEvent.Kind.RESUME -> {
                close(event.atMs)
                active = event.packageName
            }
            FocusEvent.Kind.PAUSE -> if (active == event.packageName) {
                close(event.atMs)
                active = null
            }
            FocusEvent.Kind.RESET -> {
                close(event.atMs)
                active = null
            }
        }
    }
    close(end)
    return result.filterValues { it > 0 }
}

fun outsideFocusMs(usage: Map<String, Long>, allowed: Set<String>, neutral: Set<String>): Long =
    usage.filterKeys { it !in allowed && it !in neutral }.values.sum()

// Mantém a regra do monitor Python: alerta somente ao ultrapassar o limite.
fun exceededLimit(outsideMs: Long, config: FocusConfig): Boolean =
    outsideMs > config.distractionLimitMinutes * 60_000L
