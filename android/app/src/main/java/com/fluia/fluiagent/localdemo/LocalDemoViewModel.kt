package com.fluia.fluiagent.localdemo

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.localdemo.monitor.LocalMonitor
import com.fluia.fluiagent.profile.LocalProfileRepository
import com.fluia.fluiagent.profile.UserProfile
import com.fluia.fluiagent.recommendations.RemoteSuggestion
import com.fluia.fluiagent.recommendations.decodeRecommendationsResponse
import com.fluia.fluiagent.usage.AndroidUsageRepository
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import com.fluia.fluiagent.usage.UsagePeriod
import com.fluia.fluiagent.usage.UsagePeriodPreset
import com.fluia.fluiagent.usage.UsageResult
import com.fluia.fluiagent.usage.UsageSource
import com.fluia.fluiagent.usage.toJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

class LocalDemoViewModel(application: Application) : AndroidViewModel(application) {
    private val client = LocalDemoClient(application)
    private val profiles = LocalProfileRepository(application, "guest")
    private val usage = AndroidUsageRepository(application)
    private val access = UsageAccessChecker(application)

    private var profile by mutableStateOf<UserProfile?>(null)
    private var snapshot by mutableStateOf<JSONObject?>(null)
    val profileComplete get() = profile?.completed == true
    val connected get() = snapshot != null
    internal val settings get() = LocalDemoSettings.decode(snapshot?.optJSONObject("configuracao"))
    internal val measurements get() = snapshot?.optJSONArray("medicoes") ?: JSONArray()
    internal val scenarioHistory get() = snapshot?.optJSONArray("historico_cenarios") ?: JSONArray()
    internal val history get() = snapshot?.optJSONArray("historico") ?: JSONArray()
    internal val checkins get() = snapshot?.optJSONArray("checkins") ?: JSONArray()
    internal val pattern get() = snapshot?.optJSONObject("padrao")
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var signals by mutableStateOf<JSONObject?>(null)
        private set
    var suggestion by mutableStateOf<RemoteSuggestion?>(null)
        private set

    fun refresh() = execute(clearMessage = false) {
        val saved = withContext(Dispatchers.IO) { profiles.read()?.takeIf { it.completed } }
        if (saved != profile) {
            if (BuildConfig.LOCAL_SCENARIOS) LocalAdvice.dismissScenario(getApplication())
            LocalAdvice.configure(getApplication(), null, null)
            snapshot = null
            suggestion = null
        }
        profile = saved
        if (saved != null) {
            val state = readState(saved.id)
            val configured = state.optJSONObject("configuracao")
            if (configured != null) {
                val preferences = LocalDemoSettings.decode(configured).preferences(saved)
                if (listOf("preservar_mensagens", "manter_apps").any {
                        preferences.getBoolean(it) != configured.optBoolean(it)
                    } || (preferences.optJSONObject("questionario")?.let {
                        val stored = configured.optJSONObject("questionario")
                        it.keys().asSequence().any { key ->
                            it.opt(key)?.toString() != stored?.opt(key)?.toString()
                        }
                    } == true)
                ) {
                    withContext(Dispatchers.IO) { client.post("/local/preferencias", saved.id, preferences) }
                    snapshot = readState(saved.id)
                } else snapshot = state
            } else snapshot = state
        }
        LocalAdvice.configure(getApplication(), saved, settings)
    }

    internal fun saveSettings(value: LocalDemoSettings) = execute {
        val saved = readCompletedProfile()
        if (value != settings) {
            if (BuildConfig.LOCAL_SCENARIOS) LocalAdvice.dismissScenario(getApplication())
            LocalMonitor.stop(getApplication(), "Preferências alteradas. Inicie o monitor novamente se desejar.")
            LocalAdvice.configure(getApplication(), null, null)
            if (!value.pielot || !value.analyze) SignalInputs.clear(getApplication())
        }
        withContext(Dispatchers.IO) { client.post("/local/configuracao", saved.id, value.payload(saved)) }
        suggestion = null
        signals = null
        snapshot = readState(saved.id)
        LocalAdvice.configure(getApplication(), saved, settings)
        status = "Preferências salvas."
    }

    internal fun saveCheckin(answers: JSONObject) = execute {
        val saved = readCompletedProfile()
        withContext(Dispatchers.IO) {
            client.post("/local/checkin", saved.id, JSONObject()
                .put("fuso", ZoneId.systemDefault().id).put("respostas", answers))
        }
        snapshot = readState(saved.id)
        status = "Check-in de hoje salvo."
    }

    internal fun startMonitor() {
        val id = profile?.takeIf { it.completed }?.id ?: return
        if (BuildConfig.LOCAL_DEMO && connected && settings.analyze && settings.automatic && !busy) {
            LocalMonitor.start(getApplication(), id, settings.quietHours(), settings.monitorInterval)
        }
    }

