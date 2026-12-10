package com.fluia.fluiagent.localdemo

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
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
    @Volatile var authorization: LocalAuthorization? = null
        private set
    private val mutable = MutableStateFlow<RemoteSuggestion?>(null)
    val card = mutable.asStateFlow()
    private var lastContent: Pair<String, Set<String>>? = null
    private var lastPublishedAt = 0L

    @Synchronized
    fun configure(context: Context, profile: UserProfile?, settings: LocalDemoSettings?) {
        val next = if (profile != null && settings?.analyze == true) LocalAuthorization(
            profile.id, settings, "notifications" in profile.answers["notification_preference"].orEmpty(),
        ) else null
        if (authorization == next) return
        if (next != null && authorization?.profile != next.profile) lastContent = null
        authorization = next
        dismiss(context)
    }

    fun eligible(context: Context, expected: LocalAuthorization): Boolean =
        authorization === expected && LocalMonitor.usageGranted(context) &&
            expected.settings.quietHours()?.covers(Instant.now()) != true

    @Synchronized
    fun publish(context: Context, expected: LocalAuthorization, suggestion: RemoteSuggestion) {
        if (!eligible(context, expected)) return
        val key = suggestion.body.trim() to suggestion.chunkIds.toSet()
        val now = SystemClock.elapsedRealtime()
        if (key == lastContent && now - lastPublishedAt < 15 * 60_000L) return
        lastContent = key
        lastPublishedAt = now
        mutable.value = suggestion
        if (expected.notify && LocalMonitor.notificationsAllowed(context)) {
            val notifications = LocalMonitorNotifications(context)
            notifications.createChannels()
            notifications.notifyApproved(suggestion.id)
        }
    }

    @Synchronized
    fun dismiss(context: Context, kind: String? = null) {
        if (kind != null && mutable.value?.kind != kind) return
        mutable.value = null
        LocalMonitorNotifications(context).clearReview()
    }

    fun screenAvailable(context: Context) =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isDeviceLocked
}
