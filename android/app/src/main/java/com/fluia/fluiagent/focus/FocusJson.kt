package com.fluia.fluiagent.focus

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Nomes próximos aos JSONs do protótipo Python, com versão e unidades explícitas. */
fun FocusConfig.toJson(validationArmed: Boolean = false): JSONObject = JSONObject()
    .put("schemaVersion", 1).put("objetivo", objective)
    .put("duracao_minutos", durationMinutes).put("limite_distracao", distractionLimitMinutes)
    .put("apps_de_foco", JSONArray(allowedPackages.sorted()))
    .put("validacao_ativa", validationArmed)

fun configFromJson(json: JSONObject): FocusConfig {
    require(json.getInt("schemaVersion") == 1) { "Versão de configuração desconhecida." }
    val apps = json.getJSONArray("apps_de_foco")
    return FocusConfig(json.getString("objetivo"), json.getInt("duracao_minutos"),
        json.getInt("limite_distracao"), (0 until apps.length()).map { apps.getString(it) }.toSet())
}

fun validationArmedFromJson(json: JSONObject): Boolean =
    json.optBoolean("validacao_ativa", false)

fun FocusSession.toJson(): JSONObject = JSONObject()
    .put("schemaVersion", 1).put("sessao_id", id).put("configuracao", config.toJson())
    .put("inicio", Instant.ofEpochMilli(startMs).toString())
    .put("fim", Instant.ofEpochMilli(endMs).toString())
    .put("atualizado_em", Instant.ofEpochMilli(updatedMs).toString())
    .put("status", status).put("milissegundos_por_app", JSONObject(usageMs))
    .put("minutos_por_app", JSONObject(usageMs.mapValues { it.value / 60_000.0 }))
    .put("minutos_distraidos", outsideMs / 60_000.0).put("fora_do_foco_ms", outsideMs)
    .put("alertou", alerted).put("eventos_observados", eventCount).put("mensagem", message)
    .put("origem", "android_usage_events").put("precisao", "estimativa_por_eventos_cobertura_desconhecida")

fun sessionFromJson(json: JSONObject): FocusSession {
    require(json.getInt("schemaVersion") == 1)
    val usage = json.getJSONObject("milissegundos_por_app")
    return FocusSession(json.getString("sessao_id"), configFromJson(json.getJSONObject("configuracao")),
        Instant.parse(json.getString("inicio")).toEpochMilli(), Instant.parse(json.getString("fim")).toEpochMilli(),
        Instant.parse(json.getString("atualizado_em")).toEpochMilli(), json.getString("status"),
        usage.keys().asSequence().associateWith { usage.getLong(it) }, json.getLong("fora_do_foco_ms"),
        json.getBoolean("alertou"), json.getInt("eventos_observados"), json.getString("mensagem"))
}
