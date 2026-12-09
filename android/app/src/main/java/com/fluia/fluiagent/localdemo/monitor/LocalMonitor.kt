package com.fluia.fluiagent.localdemo.monitor

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.recommendations.RemoteSuggestion
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZoneId

internal class MonitorArm(val profile: String, val zone: ZoneId, val quiet: QuietHours?, val intervalMs: Long)

internal data class LocalMonitorState(
    val arm: MonitorArm? = null,
    val message: String = "Monitor desligado.",
    val card: RemoteSuggestion? = null,
    val signals: List<String> = emptyList(),
)

/** A autorização para iniciar esta execução só existe em memória. */
internal object LocalMonitor {
    private val mutable = MutableStateFlow(LocalMonitorState())
    val state = mutable.asStateFlow()

    fun current(arm: MonitorArm) = state.value.arm === arm

    fun start(context: Context, profile: String, quiet: QuietHours?, intervalMinutes: Int) {
        if (!BuildConfig.LOCAL_DEMO || state.value.arm != null) return
        if (!usageGranted(context)) {
            mutable.value = LocalMonitorState(message = "Autorize o acesso ao uso nos ajustes do Android.")
            return
        }
        if (!notificationsAllowed(context)) {
            mutable.value = LocalMonitorState(message = "Autorize notificações para manter o monitor visível.")
            return
        }
        val interval = if (BuildConfig.LOCAL_MONITOR_CHECK) CHECK_INTERVAL_MS else intervalMinutes * 60_000L
        mutable.value = LocalMonitorState(MonitorArm(profile, ZoneId.systemDefault(), quiet, interval), "Iniciando monitor…")
        try {
            ContextCompat.startForegroundService(context, Intent(context, LocalUsageMonitorService::class.java))
        } catch (_: RuntimeException) {
            mutable.value = LocalMonitorState(message = "Não foi possível iniciar o monitor. Inicie com o FluIA aberto.")
        }
    }

    fun stop(context: Context, message: String = "Monitor desligado. Inicie novamente quando quiser.") {
        if (state.value.arm == null && state.value.card == null) return
        mutable.value = LocalMonitorState(message = message)
        context.getSystemService(NotificationManager::class.java).cancel(LocalMonitorNotifications.REVIEW)
        context.stopService(Intent(context, LocalUsageMonitorService::class.java))
    }

    fun finish(arm: MonitorArm, message: String) {
        if (current(arm)) mutable.value = LocalMonitorState(message = message)
    }

    fun status(arm: MonitorArm, message: String, signals: List<String> = state.value.signals) {
        if (current(arm)) mutable.value = state.value.copy(message = message, signals = signals)
    }

    fun approved(arm: MonitorArm, card: RemoteSuggestion) {
        if (current(arm)) mutable.value = state.value.copy(card = card)
    }

    fun dismiss() {
        mutable.value = state.value.copy(card = null)
    }

    fun usageGranted(context: Context) = UsageAccessChecker(context).checkAccess() == UsageAccessStatus.GRANTED

    fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            manager.getNotificationChannel(LocalMonitorNotifications.MONITOR_CHANNEL)?.importance !=
            NotificationManager.IMPORTANCE_NONE
    }
}
