package com.fluia.fluiagent.localdemo.monitor

import android.app.KeyguardManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.focus.FocusEventReader
import com.fluia.fluiagent.focus.FocusStore
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.PielotSampler
import com.fluia.fluiagent.localdemo.SignalInputs
import com.fluia.fluiagent.localdemo.LocalDemoClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.math.abs

/** Adapta o ciclo do serviço de foco. As leituras e a rodada HTTP têm jobs separados. */
class LocalUsageMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val reader by lazy { FocusEventReader(applicationContext) }
    private val notifications by lazy { LocalMonitorNotifications(this) }
    private val client by lazy { LocalDemoClient(applicationContext) }
    private val attempts by lazy { getSharedPreferences("local_monitor", MODE_PRIVATE) }
    private var arm: MonitorArm? = null
    private var sampling: Job? = null
    private var analysis: Job? = null
    private var pending: Channel<UsageWindow>? = null
    private val latest = MutableStateFlow(MonitorReading(0, null))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val chosen = LocalMonitor.state.value.arm
        if (!BuildConfig.LOCAL_DEMO || chosen == null || intent?.action == LocalMonitorNotifications.STOP_ACTION) {
            LocalMonitor.stop(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (sampling?.isActive == true && chosen === arm) return START_NOT_STICKY
        sampling?.cancel()
        analysis?.cancel()
        pending?.cancel()
        val windows = Channel<UsageWindow>(1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        pending = windows
        arm = chosen
        try {
            notifications.createChannels()
            check(LocalMonitor.notificationsAllowed(this))
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    LocalMonitorNotifications.ONGOING, notifications.ongoing(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(LocalMonitorNotifications.ONGOING, notifications.ongoing())
            }
            sampling = scope.launch {
                PielotSampler(this@LocalUsageMonitorService).use { monitor(chosen, windows, it) }
            }
            analysis = scope.launch {
                for (window in windows) send(chosen, window)
            }
        } catch (_: RuntimeException) {
            end(chosen, "Não foi possível manter o aviso do monitor visível.")
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private suspend fun monitor(chosen: MonitorArm, windows: Channel<UsageWindow>, pielot: PielotSampler) {
        val home = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
        )?.activityInfo?.packageName
        val keyguard = getSystemService(KeyguardManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val ignored = setOfNotNull(packageName, "com.android.systemui", home)
        var previous = System.currentTimeMillis()
        var elapsed = SystemClock.elapsedRealtime()
        var collector = UsageWindowCollector(chosen.intervalMs, ignored, previous)
        var focusWasActive = false
        LocalMonitor.status(chosen, "Monitor ativo. Aguardando a próxima leitura local.")
        while (LocalMonitor.current(chosen)) {
            delay(MONITOR_SAMPLE_MS)
            val now = Instant.now()
            val end = now.toEpochMilli() - 2_000L // Dá tempo para o sistema disponibilizar eventos recentes.
            val monotonic = SystemClock.elapsedRealtime()
            val since = previous
            val clockGap = abs((end - since) - (monotonic - elapsed))
            previous = end
            elapsed = monotonic
            if (!LocalMonitor.usageGranted(this)) {
                end(chosen, "O acesso ao uso foi revogado ou ficou indisponível. Inicie novamente após autorizar.")
                return
            }
            if (!LocalMonitor.notificationsAllowed(this) || chosen.zone != ZoneId.systemDefault()) {
                end(chosen, "O fuso ou as notificações mudaram. Confira os ajustes e inicie novamente.")
                return
            }
            withContext(Dispatchers.IO) {
                pielot.sample(LocalAdvice.authorization?.takeIf { it.profile == chosen.profile }, chosen.zone)
            }
            val focusActive = FocusStore.get(this).state.value.session?.status == "ativo"
            val resetForFocus = focusActive || focusWasActive
            focusWasActive = focusActive
            if (resetForFocus || clockGap > 3_000L || end <= since || end - since > MAX_SAMPLE_GAP_MS) {
                collector = UsageWindowCollector(chosen.intervalMs, ignored, end)
                latest.value = MonitorReading(monotonic, null)
                continue
            }
            val observed = if (!power.isInteractive || keyguard.isDeviceLocked) null else try {
                withContext(Dispatchers.IO) { reader.read(since, end) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LocalMonitor.status(chosen, "Leitura indisponível. Aguardando novas observações.")
                null
            }
            val available = observed != null && power.isInteractive && !keyguard.isDeviceLocked
            val summaries = collector.sample(end, observed.orEmpty(), available)
            latest.value = MonitorReading(monotonic, collector.foreground)
            if (LocalMonitor.current(chosen) && chosen.quiet?.covers(now) != true) {
                summaries.forEach { windows.trySend(it) }
            }
        }
    }

    private suspend fun send(chosen: MonitorArm, window: UsageWindow) {
        val id = UUID.randomUUID().toString()
        val auth = LocalAdvice.authorization?.takeIf { it.profile == chosen.profile } ?: return
        try {
            val response = withContext(Dispatchers.IO) {
                if (!canDeliver(chosen, window)) return@withContext null
                val lastEnd = attempts.getLong("ultimo_fim", 0L)
                if (window.until <= lastEnd && lastEnd - window.until < 24 * 60 * 60_000L) return@withContext null
                // Persiste só o fim da última tentativa. A próxima janela continua independente.
                check(attempts.edit().putLong("ultimo_fim", window.until).commit())
                if (!canDeliver(chosen, window)) return@withContext null
                val payload = window.payload(id, chosen)
                SignalInputs.addPielot(this@LocalUsageMonitorService, auth, payload, window.until, chosen.zone)
                currentCoroutineContext().ensureActive()
                if (!LocalAdvice.eligible(this@LocalUsageMonitorService, auth) ||
                    chosen.zone != ZoneId.systemDefault()
                ) return@withContext null
                client.analyze(MONITOR_RECOMMENDATION, chosen.profile, payload)
            } ?: return
            val returnedAt = SystemClock.elapsedRealtime()
            if (!scope.isActive || !canDeliver(chosen, window) || !LocalAdvice.eligible(this, auth)) return
            val result = localAutomaticResponse(response, id)
            val approved = result.approvedLocalCard(MONITOR_KIND)
            val signals = response.optJSONObject("sinais")
            val label = if (response.optBoolean("redes_simuladas")) " · insumos simulados" else ""
            val summary = if (signals == null) emptyList() else listOf(
                "Pielot · ${signalDescription(signals.optString("pielot"))}$label",
                "Sobrecarga · ${signalDescription(signals.optString("sobrecarga"))}$label",
            )
            LocalMonitor.status(chosen, when {
                result.reasonCode == "recusada" -> "A revisão não aprovou orientação para esta observação."
                result.reasonCode == "acao_sem_proposta" -> "A Ação não encontrou uma orientação sustentada."
                result.reasonCode == "parecer_sem_indicacao_para_acao" -> "O parecer não indicou orientação para esta observação."
                result.status == "error" -> "O servidor não concluiu a análise automática."
                approved != null -> "Orientação revisada. Verificando se o uso continua."
                result.status == "ok" -> "A resposta do servidor para esta janela é inválida."
                result.reasonCode == "alerta_ja_registrado" -> "Esta janela já foi processada."
                else -> "A observação terminou sem orientação aprovada."
            }, summary)
            if (approved == null) return
            val reading = if (window.ongoing == null) null else withTimeoutOrNull(MONITOR_SAMPLE_MS + 5_000L) {
                latest.first { it.startedAt > returnedAt }
            }
            if (!canDeliver(chosen, window) || !LocalAdvice.eligible(this, auth)) return
            if (!window.continuesAfter(reading, returnedAt) || !screenAvailable()) {
                LocalMonitor.status(chosen, "Continuidade do uso sem confirmação após a revisão. Nenhum aviso enviado.")
                return
            }
            LocalAdvice.publish(this, auth, approved)
            LocalMonitor.status(chosen, "Orientação revisada disponível em Início.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            LocalMonitor.status(chosen, "Não foi possível concluir a análise pela ponte local.")
        }
    }

    private fun canDeliver(chosen: MonitorArm, window: UsageWindow): Boolean {
        val now = Instant.now()
        val session = FocusStore.get(this).state.value.session
        val focusOwnsWindow = session != null &&
            (session.status == "ativo" || (session.startMs < window.until && session.updatedMs > window.since))
        return !focusOwnsWindow && LocalMonitor.current(chosen) && chosen.zone == ZoneId.systemDefault() &&
            LocalMonitor.usageGranted(this) && LocalMonitor.notificationsAllowed(this) &&
            now.toEpochMilli() - window.until in 0..300_000L &&
            chosen.quiet?.covers(now) != true
    }

    private fun screenAvailable(): Boolean =
        getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isDeviceLocked

    private fun end(chosen: MonitorArm, reason: String) {
        LocalMonitor.finish(chosen, reason)
        stopSelf()
    }

    override fun onDestroy() {
        pending?.cancel()
        scope.cancel()
        arm?.let { LocalMonitor.finish(it, "Monitor encerrado. Inicie novamente para retomar.") }
        LocalAdvice.dismissAndroidAdvice(this, MONITOR_KIND)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun signalDescription(status: String) = when (status) {
        "nao_autorizada" -> "não autorizado"
        "sem_dados" -> "dados insuficientes"
        "estimativa" -> "estimativa consultada"
        else -> "indisponível"
    }
}
