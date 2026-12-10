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
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.MainActivity
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.LocalFocusAnalysis
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/**
 * Detecção determinística local; encaminha excessos ao backend com autorização.
 * Na abertura do app fica em espera; só valida distração com [FocusState.validationArmed].
 * STOP encerra a sessão e o serviço; não reinicia sozinho na mesma execução.
 */
class FocusMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    private var analysisJob: Job? = null
    private val analysis by lazy {
        com.fluia.fluiagent.recommendations.BackgroundSessionAnalysis(applicationContext)
    }
    private val localAnalysis by lazy { LocalFocusAnalysis(applicationContext) }
    @Volatile private var stopAt: Long? = null
    @Volatile private var stopRequested = false
    private lateinit var store: FocusStore
    private lateinit var notifications: NotificationManager

    override fun onCreate() {
        super.onCreate()
        store = FocusStore.get(this)
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("focus_monitor", "Sessão de foco", NotificationManager.IMPORTANCE_LOW))
        // Canal novo: o Android não eleva a importância de "focus_alert", criado antes como padrão.
        notifications.deleteNotificationChannel("focus_alert")
        notifications.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "Avisos de foco", NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> {
                stopRequested = true
                stopAt = System.currentTimeMillis()
                wake.trySend(Unit)
                if (job == null) {
                    notifications.cancel(100)
                    notifications.cancel(101)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ENSURE, null -> Unit
            else -> Unit
        }
        if (job != null) {
            wake.trySend(Unit)
            return START_NOT_STICKY
        }
        stopRequested = false
        stopAt = null
        try {
            val notification = ongoing(standby = true, "Monitor em espera…")
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(100, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(100, notification)
            }
            job = scope.launch { runMonitor() }
        } catch (_: Exception) {
            store.interrupted("Não foi possível iniciar. Confira acesso ao uso e notificações.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun runMonitor() {
        try {
            while (currentCoroutineContext().isActive && !stopRequested) {
                val armed = store.state.value.validationArmed
                if (!armed) {
                    notifications.notify(100, ongoing(standby = true, "Defina objetivo, tempo e apps em Metas"))
                    withTimeoutOrNull(5_000) { wake.receive() }
                    continue
                }
                if (UsageAccessChecker(this).checkAccess() != UsageAccessStatus.GRANTED) {
                    store.error("Autorize o acesso ao uso para validar a sessão de foco.")
                    notifications.notify(100, ongoing(standby = true, "Aguardando acesso ao uso"))
                    withTimeoutOrNull(5_000) { wake.receive() }
                    continue
                }
                val existing = store.state.value.session
                if (existing?.status == "ativo") {
                    monitor(existing)
                    if (stopRequested) break
                    // Sessão terminou por tempo: fica em espera até nova ativação em Metas.
                    notifications.notify(100, ongoing(standby = true, "Sessão encerrada · ative de novo em Metas"))
                    waitUntilNewSessionAllowed()
                    continue
                }
                if (existing != null) {
                    // Encerrada/interrompida: não reabre sozinha (bug anterior do STOP).
                    notifications.notify(100, ongoing(standby = true, "Monitor em espera · ative em Metas"))
                    waitUntilNewSessionAllowed()
                    continue
                }
                if (stopRequested) break
                stopAt = null
                val now = System.currentTimeMillis()
                val config = store.state.value.config
                val session = FocusSession(
                    UUID.randomUUID().toString(),
                    config,
                    now,
                    now + config.durationMinutes * 60_000L,
                )
                store.update(session)
                if (BuildConfig.LOCAL_DEMO) {
                    LocalAdvice.dismissAndroidAdvice(this)
                } else {
                    analysis.observe { store.state.value } // Vincula a sessão à conta antes do primeiro alerta.
                }
                notifications.cancel(101)
                notifications.notify(100, ongoing(standby = false, "Preparando sessão…"))
                monitor(session)
                if (stopRequested) break
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            store.interrupted("Monitor interrompido. Confira acesso ao uso, relógio e armazenamento; os dados podem estar incompletos.")
        } finally {
            job = null
            notifications.cancel(101)
            stopSelf()
        }
    }

    /** Espera disarm/rearm ou limpeza da sessão; STOP interrompe. */
    private suspend fun waitUntilNewSessionAllowed() {
        while (currentCoroutineContext().isActive && !stopRequested) {
            withTimeoutOrNull(5_000) { wake.receive() }
            if (stopRequested) return
            if (!store.state.value.validationArmed) return
            if (store.state.value.session == null) return
            val status = store.state.value.session?.status
            if (status == "ativo") return
        }
    }

    @Suppress("DEPRECATION") // Resolve o launcher padrão, sem consultar todos os pacotes.
    private suspend fun monitor(initial: FocusSession) {
        var session = initial
        val reader = FocusEventReader(applicationContext)
        val home = runCatching {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        val neutral = listOfNotNull(packageName, "com.android.systemui", home).toSet()
        while (currentCoroutineContext().isActive && !stopRequested) {
            if (!store.state.value.validationArmed) {
                store.interrupted("Validação pausada. Ajuste a meta de foco em Metas para retomar.")
                return
            }
            val now = System.currentTimeMillis()
            check(now >= session.updatedMs) { "Relógio retrocedeu." }
            val end = minOf(now, session.endMs, stopAt ?: Long.MAX_VALUE).coerceAtLeast(session.startMs)
            val events = if (end > session.startMs) reader.read(session.startMs, end) else emptyList()
            val usage = sessionUsage(events, session.startMs, end)
            val outside = outsideFocusMs(usage, session.config.allowedPackages, neutral)
            val exceeded = exceededLimit(outside, session.config)
            val finished = stopAt != null || now >= session.endMs
            val newAlert = exceeded && !session.alerted
            session = session.copy(
                updatedMs = end,
                usageMs = usage,
                outsideMs = outside,
                eventCount = events.size,
                alerted = session.alerted || exceeded,
                status = if (finished) "encerrado" else "ativo",
                message = when {
                    finished && stopAt != null -> "Sessão encerrada por você. Última leitura preservada."
                    finished -> "Sessão encerrada. Última leitura preservada."
                    events.isEmpty() -> "Sem eventos observados; cobertura desconhecida."
                    exceeded -> "Tempo fora dos apps permitidos ultrapassou o limite escolhido."
                    else -> "Acompanhando a sessão; tempos estimados por eventos."
                },
            )
            currentCoroutineContext().ensureActive()
            if (!store.record(session)) break
            // HTTP em job separado: a latência dos agentes não interrompe as leituras locais.
            if (!finished && session.alerted && analysisJob?.isActive != true) {
                val reading = session
                analysisJob = scope.launch {
                    if (BuildConfig.LOCAL_DEMO) {
                        localAnalysis.observe(reading, neutral) {
                            val current = store.state.value
                            current.session.takeIf { current.validationArmed && !stopRequested }
                        }
                    } else {
                        analysis.observe { store.state.value }
                    }
                }
            }
            if (newAlert && !BuildConfig.LOCAL_DEMO && !analysis.analysisAllowed()) {
                // Sem análise conectada, mantém o aviso local de limite. Com análise, o aviso vem da revisão.
                notifications.notify(
                    101,
                    NotificationCompat.Builder(this@FocusMonitorService, ALERT_CHANNEL)
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("Vamos retomar o foco?")
                        .setContentText("O tempo fora dos apps permitidos ultrapassou seu limite.")
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setCategory(NotificationCompat.CATEGORY_REMINDER)
                        .setContentIntent(openApp())
                        .setAutoCancel(true)
                        .build(),
                )
            }
            if (finished) return
            notifications.notify(
                100,
                ongoing(
                    standby = false,
                    "Fora do foco: ${outside / 60_000} min · limite ${session.config.distractionLimitMinutes} min",
                ),
            )
            // Não usa wake lock: o sistema pode atrasar consultas durante suspensão.
            withTimeoutOrNull(15_000) { wake.receive() }
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ongoing(standby: Boolean, text: String): Notification {
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, FocusMonitorService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (standby) "FluIA · monitor em espera" else "FluIA · monitor de foco ativo"
        return NotificationCompat.Builder(this, "focus_monitor")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Encerrar", stop)
            .build()
    }

    override fun onDestroy() {
        stopRequested = true
        scope.cancel()
        if (store.state.value.session?.status == "ativo") {
            store.interrupted("Monitor encerrado pelo sistema. Inicie uma nova sessão para retomar.")
        }
        notifications.cancel(100)
        notifications.cancel(101)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val STOP = "com.fluia.fluiagent.STOP_FOCUS"
        const val ENSURE = "com.fluia.fluiagent.ENSURE_FOCUS"
        const val ALERT_CHANNEL = "focus_alert_high"
    }
}
