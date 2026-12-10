package com.fluia.fluiagent.recommendations

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.chat.ChatHttpException
import com.fluia.fluiagent.chat.ChatNetworkException
import com.fluia.fluiagent.chat.ChatRateLimitException
import com.fluia.fluiagent.chat.ChatServiceVersionException
import com.fluia.fluiagent.chat.ChatUnauthorizedException
import com.fluia.fluiagent.chat.canSendBearerHeader
import com.fluia.fluiagent.chat.requireChatProtocol
import com.fluia.fluiagent.goals.DailyGoal
import com.fluia.fluiagent.profile.LocalOnboardingUsageRepository
import com.fluia.fluiagent.profile.LocalProfileRepository
import com.fluia.fluiagent.profile.OnboardingUsageStatus
import com.fluia.fluiagent.profile.UserProfile
import com.fluia.fluiagent.profile.profileStorageKey
import com.fluia.fluiagent.tools.AndroidToolActions
import com.fluia.fluiagent.ui.SuggestionActionTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException

data class ApplyConfig(
    val type: String,
    val minutes: Int? = null,
    val objective: String? = null,
    val active: Boolean? = null,
)

data class ProposedTool(
    val name: String,
    val parameters: Map<String, String>,
)

/** Card remoto dos agentes; distinto da dica local hardcoded. */
data class RemoteSuggestion(
    val id: String,
    val title: String,
    val body: String,
    val motivo: String,
    val refs: List<String>,
    val chunkIds: List<String>,
    val origin: String,
    val actionTarget: SuggestionActionTarget? = null,
    val proposedTool: ProposedTool? = null,
    val applyConfig: ApplyConfig? = null,
    val kind: String? = null,
    val dismissed: Boolean = false,
)

data class RecommendationsResult(
    val requestId: String,
    val status: String,
    val reasonCode: String?,
    val suggestions: List<RemoteSuggestion>,
)

/** Também corrige cards já salvos pela versão que confundia configurar alertas com enviá-los. */
internal fun RemoteSuggestion.configuresNotifications(): Boolean =
    actionTarget == SuggestionActionTarget.NOTIFICATION_SETTINGS ||
        chunkIds.any { it.trim().uppercase() in setOf("CHUNK 03", "CHUNK 3", "03", "3") }

internal fun recommendationsUrl(chatUrl: String, path: String): String {
    val trimmed = chatUrl.trim().trimEnd('/')
    val base = when {
        trimmed.endsWith("/chat") -> trimmed.removeSuffix("/chat")
        else -> trimmed
    }
    return "$base$path"
}

object RemoteSuggestionJson {
    fun encodeList(items: List<RemoteSuggestion>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("body", item.body)
                    .put("motivo", item.motivo)
                    .put("refs", JSONArray(item.refs))
                    .put("chunkIds", JSONArray(item.chunkIds))
                    .put("origin", item.origin)
                    .put("actionTarget", item.actionTarget?.name)
                    .put("kind", item.kind)
                    .put("dismissed", item.dismissed)
                    .put(
                        "proposedTool",
                        item.proposedTool?.let { tool ->
                            JSONObject().put("name", tool.name)
                                .put("parameters", JSONObject(tool.parameters))
                        },
                    )
                    .put(
                        "applyConfig",
                        item.applyConfig?.let { cfg ->
                            JSONObject()
                                .put("type", cfg.type)
                                .put("minutes", cfg.minutes)
                                .put("objective", cfg.objective)
                                .put("active", cfg.active)
                        },
                    ),
            )
        }
        return JSONObject().put("schemaVersion", 1).put("items", array).toString()
    }

    fun decodeList(text: String): List<RemoteSuggestion> {
        val root = JSONObject(text)
        require(root.getInt("schemaVersion") == 1)
        val items = root.getJSONArray("items")
        return buildList {
            for (i in 0 until items.length()) {
                val json = items.getJSONObject(i)
                val target = json.optString("actionTarget").takeIf { it.isNotBlank() }
                    ?.let { runCatching { SuggestionActionTarget.valueOf(it) }.getOrNull() }
                val toolJson = json.optJSONObject("proposedTool")
                val cfgJson = json.optJSONObject("applyConfig")
                add(
                    RemoteSuggestion(
                        id = json.getString("id"),
                        title = json.getString("title"),
                        body = json.getString("body"),
                        motivo = json.optString("motivo"),
                        refs = jsonArrayStrings(json.optJSONArray("refs")),
                        chunkIds = jsonArrayStrings(json.optJSONArray("chunkIds")),
                        origin = json.getString("origin"),
                        actionTarget = target,
                        proposedTool = toolJson?.let { tool ->
                            val params = tool.optJSONObject("parameters") ?: JSONObject()
                            ProposedTool(
                                tool.getString("name"),
                                params.keys().asSequence().associateWith { params.getString(it) },
                            )
                        },
                        applyConfig = cfgJson?.let { cfg ->
                            ApplyConfig(
                                type = cfg.getString("type"),
                                minutes = if (cfg.has("minutes") && !cfg.isNull("minutes")) cfg.getInt("minutes") else null,
                                objective = cfg.optString("objective").takeIf { it.isNotBlank() },
                                active = if (cfg.has("active") && !cfg.isNull("active")) cfg.getBoolean("active") else null,
                            )
                        },
                        kind = json.optString("kind").takeIf { it.isNotBlank() },
                        dismissed = json.optBoolean("dismissed", false),
                    ),
                )
            }
        }
    }

    private fun jsonArrayStrings(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).map { array.getString(it) }
    }
}

