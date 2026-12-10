package com.fluia.fluiagent.localdemo

import android.content.Context
import android.os.SystemClock
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.focus.FocusEvent
import com.fluia.fluiagent.focus.FocusStore
import com.fluia.fluiagent.localdemo.monitor.MonitorReading
import com.fluia.fluiagent.localdemo.monitor.MONITOR_KIND
import com.fluia.fluiagent.localdemo.monitor.MONITOR_RECOMMENDATION
import com.fluia.fluiagent.localdemo.monitor.ObservedApp
import com.fluia.fluiagent.localdemo.monitor.OngoingUsage
import com.fluia.fluiagent.localdemo.monitor.UsageWindow
import com.fluia.fluiagent.localdemo.monitor.approvedLocalCard
import com.fluia.fluiagent.localdemo.monitor.continuesAfter
import com.fluia.fluiagent.localdemo.monitor.localAutomaticResponse
import com.fluia.fluiagent.recommendations.RemoteSuggestion
import com.fluia.fluiagent.profile.LocalProfileRepository
import com.fluia.fluiagent.profile.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

internal data class ScenarioState(
    val running: Boolean = false,
    val closed: Boolean = false,
    val lines: List<String> = emptyList(),
)

/** Cenários usam o cadastro local. Somente a entrada do monitor é fictícia. */
internal object LocalScenarios {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutable = MutableStateFlow(ScenarioState())
    private var task: Job? = null
    val state = mutable.asStateFlow()

    private fun profile(context: Context): UserProfile =
        LocalProfileRepository(context, "guest").read()?.takeIf { it.completed }
            ?: throw LocalDemoFailure("Conclua o cadastro deste FluIA para rodar cenários.")

    fun run(context: Context, name: String, packageName: String?) {
        check(BuildConfig.LOCAL_SCENARIOS)
        if (mutable.value.running) return
        val app = context.applicationContext
        LocalAdvice.dismissScenario(app)
        mutable.value = ScenarioState(running = true, lines = listOf("Preparando o resumo fictício…"))
        task = scope.launch {
            try {
                val client = LocalDemoClient(app)
                val id = withContext(Dispatchers.IO) { profile(app).id }
                val zone = ZoneId.systemDefault().id
                val entry = JSONObject().put("nome", name).put("fuso", zone)
                packageName?.let { entry.put("pacote", it) }
                if (name in setOf("foco", "pos_foco", "fim_durante")) {
                    val focus = FocusStore.get(app).state.value
                    val config = focus.config
                    if (!focus.configSaved || config.distractionLimitMinutes >= config.durationMinutes) {
                        throw LocalDemoFailure("Salve em Metas uma duração de foco maior que o limite de distração.")
                    }
                    entry.put("foco", JSONObject().put("duracao", config.durationMinutes)
                        .put("limite", config.distractionLimitMinutes))
                }
                val setup = withContext(Dispatchers.IO) { client.post("/local/cenarios/preparar", id, entry) }
                val path = setup.getString("rota")
                val payload = setup.getJSONObject("pedido")
                val description = setup.getString("descricao")
                val start = SystemClock.elapsedRealtime()
                val deadline = start + setup.getLong("validade_ms")
                mutable.value = mutable.value.copy(
                    closed = mutable.value.closed || setup.getBoolean("encerrado"),
                    lines = listOf(description, "Análise em curso no Mac…"),
                )
                val response = withContext(Dispatchers.IO) {
                    client.analyze(path, id, payload.put("cenario", true))
                }
                val kind = if (path == MONITOR_RECOMMENDATION) MONITOR_KIND else FOCUS_KIND
                val result = localAutomaticResponse(response, payload.getString("requestId"), scenario = true)
                val returnedAt = SystemClock.elapsedRealtime()
                val available = !mutable.value.closed && returnedAt < deadline
                val stillOngoing = if (kind == MONITOR_KIND) monitorContinues(payload, available)
                    else focusRemainsActive(payload, available)
                val card = result.approvedLocalCard(kind)
                val delivery = if (card != null && stillOngoing) {
                    val current = withContext(Dispatchers.IO) {
                        val registered = profile(app)
                        val configured = client.post("/local/estado", id, JSONObject().put("fuso", zone))
                        registered.takeIf { it.id == id } to
                            LocalDemoSettings.decode(configured.optJSONObject("configuracao"))
                    }
                    val (registered, settings) = current
                    val valid = !mutable.value.closed && SystemClock.elapsedRealtime() < deadline
                    val reason = when {
                        registered == null || !settings.analyze || !settings.action ||
                            (kind == MONITOR_KIND && !settings.automatic) -> "sem aviso · autorização alterada"
                        settings.quietHours()?.covers(Instant.now()) == true -> "sem aviso · silêncio ativo no aparelho"
                        else -> null
                    }
                    reason ?: deliverReviewedScenario(app, card, valid,
                        notify = "notifications" in registered?.answers?.get("notification_preference").orEmpty())
                } else deliverReviewedScenario(app, card, stillOngoing, notify = false)
                val elapsed = returnedAt - start
                mutable.value = ScenarioState(lines = listOf(description, "Resposta após $elapsed ms") +
                    report(response, delivery))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutable.value = ScenarioState(lines = listOf(
                    (error as? LocalDemoFailure)?.message ?: "O cenário não pôde ser concluído.",
                ))
            }
        }
    }

