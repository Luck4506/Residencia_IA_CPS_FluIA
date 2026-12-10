package com.fluia.fluiagent.recommendations

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import androidx.core.app.NotificationCompat
import com.fluia.fluiagent.MainActivity
import com.fluia.fluiagent.chat.defaultChatIdentity
import com.fluia.fluiagent.focus.FocusState
import com.fluia.fluiagent.focus.focusChatContext
import com.fluia.fluiagent.profile.LocalProfileRepository
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/** Estado privado persistido antes de enviar: recriar o serviço não rearma o mesmo alerta. */
internal data class BackgroundAttempt(
    val sessionId: String,
    val owner: String?,
    val count: Int = 0,
    val lastAttemptMs: Long = 0,
    val complete: Boolean = false,
) {
    fun canAttempt(now: Long): Boolean = !complete && count < 3 &&
        (count == 0 || now >= lastAttemptMs + 60_000)
}

/** Núcleo testável sem Activity, Firebase ou aparelho. Só publica resultados ainda autorizados. */
internal class BackgroundAnalysisRunner(
    private val load: () -> BackgroundAttempt?,
    private val save: (BackgroundAttempt) -> Unit,
    private val currentOwner: () -> String?,
    private val authorization: (String) -> Long?,
    private val send: suspend () -> RecommendationsResult?,
    private val publish: (String, List<RemoteSuggestion>) -> Unit,
) {
    suspend fun process(sessionId: String, alerted: Boolean, now: Long) {
        var state = load()?.takeIf { it.sessionId == sessionId }
            ?: BackgroundAttempt(sessionId, currentOwner()).also(save)
        val owner = state.owner ?: return // Sessão iniciada como convidado não migra de conta.
        if (!alerted || currentOwner() != owner || !state.canAttempt(now)) return
        val revision = authorization(owner) ?: return
        state = state.copy(count = state.count + 1, lastAttemptMs = now)
        save(state)
        val result = send() ?: return
        currentCoroutineContext().ensureActive()
        if (currentOwner() != owner || authorization(owner) != revision) return
        if (result.status != "ok" || result.suggestions.isEmpty()) return
        publish(owner, result.suggestions)
        save(state.copy(complete = true))
    }
}

/** Executado em IO pelo serviço de foco. Não cria outro serviço nem depende de tela aberta. */
class BackgroundSessionAnalysis(private val context: Context) {
    private val identity = defaultChatIdentity()
    private val prefs = context.getSharedPreferences("fluia_recommendations", Context.MODE_PRIVATE)
    private val file = AtomicFile(File(context.noBackupFilesDir, "background-session-analysis.json"))
    private val repository = RecommendationsRepository()

    private fun owner(): String? = identity.uid?.takeIf { identity.signedIn }?.let { "account:$it" }
    private fun usageAllowed() = UsageAccessChecker(context).checkAccess() == UsageAccessStatus.GRANTED
    private fun authorization(scope: String): Long? =
        if (prefs.getBoolean("consent_$scope", false) && usageAllowed())
            prefs.getLong("consent_revision_$scope", 0) else null

    fun analysisAllowed(): Boolean = owner()?.let(::authorization) != null

    suspend fun observe(stateProvider: () -> FocusState) {
        val state = stateProvider()
        val session = state.session?.takeIf { it.status == "ativo" && state.validationArmed } ?: return
        val expectedOwner = owner()
        val revision = expectedOwner?.let(::authorization)
        try {
            BackgroundAnalysisRunner(
                load = ::read,
                save = ::write,
                currentOwner = ::owner,
                authorization = { scope ->
                    val current = stateProvider()
                    if (current.session?.id == session.id && current.session.status == "ativo" &&
                        System.currentTimeMillis() < current.session.endMs && current.validationArmed)
                        authorization(scope) else null
                },
                send = {
                    val bearer = identity.bearerToken()
                    val fresh = stateProvider()
                    if (bearer.isNullOrBlank() || owner() != expectedOwner ||
                        expectedOwner == null || authorization(expectedOwner) != revision ||
                        fresh.session?.id != session.id || fresh.session.status != "ativo" || !fresh.validationArmed) {
                        null
                    } else {
                        repository.requestSession(JSONObject()
                            .put("requestId", "session_${session.id}")
                            .put("remoteAnalysisConsent", true)
                            .put("focus_context", JSONObject(focusChatContext(fresh, System.currentTimeMillis(), usageAllowed()))), bearer)
                    }
                },
                publish = { scope, suggestions ->
                    // Primeiro persiste. O toque sempre tem uma sugestão concreta para abrir.
                    LocalRemoteSuggestionStore(context, scope).merge(suggestions)
                    val preference = runCatching { LocalProfileRepository(context, scope).read()?.answers?.get("notification_preference") }
                        .getOrElse { listOf("cards") }
                    if ("notifications" in preference.orEmpty()) {
                        // A notificação é opcional: uma recusa do Android não repete a análise.
                        runCatching { notifySuggestion(scope, suggestions.first().id) }
                    }
                },
            ).process(session.id, session.alerted, System.currentTimeMillis())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Nova leitura tenta novamente após 60 s, no máximo três vezes por sessão.
            // Nenhum texto/perfil/token é escrito no log, nem há sugestão fictícia em falhas.
        }
    }

    private fun read(): BackgroundAttempt? {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        val json = file.openRead().use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }
        return BackgroundAttempt(json.getString("sessionId"), json.optString("owner").takeIf { it.isNotBlank() },
            json.getInt("count"), json.getLong("lastAttemptMs"), json.getBoolean("complete"))
    }

    private fun write(state: BackgroundAttempt) {
        val json = JSONObject().put("sessionId", state.sessionId).put("owner", state.owner.orEmpty())
            .put("count", state.count).put("lastAttemptMs", state.lastAttemptMs).put("complete", state.complete)
        val output = file.startWrite()
        try {
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private fun notifySuggestion(scope: String, suggestionId: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Sugestões dos agentes", NotificationManager.IMPORTANCE_HIGH))
        if (!manager.areNotificationsEnabled()) return
        val intent = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setData(Uri.parse("fluia://suggestion/${Uri.encode(suggestionId)}"))
            .putExtra(EXTRA_SCOPE, scope).putExtra(EXTRA_SUGGESTION, suggestionId)
        val pending = PendingIntent.getActivity(context, 202, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(202, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Tenho uma sugestão para você")
            .setContentText("Seu limite fora do foco foi ultrapassado. Que tal ver uma sugestão?")
            .setContentIntent(pending).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build())
    }

    companion object {
        const val CHANNEL = "agent_suggestions"
        const val EXTRA_SCOPE = "suggestion_scope"
        const val EXTRA_SUGGESTION = "suggestion_id"
    }
}