    internal suspend fun deleteProfile(id: String) {
        withContext(Dispatchers.Main.immediate) {
            LocalMonitor.stop(getApplication())
            LocalAdvice.configure(getApplication(), null, null)
            SignalInputs.clear(getApplication())
            if (BuildConfig.LOCAL_SCENARIOS) LocalScenarios.clear(getApplication())
        }
        if (client.paired()) client.post("/local/perfil/excluir", id)
    }

    fun dismissSuggestion() { suggestion = null }

    fun analyze(study: Boolean) = execute {
        suggestion = null
        signals = null
        val saved = readCompletedProfile()
        val config = settings
        val target = config.target ?: throw LocalDemoFailure("Escolha um aplicativo em Metas.")
        if (!config.analyze) throw LocalDemoFailure("Autorize a análise do uso em Privacidade.")
        val zone = ZoneId.systemDefault()
        val now = Instant.now().truncatedTo(ChronoUnit.MILLIS)
        val period = if (study) UsagePeriod(now.minus(30, ChronoUnit.MINUTES), now)
        else UsagePeriodPreset.TODAY.resolve(now, zone) ?: throw LocalDemoFailure("Ainda não há uma janela de hoje.")
        val requestId = UUID.randomUUID().toString()
        val response = withContext(Dispatchers.IO) {
            val measured = usage.queryUsage(period)
            val report = when (measured) {
                UsageResult.AccessDenied -> throw LocalDemoFailure("Autorize o acesso ao uso nos ajustes do Android.")
                is UsageResult.Failure -> UsageResult.Failure("Coleta indisponível no Android.")
                is UsageResult.Success -> {
                    check(measured.report.source == UsageSource.ANDROID_USAGE_STATS)
                    // O analista recebe apenas o app escolhido e os campos que usa.
                    val apps = measured.report.apps.filter { it.packageName == target }.map {
                        it.copy(category = null, lastTimeUsed = null)
                    }
                    UsageResult.Success(measured.report.copy(apps = apps))
                }
            }
            if (access.checkAccess() != UsageAccessStatus.GRANTED) {
                throw LocalDemoFailure("O acesso ao uso está indisponível no Android.")
            }
            client.post("/recommendations/local", saved.id, JSONObject()
                .put("requestId", requestId)
                .put("consentimento_envio", true)
                .put("solicitado_em", now.toString())
                .put("fuso", zone.id)
                .put("tipo", if (study) "interrupcoes_estudo" else "limite_diario_app")
                .put("uso", JSONObject(report.toJson(pretty = false))))
        }
        val result = decodeRecommendationsResponse(response)
        check(result.requestId == requestId && !response.getBoolean("simulado"))
        if (access.checkAccess() != UsageAccessStatus.GRANTED) {
            throw LocalDemoFailure("A autorização de uso mudou durante a análise.")
        }
        suggestion = result.suggestions.singleOrNull().takeIf { result.status == "ok" }
        signals = response.optJSONObject("sinais")
        status = when (result.reasonCode) {
            "aprovada" -> "Orientação revisada."
            "recusada" -> "A revisão não aprovou uma orientação."
            "falha_na_sintese", "avaliar_proposta", "falha_historico_monitor" ->
                if (result.status == "error") "O servidor não concluiu a análise ou a revisão."
                else "A Ação não encontrou uma orientação sustentada para esta ocorrência."
            "bloqueado_por_consentimento" -> "A consulta à Ação está desativada em Privacidade."
            "bloqueado_por_limitacao_do_usuario" -> "O horário de silêncio está ativo."
            "agregado_inconclusivo" -> "O total agregado do Android não confirma excesso no dia da meta."
            "sem_dados", "falha", "indisponivel" -> "Coleta insuficiente ou indisponível para esta análise."
            "parecer_sem_indicacao_para_acao" -> "O parecer não indicou intervenção para esta ocorrência."
            else -> "A análise terminou sem orientação aprovada."
        }
        snapshot = readState(saved.id)
    }

    private suspend fun readCompletedProfile(): UserProfile =
        withContext(Dispatchers.IO) { profiles.read()?.takeIf { it.completed } }
            ?: throw LocalDemoFailure("Conclua o perfil inicial para continuar.")

    private suspend fun readState(id: String): JSONObject = withContext(Dispatchers.IO) {
        client.post("/local/estado", id, JSONObject().put("fuso", ZoneId.systemDefault().id))
    }

    private fun execute(clearMessage: Boolean = true, task: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        if (clearMessage) status = null
        viewModelScope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: LocalDemoFailure) {
                error = failure.message
            } catch (_: Exception) {
                error = "Não foi possível acessar o servidor local. Confira o pareamento e tente novamente."
            } finally {
                busy = false
            }
        }
    }
}