class LocalRemoteSuggestionStore(context: Context, scope: String) {
    companion object {
        private val lock = Any()
        val changes = kotlinx.coroutines.flow.MutableStateFlow(0L)
    }

    fun merge(incoming: List<RemoteSuggestion>): List<RemoteSuggestion> = synchronized(lock) {
        val current = read()
        val dismissed = current.filter { it.dismissed }.map { it.id }.toSet()
        val merged = (incoming.filter { it.id !in dismissed } + current).distinctBy { it.id }.take(30)
        save(merged)
        merged
    }

    fun dismiss(id: String) = synchronized(lock) {
        save(read().map { if (it.id == id) it.copy(dismissed = true) else it })
    }

    private val file = AtomicFile(
        File(context.noBackupFilesDir, "remote_suggestions/${profileStorageKey(scope)}.json"),
    )

    fun read(): List<RemoteSuggestion> = synchronized(lock) {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return emptyList()
        return file.openRead().use { RemoteSuggestionJson.decodeList(it.readBytes().toString(Charsets.UTF_8)) }
    }

    fun save(items: List<RemoteSuggestion>) = synchronized(lock) {
        check(file.baseFile.parentFile!!.isDirectory || file.baseFile.parentFile!!.mkdirs())
        val output = file.startWrite()
        try {
            output.write(RemoteSuggestionJson.encodeList(items).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
            changes.value += 1
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }
}

class RecommendationsRepository(
    private val chatUrl: String = BuildConfig.CHAT_URL,
    private val tokenProvider: () -> String? = { null },
) {
    fun requestInitial(payload: JSONObject, bearer: String? = tokenProvider()): RecommendationsResult =
        post(recommendationsUrl(chatUrl, "/recommendations/initial"), payload, bearer)

    fun requestSession(payload: JSONObject, bearer: String? = tokenProvider()): RecommendationsResult =
        post(recommendationsUrl(chatUrl, "/recommendations/session"), payload, bearer)

    private fun post(url: String, payload: JSONObject, bearer: String?): RecommendationsResult {
        val rawToken = bearer?.trim().orEmpty()
        if (rawToken.isNotEmpty()) {
            require(rawToken.none { it == '\r' || it == '\n' })
            check(canSendBearerHeader(url)) { "Transporte inseguro para credencial Bearer." }
        }
        val remoteHttps = url.startsWith("https://")
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = if (remoteHttps) 30_000 else 5_000
            connection.readTimeout = if (remoteHttps) 120_000 else 120_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (rawToken.isNotEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer $rawToken")
            }
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            when (val status = connection.responseCode) {
                200 -> Unit
                401 -> throw ChatUnauthorizedException()
                429 -> throw ChatRateLimitException()
                else -> {
                    val errBody = runCatching {
                        (connection.errorStream ?: connection.inputStream)
                            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    }.getOrDefault("")
                    val reason = runCatching {
                        JSONObject(errBody).optString("reason_code").takeIf { it.isNotBlank() }
                    }.getOrNull()
                    throw ChatHttpException(status, reason.orEmpty())
                }
            }
            val json = JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            return decodeRecommendationsResponse(json)
        } catch (known: ChatUnauthorizedException) {
            throw known
        } catch (known: ChatRateLimitException) {
            throw known
        } catch (known: ChatHttpException) {
            throw known
        } catch (known: ChatServiceVersionException) {
            throw known
        } catch (_: SocketTimeoutException) {
            throw ChatNetworkException("timeout")
        } catch (_: SSLException) {
            throw ChatNetworkException("ssl")
        } catch (_: UnknownHostException) {
            throw ChatNetworkException("dns")
        } catch (_: IOException) {
            throw ChatNetworkException("io")
        } finally {
            connection.disconnect()
        }
    }
}

internal fun decodeRecommendationsResponse(json: JSONObject): RecommendationsResult {
    requireChatProtocol(json)
    val suggestionsJson = json.optJSONArray("suggestions") ?: JSONArray()
    val suggestions = buildList {
        for (i in 0 until suggestionsJson.length()) {
            val item = suggestionsJson.getJSONObject(i)
            val encoded = JSONObject().put("schemaVersion", 1)
                .put("items", JSONArray().put(item.put("dismissed", false)))
            addAll(RemoteSuggestionJson.decodeList(encoded.toString()))
        }
    }
    return RecommendationsResult(
        requestId = json.getString("requestId"),
        status = json.getString("status"),
        reasonCode = json.optString("reason_code").takeIf { it.isNotBlank() && it != "null" },
        suggestions = suggestions,
    )
}

fun buildInitialRecommendationsPayload(
    profile: UserProfile,
    usageStatus: OnboardingUsageStatus?,
    usageId: String?,
    zoneId: String?,
    requestedStart: String?,
    requestedEnd: String?,
    collectedAt: String?,
    appsSummary: List<Triple<String, String, Long>>,
    consent: Boolean,
): JSONObject {
    val answers = JSONObject()
    profile.answers.forEach { (key, value) -> answers.put(key, JSONArray(value)) }
    val body = JSONObject()
        .put("requestId", UUID.randomUUID().toString())
        .put("remoteAnalysisConsent", consent)
        .put(
            "profile",
            JSONObject()
                .put("id", profile.id)
                .put("schemaVersion", 2)
                .put("questionnaireVersion", 2)
                .put("completed", profile.completed)
                .put("answers", answers),
        )
    if (usageStatus != null && usageId != null && zoneId != null) {
        val usage = JSONObject()
            .put("id", usageId)
            .put("status", usageStatus.name)
            .put("zoneId", zoneId)
        requestedStart?.let { usage.put("requestedStart", it) }
        requestedEnd?.let { usage.put("requestedEnd", it) }
        collectedAt?.let { usage.put("collectedAt", it) }
        if (appsSummary.isNotEmpty()) {
            val apps = JSONArray()
            appsSummary.take(30).forEach { (pkg, name, ms) ->
                apps.put(
                    JSONObject()
                        .put("packageName", pkg)
                        .put("appName", name)
                        .put("foregroundTimeMs", ms),
                )
            }
            usage.put("summary", JSONObject().put("apps", apps))
        }
        body.put("usageSnapshot", usage)
    }
    return body
}

fun parseUsageAppsFromSnapshotJson(resultJson: String?): List<Triple<String, String, Long>> {
    if (resultJson.isNullOrBlank()) return emptyList()
    val root = JSONObject(resultJson)
    if (root.optString("status") != "success") return emptyList()
    val apps = root.optJSONArray("apps") ?: return emptyList()
    return buildList {
        for (i in 0 until minOf(apps.length(), 30)) {
            val app = apps.getJSONObject(i)
            add(
                Triple(
                    app.getString("packageName"),
                    app.getString("appName"),
                    app.getLong("foregroundTimeMs"),
                ),
            )
        }
    }
}

class RecommendationsViewModel(
    application: Application,
    private val tokenProvider: () -> String?,
    private val identityScope: () -> String?,
    private val repository: RecommendationsRepository = RecommendationsRepository(tokenProvider = tokenProvider),
) : AndroidViewModel(application) {
    var suggestions by mutableStateOf<List<RemoteSuggestion>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    var consentGranted by mutableStateOf(false)
        private set
    var pendingApply by mutableStateOf<RemoteSuggestion?>(null)
        private set

    init {
        viewModelScope.launch {
            LocalRemoteSuggestionStore.changes.collect {
                val current = scope ?: return@collect
                val version = generation
                val loaded = withContext(Dispatchers.IO) {
                    runCatching { LocalRemoteSuggestionStore(getApplication(), current).read() }.getOrDefault(emptyList())
                }
                if (scope == current && generation == version) suggestions = loaded
            }
        }
    }

    private var scope: String? = null
    private var generation = 0L
    var cooldownSeconds by mutableStateOf(0)
        private set
    private val cooldown = SuggestionCooldown { android.os.SystemClock.elapsedRealtime() }
    private var cooldownJob: Job? = null

    /** Só uma sugestão recebida e salva inicia o intervalo; falha permite tentativa manual. */
    private fun startSuccessCooldown() {
        cooldown.recordSuccess()
        cooldownSeconds = cooldown.remainingSeconds()
        cooldownJob?.cancel()
        cooldownJob = viewModelScope.launch {
            while (cooldownSeconds > 0) {
                delay(250)
                cooldownSeconds = cooldown.remainingSeconds()
            }
        }
    }
    private var requestJob: Job? = null
    private var scopeLoadJob: Job? = null
    private val sessionAttempts = SessionRecommendationAttempts()

    // Cancelar uma coroutine não recolhe dados já enviados. A geração impede aceitar
    // a resposta antiga, e o bearer capturado impede enviar com outra conta.
    private fun invalidateRequests() {
        generation++
        requestJob?.cancel()
        scopeLoadJob?.cancel()
        busy = false
        pendingApply = null
        error = null
        statusMessage = null
    }

    private fun isCurrent(expectedScope: String, expectedGeneration: Long): Boolean =
        generation == expectedGeneration && scope == expectedScope &&
            identityScope() == expectedScope && consentGranted
    /** Evita spam automático ao reabrir Início; resetado quando o escopo muda. */
    private var autoInitialRequestedFor: String? = null
    fun bindScope(scope: String) {
        if (this.scope == scope) return
        invalidateRequests()
        this.scope = scope
        suggestions = emptyList()
        consentGranted = false
        sessionAttempts.reset()
        cooldownJob?.cancel()
        cooldown.reset()
        cooldownSeconds = 0
        autoInitialRequestedFor = null
        val loadGeneration = generation
        scopeLoadJob = viewModelScope.launch {
            val prefs = getApplication<Application>()
                .getSharedPreferences("fluia_recommendations", Context.MODE_PRIVATE)
            val storedConsent = prefs.getBoolean("consent_$scope", false)
            val loaded = withContext(Dispatchers.IO) {
                runCatching { LocalRemoteSuggestionStore(getApplication(), scope).read() }.getOrDefault(emptyList())
            }
            if (generation == loadGeneration && this@RecommendationsViewModel.scope == scope) {
                suggestions = loaded
                consentGranted = storedConsent
            }
        }
    }

    fun setConsent(granted: Boolean) {
        val current = scope ?: return
        consentGranted = granted
        getApplication<Application>()
            .getSharedPreferences("fluia_recommendations", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("consent_$current", granted)
            .putLong("consent_revision_$current", getApplication<Application>()
                .getSharedPreferences("fluia_recommendations", Context.MODE_PRIVATE)
                .getLong("consent_revision_$current", 0) + 1)
            .apply()
        if (!granted) {
            invalidateRequests()
            sessionAttempts.reset()
            autoInitialRequestedFor = null
        }
    }

    /**
     * Pedido inicial ao abrir Início: uma vez por escopo enquanto houver consentimento e login.
     * O botão "Pedir sugestão" continua disponível para um novo pedido manual.
     */
    fun maybeAutoRequestInitial(profileScope: String, signedIn: Boolean) {
        if (!signedIn || !consentGranted) return
        if (autoInitialRequestedFor == profileScope) return
        if (suggestions.any { !it.dismissed && it.origin == "agents" }) {
            autoInitialRequestedFor = profileScope
            return
        }
        requestInitialIfPossible(profileScope, signedIn, userInitiated = false)
    }

    fun requestInitialIfPossible(
        profileScope: String,
        signedIn: Boolean,
        userInitiated: Boolean = true,
    ) {
        if (!signedIn) {
            // Sem Firebase: não chama o Railway (evita misturar com reason_code do servidor).
            if (userInitiated) {
                statusMessage =
                    "Entre com uma conta para pedir uma sugestão. No modo convidado a análise remota fica indisponível."
            }
            return
        }
        if (!consentGranted) {
            if (userInitiated) {
                statusMessage = "Autorize o envio remoto em Permissões antes de pedir uma sugestão."
            }
            return
        }
        if (busy || scope != profileScope || identityScope() != profileScope) return
        if (cooldown.remainingSeconds() > 0) {
            if (userInitiated) statusMessage = "Aguarde ${cooldown.remainingSeconds()}s para pedir outra sugestão."
            return
        }
        val requestGeneration = generation
        autoInitialRequestedFor = profileScope
        busy = true
        error = null
        statusMessage = if (userInitiated) null else "Buscando sugestão…"
        requestJob = viewModelScope.launch {
            try {
                // Firebase pode renovar o token pela rede: nunca bloquear a thread da UI.
                val bearer = withContext(Dispatchers.IO) { tokenProvider() }
                if (!isCurrent(profileScope, requestGeneration)) return@launch
                check(!bearer.isNullOrBlank()) { "Sua sessão expirou. Entre novamente." }
                var requestedProfile: UserProfile? = null
                val result = withContext(Dispatchers.IO) {
                    val profile = LocalProfileRepository(getApplication(), profileScope).read()
                        ?: error("Perfil local incompleto.")
                    requestedProfile = profile
                    check(profile.completed) { "Conclua o questionário antes da análise." }
                    val usage = LocalOnboardingUsageRepository(getApplication(), profileScope).read()
                    val apps = parseUsageAppsFromSnapshotJson(usage?.resultJson)
                    val payload = buildInitialRecommendationsPayload(
                        profile = profile,
                        usageStatus = usage?.status,
                        usageId = usage?.id,
                        zoneId = usage?.zoneId,
                        requestedStart = usage?.requestedStart,
                        requestedEnd = usage?.requestedEnd,
                        collectedAt = usage?.collectedAt,
                        appsSummary = apps,
                        consent = true,
                    )
                    currentCoroutineContext().ensureActive()
                    repository.requestInitial(payload, bearer)
                }
                if (!isCurrent(profileScope, requestGeneration)) return@launch
                val latestProfile = withContext(Dispatchers.IO) {
                    LocalProfileRepository(getApplication(), profileScope).read()
                }
                if (!isCurrent(profileScope, requestGeneration)) return@launch
                if (latestProfile != requestedProfile) {
                    statusMessage = "Perfil alterado. Peça uma nova sugestão."
                    return@launch
                }
                if (result.status == "ok" && result.suggestions.isNotEmpty()) {
                    val merged = mergeSuggestions(suggestions, result.suggestions)
                    suggestions = merged
                    withContext(Dispatchers.IO) {
                        LocalRemoteSuggestionStore(getApplication(), profileScope).merge(result.suggestions)
                    }
                    if (isCurrent(profileScope, requestGeneration)) {
                        startSuccessCooldown()
                        statusMessage = "Sugestão atualizada."
                    }
                } else {
                    statusMessage = humanReason(result.reasonCode)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isCurrent(profileScope, requestGeneration)) {
                    this@RecommendationsViewModel.error = error.message ?: "Falha ao pedir sugestão."
                }
            } finally {
                if (generation == requestGeneration) busy = false
            }
        }
    }

    /**
     * Chamado pelo monitor ao detectar excesso (ou pela área técnica para debug).
     * Não inventa card sem excesso; reason codes técnicos ficam só no caminho de debug.
     */
    fun requestSession(
        focusContextJson: String,
        signedIn: Boolean,
        focusSessionId: String? = null,
        userVisibleDiagnostics: Boolean = false,
    ) {
        if (!signedIn || !consentGranted || busy) return
        val scopeKey = scope ?: return
        if (identityScope() != scopeKey) return
        val requestGeneration = generation
        if (focusSessionId != null && !sessionAttempts.start(focusSessionId, android.os.SystemClock.elapsedRealtime())) return
        busy = true
        error = null
        requestJob = viewModelScope.launch {
            try {
                val bearer = withContext(Dispatchers.IO) { tokenProvider() }
                if (!isCurrent(scopeKey, requestGeneration)) return@launch
                check(!bearer.isNullOrBlank()) { "Sua sessão expirou. Entre novamente." }
                val result = withContext(Dispatchers.IO) {
                    val payload = JSONObject()
                        .put("requestId", UUID.randomUUID().toString())
                        .put("remoteAnalysisConsent", true)
                        .put("focus_context", JSONObject(focusContextJson))
                    currentCoroutineContext().ensureActive()
                    repository.requestSession(payload, bearer)
                }
                if (!isCurrent(scopeKey, requestGeneration)) return@launch
                if (result.status == "ok" && result.suggestions.isNotEmpty()) {
                    if (focusSessionId != null) sessionAttempts.complete(focusSessionId)
                    val merged = mergeSuggestions(suggestions, result.suggestions)
                    suggestions = merged
                    withContext(Dispatchers.IO) {
                        LocalRemoteSuggestionStore(getApplication(), scopeKey).merge(result.suggestions)
                    }
                    if (isCurrent(scopeKey, requestGeneration)) statusMessage = "Sugestão a partir da sessão de foco."
                } else if (userVisibleDiagnostics) {
                    statusMessage = humanReason(result.reasonCode)
                } else if (result.reasonCode == "session_without_excess") {
                    // Gatilho automático só deveria rodar com excesso; silencia ruído na Início.
                    statusMessage = null
                } else {
                    statusMessage = humanReason(result.reasonCode)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isCurrent(scopeKey, requestGeneration)) this@RecommendationsViewModel.error = error.message
            } finally {
                if (generation == requestGeneration) busy = false
            }
        }
    }

    fun dismiss(id: String) {
        val scopeKey = scope ?: return
        suggestions = suggestions.map { if (it.id == id) it.copy(dismissed = true) else it }
        viewModelScope.launch(Dispatchers.IO) {
            LocalRemoteSuggestionStore(getApplication(), scopeKey).dismiss(id)
        }
    }

    fun beginApply(suggestion: RemoteSuggestion) {
        pendingApply = suggestion
    }

    fun cancelApply() {
        pendingApply = null
    }

    fun confirmApply(onSaveGoal: (DailyGoal) -> Unit): Boolean {
        val pending = pendingApply ?: return false
        val cfg = pending.applyConfig ?: return false
        if (cfg.type != "daily_goal") return false
        val minutes = cfg.minutes ?: return false
        val objective = cfg.objective?.takeIf { it.isNotBlank() } ?: return false
        onSaveGoal(DailyGoal(minutes.coerceIn(30, 480), objective.take(200), cfg.active ?: true))
        pendingApply = null
        statusMessage = "Meta sugerida salva neste aparelho."
        return true
    }

    fun runProposedTool(suggestion: RemoteSuggestion) {
        val tool = suggestion.proposedTool
        if (tool == null) {
            statusMessage = "Nenhuma ação local nesta sugestão."
            return
        }
        if (tool.name != "enviar_notificacao") {
            statusMessage = "Ação local não suportada: ${tool.name}."
            return
        }
        statusMessage = try {
            val actions = AndroidToolActions(getApplication())
            actions.notify(
                "Simulação: ${tool.parameters["mensagem"] ?: suggestion.body}",
                "alta",
                tool.parameters["aplicativo"],
            )
            "Aviso de teste enviado em alta prioridade. O Android decide se exibe o pop-up conforme suas configurações."
        } catch (error: Exception) {
            error.message ?: "Não foi possível executar a ação local."
        }
    }

    private fun mergeSuggestions(
        current: List<RemoteSuggestion>,
        incoming: List<RemoteSuggestion>,
    ): List<RemoteSuggestion> {
        val dismissedIds = current.filter { it.dismissed }.map { it.id }.toSet()
        val kept = current.filter { it.dismissed }
        val fresh = incoming.filter { it.id !in dismissedIds && it.origin == "agents" }
        return (fresh + kept).distinctBy { it.id }.take(10)
    }

    private fun humanReason(code: String?): String = when (code) {
        null, "" -> "Análise indisponível."
        "agent_pipeline_not_connected", "pending_pipeline", "contract_only" ->
            "O servidor ainda não publicou a pipeline dos agentes. Confira o deploy no Railway (health deve mostrar analyst_action_review)."
        "rag_required", "rag_sem_resultados" ->
            "A base RAG não pôde fundamentar uma sugestão agora."
        "inactive_session", "stale_session", "no_events", "inconsistent_clock", "inconsistent_duration", "usage_unavailable" ->
            "A sessão ainda não tem dados recentes e válidos para análise."
        "http_503:UNAVAILABLE", "http_503", "http_502", "http_504" ->
            "O serviço de IA está temporariamente indisponível. Você pode tentar novamente agora."
        "revisao_indisponivel" ->
            "Não foi possível concluir a revisão da sugestão. Você pode tentar novamente agora."
        "session_without_excess" ->
            "Sem excesso na sessão de foco; nenhuma sugestão de sessão agora."
        else -> "Análise indisponível ($code)."
    }
}
