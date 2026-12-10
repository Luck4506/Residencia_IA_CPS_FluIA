package com.fluia.fluiagent.localdemo

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.localdemo.monitor.LocalMonitor
import com.fluia.fluiagent.localdemo.monitor.LocalMonitorNotifications
import com.fluia.fluiagent.profile.UserProfile
import com.fluia.fluiagent.recommendations.RemoteSuggestion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

internal data class LocalAuthorization(
    val profile: String,
    val settings: LocalDemoSettings,
    val notify: Boolean,
)

/** Os dois serviços usam a mesma caixa de orientação e o mesmo canal de avisos. */
internal object LocalAdvice {
    const val SCOPE = "local"
    const val SCENARIO_SCOPE = "local-scenarios"
    @Volatile var authorization: LocalAuthorization? = null
        private set
    private class AdviceSlot {
        val contents = MutableStateFlow<RemoteSuggestion?>(null)
        var lastContent: Pair<String, Set<String>>? = null
        var lastPublishedAt = 0L
    }

    private val measured = AdviceSlot()
    private val scenario = AdviceSlot()
    val card = measured.contents.asStateFlow()
    val scenarioCard = scenario.contents.asStateFlow()

    @Synchronized
    fun configure(context: Context, profile: UserProfile?, settings: LocalDemoSettings?) {
        val next = if (profile != null && settings?.analyze == true) LocalAuthorization(
            profile.id, settings, "notifications" in profile.answers["notification_preference"].orEmpty(),
        ) else null
        if (authorization == next) return
        if (next != null && authorization?.profile != next.profile) measured.lastContent = null
        authorization = next
        dismissAndroidAdvice(context)
    }

    fun eligible(context: Context, expected: LocalAuthorization): Boolean =
        authorization === expected && LocalMonitor.usageGranted(context) &&
            expected.settings.quietHours()?.covers(Instant.now()) != true

    @Synchronized
    fun publish(context: Context, expected: LocalAuthorization, suggestion: RemoteSuggestion) {
        if (eligible(context, expected)) publishReviewed(context, expected.notify, suggestion)
    }

    @Synchronized
    fun publishScenario(context: Context, suggestion: RemoteSuggestion, notify: Boolean): String {
        check(BuildConfig.LOCAL_SCENARIOS)
        return publishReviewed(context, notify, suggestion, scenario = true)
    }

    private fun publishReviewed(
        context: Context, notify: Boolean, suggestion: RemoteSuggestion, scenario: Boolean = false,
    ): String {
        val selected = if (scenario) this.scenario else measured
        val key = suggestion.body.trim() to suggestion.chunkIds.toSet()
        val now = SystemClock.elapsedRealtime()
        if (key == selected.lastContent && now - selected.lastPublishedAt < 15 * 60_000L) {
            return "aviso repetido na última janela"
        }
        selected.lastContent = key
        selected.lastPublishedAt = now
        selected.contents.value = suggestion
        if (notify && (scenario || LocalMonitor.notificationsAllowed(context))) {
            val notifications = LocalMonitorNotifications(context)
            notifications.createChannels()
            val scope = if (scenario) SCENARIO_SCOPE else SCOPE
            if (notifications.notifyApproved(suggestion.id, scope)) return "aviso enviado · toque para abrir o cartão"
        }
        return "cartão disponível · notificações desativadas ou sem autorização no perfil"
    }

    @Synchronized
    fun dismissScenario(context: Context) {
        scenario.lastContent = null
        scenario.contents.value = null
        LocalMonitorNotifications(context).clearReview(scenario = true)
    }

    @Synchronized
    fun dismissAndroidAdvice(context: Context, kind: String? = null) {
        if (kind != null && measured.contents.value?.kind != kind) return
        measured.contents.value = null
        LocalMonitorNotifications(context).clearReview()
    }

    fun screenAvailable(context: Context) =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isDeviceLocked
}
