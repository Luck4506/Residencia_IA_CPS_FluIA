package com.fluia.fluiagent.localdemo.monitor

import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.recommendations.RecommendationsResult
import com.fluia.fluiagent.recommendations.decodeRecommendationsResponse
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal const val MONITOR_RECOMMENDATION = "/recommendations/local/monitor"
internal const val FOCUS_RECOMMENDATION = "/recommendations/local/foco"
internal const val MONITOR_KIND = "resumo_uso_janela"

internal fun UsageWindow.payload(id: String, arm: MonitorArm) = JSONObject()
    .put("requestId", id)
    .put("consentimento_envio", true)
    .put("fuso", arm.zone.id)
    .put("observado_de", Instant.ofEpochMilli(since).toString())
    .put("observado_ate", Instant.ofEpochMilli(until).toString())
    .put("cobertura", "desconhecida")
    .put("apps", JSONArray(apps.map { app ->
        JSONObject().put("pacote", app.packageName)
            .put("primeiro_plano_ms", app.foregroundMs)
            .put("maior_continuo_ms", app.longestContinuousMs)
            .put("trechos_observados", app.stretches)
            .put("em_curso_no_fim", ongoing?.packageName == app.packageName)
    }))
    .put("fonte", "ANDROID_USAGE_EVENTS")
    .put("precisao", "android_events_estimated")
    .put("modo_teste", BuildConfig.LOCAL_MONITOR_CHECK)

internal fun localAutomaticResponse(response: JSONObject, id: String, scenario: Boolean = false): RecommendationsResult {
    val result = decodeRecommendationsResponse(response)
    require(!scenario || BuildConfig.LOCAL_SCENARIOS)
    require(result.requestId == id && response.getBoolean("simulado") == scenario)
    require(response.optBoolean("cenario") == scenario)
    require(response.getBoolean("teste_monitor") == BuildConfig.LOCAL_MONITOR_CHECK)
    return result
}

internal fun RecommendationsResult.approvedLocalCard(kind: String) =
    suggestions.singleOrNull()?.takeIf {
        status == "ok" && reasonCode == "aprovada" && it.id == requestId && it.kind == kind &&
            it.origin == "android_local" && it.body.isNotBlank() && it.chunkIds.size == 1 &&
            it.proposedTool == null && it.applyConfig == null && it.actionTarget == null
    }
