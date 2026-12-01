package com.fluia.fluiagent.focus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.fluia.fluiagent.MainActivity
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/**
 * Monitor determinístico, sem HTTP ou LLM. A notificação torna a coleta visível
 * enquanto outro app está aberto. Não reinicia sozinho após encerramento/reboot.
 */
class FocusMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    @Volatile private var stopAt: Long? = null
    private lateinit var store: FocusStore
    private lateinit var notifications: NotificationManager

    override fun onCreate() {
        super.onCreate()
        store = FocusStore.get(this)
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("focus_monitor", "Sessão de foco", NotificationManager.IMPORTANCE_LOW))
        notifications.createNotificationChannel(NotificationChannel("focus_alert", "Avisos de foco", NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopAt = System.currentTimeMillis()
            wake.trySend(Unit)
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        if (job != null) return START_NOT_STICKY
        try {
            // A promoção acontece imediatamente, antes da primeira consulta em IO.
            val notification = ongoing("Preparando sessão…")
            if (Build.VERSION.SDK_INT >= 34) startForeground(100, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(100, notification)
            check(UsageAccessChecker(this).checkAccess() == UsageAccessStatus.GRANTED)
            val now = System.currentTimeMillis()
            val config = store.state.value.config
            val session = FocusSession(UUID.randomUUID().toString(), config, now, now + config.durationMinutes * 60_000L)
            store.update(session)
            notifications.cancel(101)
            job = scope.launch { monitor(session) }
        } catch (_: Exception) {
            store.interrupted("Não foi possível iniciar. Confira acesso ao uso e notificações.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION") // Resolve o launcher padrão, sem consultar todos os pacotes.
    private suspend fun monitor(initial: FocusSession) {
        var session = initial
        val reader = FocusEventReader(applicationContext)
        val home = runCatching {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        val neutral = listOfNotNull(packageName, "com.android.systemui", home).toSet()
        try {
            while (currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                check(now >= session.updatedMs) { "Relógio retrocedeu." }
                val end = minOf(now, session.endMs, stopAt ?: Long.MAX_VALUE).coerceAtLeast(session.startMs)
                val events = if (end > session.startMs) reader.read(session.startMs, end) else emptyList()
                val usage = sessionUsage(events, session.startMs, end)
                val outside = outsideFocusMs(usage, session.config.allowedPackages, neutral)
                val exceeded = exceededLimit(outside, session.config)
                val finished = stopAt != null || now >= session.endMs
                val newAlert = exceeded && !session.alerted
                session = session.copy(updatedMs = end, usageMs = usage, outsideMs = outside,
                    eventCount = events.size, alerted = session.alerted || exceeded,
                    status = if (finished) "encerrado" else "ativo",
                    message = when {
                        finished -> "Sessão encerrada. Última leitura preservada."
                        events.isEmpty() -> "Sem eventos observados; cobertura desconhecida."
                        exceeded -> "Tempo fora dos apps permitidos ultrapassou o limite escolhido."
                        else -> "Acompanhando a sessão; tempos estimados por eventos."
                    })
                currentCoroutineContext().ensureActive()
                if (!store.record(session)) break
                if (newAlert) {
                    // No máximo um aviso por sessão, sem julgamento clínico ou bloqueio.
                    notifications.notify(101, NotificationCompat.Builder(this@FocusMonitorService, "focus_alert")
                        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Vamos retomar o foco?")
                        .setContentText("O tempo fora dos apps permitidos ultrapassou seu limite.")
                        .setContentIntent(openApp()).setAutoCancel(true).build())
                }
                if (finished) break
                notifications.notify(100, ongoing("Fora do foco: ${outside / 60_000} min · limite ${session.config.distractionLimitMinutes} min"))
                // Não usa wake lock: o sistema pode atrasar consultas durante suspensão.
                withTimeoutOrNull(15_000) { wake.receive() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            store.interrupted("Monitor interrompido. Confira acesso ao uso, relógio e armazenamento; os dados podem estar incompletos.")
        } finally {
            stopSelf()
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 0,
        Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(text: String): Notification {
        val stop = PendingIntent.getService(this, 1, Intent(this, FocusMonitorService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "focus_monitor")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("FluIA · monitor de foco ativo")
            .setContentText(text).setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(0, "Encerrar", stop).build()
    }

    override fun onDestroy() {
        scope.cancel()
        if (store.state.value.session?.status == "ativo") store.interrupted("Monitor encerrado pelo sistema. Inicie uma nova sessão para retomar.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object { const val STOP = "com.fluia.fluiagent.STOP_FOCUS" }
}