    fun endOccurrence() {
        if (mutable.value.running && !mutable.value.closed) {
            mutable.value = mutable.value.copy(
                closed = true,
                lines = mutable.value.lines + "Ocorrência encerrada. A análise pode terminar e gravar o desfecho.",
            )
        }
    }

    fun clear(context: Context) {
        task?.cancel()
        LocalAdvice.dismissScenario(context)
        mutable.value = ScenarioState()
    }

    fun reset(context: Context, onReset: () -> Unit) {
        check(BuildConfig.LOCAL_SCENARIOS)
        if (mutable.value.running) return
        val app = context.applicationContext
        mutable.value = ScenarioState(running = true, closed = true, lines = listOf("Limpando o histórico de cenários…"))
        task = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val id = profile(app).id
                    check(LocalDemoClient(app).post("/local/cenarios/reset", id).getBoolean("historico_limpo"))
                }
                LocalAdvice.dismissScenario(app)
                mutable.value = ScenarioState(lines = listOf("Histórico de cenários limpo."))
                onReset()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.value = ScenarioState(lines = listOf("Conecte ao servidor local para limpar as rodadas de cenários."))
            }
        }
    }

    private fun monitorContinues(payload: JSONObject, available: Boolean): Boolean {
        val windowEnd = OffsetDateTime.parse(payload.getString("observado_ate")).toInstant().toEpochMilli()
        val windowStart = OffsetDateTime.parse(payload.getString("observado_de")).toInstant().toEpochMilli()
        val apps = payload.getJSONArray("apps")
        val observed = (0 until apps.length()).map { index ->
            val app = apps.getJSONObject(index)
            ObservedApp(app.getString("pacote"), app.getLong("primeiro_plano_ms"),
                app.getLong("maior_continuo_ms"), app.getInt("trechos_observados"))
        }
        val activeIndex = (0 until apps.length()).firstOrNull { apps.getJSONObject(it).getBoolean("em_curso_no_fim") }
        val active = activeIndex?.let { OngoingUsage(observed[it].packageName, windowEnd - observed[it].longestContinuousMs) }
        val window = UsageWindow(windowStart, windowEnd, observed, active)
        val responseAt = SystemClock.elapsedRealtime()
        // A leitura de continuidade acompanha o relógio da fixture, longe do UsageStats.
        val afterReview = MonitorReading(responseAt + 1, active.takeIf { available })
        return window.continuesAfter(afterReview, responseAt)
    }

    private fun focusRemainsActive(payload: JSONObject, available: Boolean): Boolean {
        val observed = OffsetDateTime.parse(payload.getString("observado_ate")).toInstant().toEpochMilli()
        val distraction = FocusEvent(observed - payload.getLong("fora_do_foco_ms"), "teste.fluia.videos", FocusEvent.Kind.RESUME)
        return focusContinues(distraction, distraction.takeIf { available })
    }

    private fun report(response: JSONObject, delivery: String): List<String> {
        val detail = response.optJSONObject("diagnostico_teste") ?: JSONObject()
        val models = detail.optJSONObject("modelos") ?: JSONObject()
        val pielot = models.optJSONObject("pielot") ?: JSONObject()
        val overload = models.optJSONObject("sobrecarga") ?: JSONObject()
        val history = response.getJSONObject("historico")
        val profile = detail.optJSONObject("contexto_sintese")
        val contextLines = if (profile == null) emptyList() else buildList {
            val bedtime = profile.optString("horario_habitual_dormir").takeUnless { it.isBlank() || it == "null" }
            add("Horário habitual enviado · ${bedtime ?: "não informado"}")
            profile.optJSONObject("horarios")?.let {
                val start = OffsetDateTime.parse(it.getString("inicio_local")).toLocalTime()
                val end = OffsetDateTime.parse(it.getString("fim_local")).toLocalTime()
                val scope = if (it.getString("escopo") == "trecho_continuo_observado") "Trecho contínuo" else "Janela"
                add("$scope enviado · $start–$end · ${it.getString("fuso")}")
                if (it.has("referencia_habitual_local")) {
                    val relation = if (it.getBoolean("horario_habitual_no_intervalo")) "dentro" else "fora"
                    add("Referência habitual $relation do intervalo · ${it.optString("referencia_habitual_local")}")
                }
            }
            add("Apps da ocorrência declarados para estudo · ${displayArray(profile, "apps_estudo")}")
            add("Apps da ocorrência declarados para trabalho · ${displayArray(profile, "apps_trabalho")}")
            add("Prioridades enviadas · ${displayArray(profile, "prioridades")}")
            add("Preferências enviadas · ${displayArray(profile, "preferencias")}")
            val checkins = profile.optJSONObject("checkins")
            val summaries = checkins?.optJSONObject("indicadores_enviados")
            val indicators = summaries?.keys()?.asSequence()?.joinToString { name ->
                val value = summaries.getJSONObject(name)
                "$name ${value.getInt("ocorrencias")}/${value.getInt("dias_validos")} dias"
            }.orEmpty()
            add("Check-in no parecer · ${checkins?.optString("status").orEmpty()}" +
                if (indicators.isEmpty()) "" else " · $indicators")
        }
        val quiet = if (response.optBoolean("silencio_no_relogio_teste")) listOf(
            "Silêncio de notificações ativo no horário da ocorrência · análise dispensada",
        ) else emptyList()
        return listOf(
            "Relógio de teste · ${response.getString("observado_em")}",
            "Analista · ${detail.optString("analista")} · síntese Ollama ${detail.optString("sintese_ollama")}",
            "RAG do Analista · ${response.optString("busca_analista")} · ${detail.optInt("trechos_analista")} trechos",
            "Parecer · ${detail.optString("avaliacao_uso")} · ${response.getString("reason_code")}",
            if (detail.optBoolean("acao")) "Ação consultada · ${detail.optInt("trechos_acao")} trechos da sua RAG"
                else "Ação dispensada",
            if (detail.optBoolean("revisor")) "Revisão · ${detail.optString("revisao")} · ${detail.optString("codigo_revisao")}"
                else "Revisão dispensada",
            if (pielot.has("previsao_minutos")) "Pielot · ${pielot.getDouble("previsao_minutos")} min para ${pielot.getString("data_prevista")}"
                else "Pielot · ${pielot.optString("status")}",
            "Sobrecarga · ${overload.optString("classe_heuristica", overload.optString("status"))}",
            "Histórico · ${history.optInt("total")} rodadas · registro desta rodada ${if (history.getBoolean("registro_salvo")) "gravado" else "não gravado"}",
            "Dias anteriores enviados à síntese · ${detail.optInt("dias_historico_enviados_sintese")}",
            "Entrega · $delivery",
        ) + listOfNotNull(
            detail.optString("sintese_validada").takeUnless { it.isBlank() || it == "null" }
                ?.let { "Síntese do Analista · $it" },
            detail.optString("motivo_encaminhamento").takeUnless { it.isBlank() || it == "null" }
                ?.let { "Motivo do encaminhamento · $it" },
            overload.optString("motivo").takeUnless { it.isBlank() || it == "null" }
                ?.let { "Sobrecarga · $it" },
        ) + contextLines + quiet
    }

    private fun displayArray(data: JSONObject, field: String): String {
        val values = data.optJSONArray(field) ?: return "nenhum"
        return (0 until values.length()).joinToString { values.getString(it) }.ifBlank { "nenhum" }
    }
}

// A decisão do backend e a possibilidade de entregar agora são verificações independentes.
internal fun deliverReviewedScenario(
    context: Context, card: RemoteSuggestion?, stillOngoing: Boolean, notify: Boolean,
): String {
    check(BuildConfig.LOCAL_SCENARIOS)
    return when {
        !stillOngoing -> "sem aviso tardio · ocorrência encerrada ou sem continuidade"
        card == null -> "sem aviso · nenhuma orientação aprovada"
        !LocalAdvice.screenAvailable(context) -> "sem aviso · tela indisponível após a revisão"
        else -> LocalAdvice.publishScenario(context, card, notify)
    }
}
