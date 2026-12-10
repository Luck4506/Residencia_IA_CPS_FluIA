package com.fluia.fluiagent.usage

import org.json.JSONArray
import org.json.JSONObject

/**
 * Contrato JSON versionado, sem rede ou gravação. Usa o serializador do Android
 * para escapar aspas, quebras de linha e Unicode; não concatena valores manualmente.
 * Datas são ISO 8601 UTC; duração continua numérica em milissegundos.
 */
fun UsageResult.toJson(pretty: Boolean = true): String {
    val json = JSONObject().put("schemaVersion", 1)
    when (this) {
        UsageResult.AccessDenied -> json.put("status", "access_denied")
        is UsageResult.Failure -> json.put("status", "error").put("message", message)
        is UsageResult.Success -> {
            json.put("status", "success")
                .put("source", report.source.name)
                .put("requestedPeriod", JSONObject()
                    .put("start", report.requestedPeriod.start.toString())
                    .put("end", report.requestedPeriod.end.toString())
                    .put("endExclusive", true))
                .put("collectedAt", report.collectedAt.toString())
                .put("precision", if (report.source == UsageSource.SIMULATED) "simulated" else "android_events_estimated")
                .put("eventsStatus", report.eventsStatus.name)
                .put("eventsCoverage", "unknown")
                .put("openingCountMethod", "observed_package_transitions_v1")
                .put("filter", "foregroundTimeMs > 0")
                .put("warnings", JSONArray(listOf(
                    "Durações estimadas por eventos, recortadas ao período; lacunas e multijanela limitam a precisão.",
                    "Entradas observadas são uma heurística, não o contador de lançamentos do Android.",
                    "Eventos têm retenção limitada; primeira abertura observada não garante primeira abertura real.",
                    "null significa não observado ou indisponível, não zero. Último uso é a última retomada observada e pode anteceder o período.",
                )))
            val apps = JSONArray()
            report.apps.forEach { app ->
                apps.put(JSONObject()
                    .put("appName", app.appName)
                    .put("packageName", app.packageName)
                    .put("category", app.category ?: JSONObject.NULL)
                    .put("foregroundTimeMs", app.foregroundTimeMs)
                    .put("observedForegroundEntries", app.observedForegroundEntries ?: JSONObject.NULL)
                    .put("firstObservedOpeningAt", app.firstObservedOpeningAt?.toString() ?: JSONObject.NULL)
                    .put("lastTimeUsed", app.lastTimeUsed?.toString() ?: JSONObject.NULL))
            }
            json.put("apps", apps)
        }
    }
    return if (pretty) json.toString(2) else json.toString()
}

/** Mesma chamada local do repositório, agora com resposta em JSON para outras camadas. */
fun UsageRepository.queryUsageJson(period: UsagePeriod, pretty: Boolean = true): String =
    queryUsage(period).toJson(pretty)
