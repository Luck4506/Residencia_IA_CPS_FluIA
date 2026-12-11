package com.fluia.fluiagent.goals

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fluia.fluiagent.MainActivity
import com.fluia.fluiagent.R
import com.fluia.fluiagent.usage.AndroidUsageRepository
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import com.fluia.fluiagent.usage.UsagePeriod
import com.fluia.fluiagent.usage.UsageResult
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Monitora metas fora de sessões. Apenas um resumo local é lido; não faz HTTP. */
class GoalMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val repository by lazy { AndroidUsageRepository(applicationContext) }
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !GoalMonitorSettingsStore.read(this).enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_STICKY
        try {
            createChannels()
            if (!canNotify()) { stopSelf(); return START_NOT_STICKY }
            val notification = ongoing()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else startForeground(ONGOING_ID, notification)
            job = scope.launch { monitor() }
        } catch (_: RuntimeException) {
            stopSelf()
        }
        return START_STICKY
    }

    private suspend fun monitor() {
        while (scope.isActive) {
            val settings = GoalMonitorSettingsStore.read(this)
            if (!settings.enabled || !canNotify()) break
            if (UsageAccessChecker(this).checkAccess() == UsageAccessStatus.GRANTED && screenAvailable()) {
                val now = ZonedDateTime.now()
                val observedEnd = Instant.ofEpochMilli(System.currentTimeMillis() - 2_000L)
                val neutral = neutralPackages()
                val daily = runCatching { readDailyGoal(this) }.getOrNull()?.takeIf { it.active }
                if (daily != null) {
                    val start = now.toLocalDate().atStartOfDay(now.zone).toInstant()
                    val usage = observedUsage(start, observedEnd, neutral)
                    if (usage != null && dailyGoalExceeded(usage, daily.minutes) &&
                        GoalMonitorSettingsStore.firstAlert(this, "daily", now.toLocalDate().toString())) {
                        notifyAlert(DAILY_ID, "Meta diária atingida", "O uso observado hoje passou da sua referência de ${daily.minutes} min.")
                    }
                }
                val bedtime = settings.bedtime.takeIf { it.isNotBlank() }?.let { LocalTime.parse(it) }
                val window = bedtime?.let { bedtimeWindow(now, it) }
                if (window != null && observedEnd.isAfter(window.first.toInstant())) {
                    val usage = observedUsage(window.first.toInstant(), observedEnd, neutral)
                    val recent = recentUse(window.first.toInstant(), observedEnd, neutral)
                    if (usage != null && bedtimeExceeded(usage, settings.graceMinutes) && recent &&
                        GoalMonitorSettingsStore.firstAlert(this, "bedtime", window.first.toLocalDate().toString())) {
                        notifyAlert(BEDTIME_ID, "Horário de descanso", "Observamos uso do aparelho após ${settings.bedtime}. Quer encerrar por hoje?")
                    }
                }
            }
            // Sem wake lock: o Android pode atrasar a próxima leitura em repouso.
            delay(60_000L)
        }
        stopSelf()
    }

    private fun observedUsage(start: Instant, end: Instant, neutral: Set<String>): Long? {
        if (!end.isAfter(start)) return null
        val result = repository.queryUsage(UsagePeriod(start, end)) as? UsageResult.Success ?: return null
        return result.report.apps.filter { it.packageName !in neutral }.sumOf { it.foregroundTimeMs }
    }

    /** Evita avisar por um trecho antigo quando a pessoa já parou de usar o aparelho. */
    private fun recentUse(start: Instant, end: Instant, neutral: Set<String>): Boolean {
        val recentStart = maxOf(start, end.minusSeconds(120))
        return observedUsage(recentStart, end, neutral)?.let { it > 0 } == true
    }

    @Suppress("DEPRECATION")
    private fun neutralPackages(): Set<String> {
        val home = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
        )?.activityInfo?.packageName
        return setOfNotNull(packageName, "com.android.systemui", home)
    }

    private fun screenAvailable() = getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isDeviceLocked

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        return NotificationManagerCompat.from(this).areNotificationsEnabled() &&
            manager.getNotificationChannel(ONGOING_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
            manager.getNotificationChannel(ALERT_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun createChannels() {
        manager.createNotificationChannel(NotificationChannel(ONGOING_CHANNEL, "Monitor de metas", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "Avisos de metas", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openApp() = PendingIntent.getActivity(this, 20, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(): Notification = NotificationCompat.Builder(this, ONGOING_CHANNEL)
        .setSmallIcon(R.drawable.ic_fluia_notification)
        .setContentTitle("FluIA · metas em acompanhamento")
        .setContentText("Avisos locais fora da sessão de foco")
        .setContentIntent(openApp())
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    private fun notifyAlert(id: Int, title: String, body: String) {
        if (manager.getNotificationChannel(ALERT_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        manager.notify(id, NotificationCompat.Builder(this, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_fluia_notification)
            .setContentTitle(title).setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openApp()).setAutoCancel(true).build())
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val STOP = "com.fluia.fluiagent.goals.STOP"
        private const val ONGOING_CHANNEL = "goal_monitor"
        private const val ALERT_CHANNEL = "goal_alerts"
        private const val ONGOING_ID = 120
        private const val DAILY_ID = 121
        private const val BEDTIME_ID = 122

        fun refresh(context: android.content.Context) {
            val app = context.applicationContext
            if (!GoalMonitorSettingsStore.read(app).enabled) {
                app.stopService(Intent(app, GoalMonitorService::class.java))
                return
            }
            ContextCompat.startForegroundService(app, Intent(app, GoalMonitorService::class.java))
        }
    }
}
