package com.fluia.fluiagent.localdemo

import com.fluia.fluiagent.profile.UserProfile
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.time.LocalTime
import com.fluia.fluiagent.localdemo.monitor.QuietHours

internal data class LocalDemoSettings(
    val target: String? = null,
    val limit: Int? = null,
    val study: Boolean = false,
    val quietStart: String = "",
    val quietEnd: String = "",
    val analyze: Boolean = false,
    val automatic: Boolean = false,
    val monitorInterval: Int = 15,
    val quietZone: String? = null,
    val action: Boolean = false,
    val checkins: Boolean = false,
    val personalize: Boolean = false,
    val shareCheckins: Boolean = false,
    val history: Boolean = false,
    val measuredHistory: Boolean = false,
    val usualBedtime: String = "",
    val declaredStudy: Set<String> = emptySet(),
    val declaredWork: Set<String> = emptySet(),
    val shareHistory: Boolean = false,
    val pielot: Boolean = false,
    val overload: Boolean = false,
    val gradual: Boolean = false,
) {
    // O Mac recebe somente escolhas necessárias ao parecer, sem nome ou texto livre.
    fun preferences(profile: UserProfile, includeContext: Boolean = analyze): JSONObject = JSONObject()
        .put("preservar_mensagens", "reachable" in profile.answers["availability"].orEmpty())
        .put("manter_apps", "apps" in profile.answers["availability"].orEmpty() ||
            profile.answers["essential_use"].orEmpty().any { it == "study" || it == "work" })
        .put("reducao_gradual", gradual)
        .put("questionario", if (includeContext) JSONObject()
            .put("prioridade", JSONArray(profile.answers["priority"].orEmpty()))
            .put("interrupcoes", JSONArray(profile.answers["interruption_period"].orEmpty()))
            .put("impulso", profile.answers["impulse_frequency"]?.singleOrNull() ?: JSONObject.NULL)
            .put("apoio", JSONArray(profile.answers["support_type"].orEmpty()))
        else JSONObject.NULL)

    fun quietHours(): QuietHours? = if (quietStart.isEmpty() || quietEnd.isEmpty()) null else QuietHours(
        LocalTime.parse(quietStart), LocalTime.parse(quietEnd),
        quietZone?.let(ZoneId::of) ?: ZoneId.systemDefault(),
    )

    fun payload(profile: UserProfile): JSONObject {
        val quiet = if (quietStart.isEmpty() && quietEnd.isEmpty()) JSONObject.NULL else JSONObject()
            .put("dias_da_semana", JSONArray((1..7).toList()))
            .put("inicio_local", quietStart).put("fim_local", quietEnd)
            .put("fuso", quietZone ?: ZoneId.systemDefault().id)

        return preferences(profile)
            .put("pacote", target ?: JSONObject.NULL)
            .put("limite", limit ?: JSONObject.NULL)
            .put("estudo", study)
            .put("silencio", quiet)
            .put("analisar", analyze)
            .put("monitor_automatico", automatic && analyze)
            .put("monitor_intervalo_min", monitorInterval)
            .put("acao", action && analyze)
            .put("checkins", checkins)
            .put("personalizar", personalize && checkins)
            .put("repassar_checkins", shareCheckins && personalize && checkins && action && analyze)
            .put("historico", history)
            .put("historico_medicoes", measuredHistory && history)
            .put("horario_habitual_dormir", usualBedtime.ifBlank { null } ?: JSONObject.NULL)
            .put("aplicativos_estudo_declarados", JSONArray(declaredStudy.sorted()))
            .put("aplicativos_de_trabalho", JSONArray(declaredWork.sorted()))
            .put("repassar_historico", shareHistory && history && action && analyze)
            .put("pielot", pielot && analyze)
            .put("sobrecarga", overload && analyze)
    }

    companion object {
        private fun packageSet(array: JSONArray?) =
            (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it) }.toSet()

        fun decode(json: JSONObject?) = if (json == null) LocalDemoSettings() else LocalDemoSettings(
            target = json.optString("pacote").takeUnless { it.isBlank() || it == "null" },
            limit = json.optInt("limite", -1).takeIf { it >= 0 },
            study = json.optBoolean("estudo"),
            quietStart = json.optJSONObject("silencio")?.optString("inicio_local").orEmpty(),
            quietEnd = json.optJSONObject("silencio")?.optString("fim_local").orEmpty(),
            analyze = json.optBoolean("analisar"),
            automatic = json.optBoolean("monitor_automatico"),
            monitorInterval = json.optInt("monitor_intervalo_min", 15),
            quietZone = json.optJSONObject("silencio")?.optString("fuso"),
            action = json.optBoolean("acao"),
            checkins = json.optBoolean("checkins"),
            personalize = json.optBoolean("personalizar"),
            shareCheckins = json.optBoolean("repassar_checkins"),
            history = json.optBoolean("historico"),
            measuredHistory = json.optBoolean("historico_medicoes"),
            usualBedtime = json.optString("horario_habitual_dormir").takeUnless { it == "null" }.orEmpty(),
            declaredStudy = packageSet(json.optJSONArray("aplicativos_estudo_declarados")),
            declaredWork = packageSet(json.optJSONArray("aplicativos_de_trabalho")),
            shareHistory = json.optBoolean("repassar_historico"),
            pielot = json.optBoolean("pielot"),
            overload = json.optBoolean("sobrecarga"),
            gradual = json.optBoolean("reducao_gradual"),
        )
    }
}
