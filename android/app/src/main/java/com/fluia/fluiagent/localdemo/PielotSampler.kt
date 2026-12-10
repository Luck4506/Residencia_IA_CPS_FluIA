package com.fluia.fluiagent.localdemo

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import androidx.core.content.ContextCompat
import com.fluia.fluiagent.localdemo.monitor.MAX_SAMPLE_GAP_MS
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

private const val PIELOT_EVENT_SETTLE_MS = 30_000L
private const val MAX_CLOCK_DRIFT_MS = 3_000L

private class PielotInterruptions(private val context: Context) : AutoCloseable {
    private val changes = AtomicLong()
    val generation get() = changes.get()
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { changes.incrementAndGet() }
    }
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val access = AppOpsManager.OnOpChangedListener { _, _ -> changes.incrementAndGet() }

    init {
        ContextCompat.registerReceiver(context, clock, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            appOps.startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, context.packageName, access)
        } catch (error: RuntimeException) {
            context.unregisterReceiver(clock)
            throw error
        }
    }

    override fun close() {
        appOps.stopWatchingMode(access)
        context.unregisterReceiver(clock)
    }
}

internal fun replayScreenEvents(context: Context, start: Long, end: Long): List<ScreenObservation> =
    PielotInterruptions(context).use { watcher ->
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val events = readScreenEvents(context, start, end)
        val wallDelta = System.currentTimeMillis() - wall
        val elapsedDelta = SystemClock.elapsedRealtime() - elapsed
        check(watcher.generation == 0L && abs(wallDelta - elapsedDelta) <= MAX_CLOCK_DRIFT_MS)
        events
    }

internal fun readScreenEvents(context: Context, start: Long, end: Long): List<ScreenObservation> {
    check(context.getSystemService(UserManager::class.java).isUserUnlocked)
    val manager = context.getSystemService(UsageStatsManager::class.java)
    val stream = if (Build.VERSION.SDK_INT >= 35) {
        manager.queryEvents(UsageEventsQuery.Builder(start, end).setEventTypes(
            UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.SCREEN_NON_INTERACTIVE,
            UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.KEYGUARD_HIDDEN,
            UsageEvents.Event.DEVICE_STARTUP, UsageEvents.Event.DEVICE_SHUTDOWN,
        ).build())
    } else {
        manager.queryEvents(start, end)
    } ?: error("Eventos de tela indisponíveis")
    val observations = mutableListOf<ScreenObservation>()
    val event = UsageEvents.Event()
    while (stream.getNextEvent(event)) {
        val transition = when (event.eventType) {
            UsageEvents.Event.SCREEN_INTERACTIVE -> ScreenTransition.ON
            UsageEvents.Event.SCREEN_NON_INTERACTIVE -> ScreenTransition.OFF
            UsageEvents.Event.KEYGUARD_SHOWN -> ScreenTransition.SHOW_KEYGUARD
            UsageEvents.Event.KEYGUARD_HIDDEN -> ScreenTransition.HIDE_KEYGUARD
            UsageEvents.Event.DEVICE_STARTUP, UsageEvents.Event.DEVICE_SHUTDOWN -> error("Cobertura interrompida")
            else -> continue
        }
        observations += ScreenObservation(event.timeStamp, transition)
    }
    return observations
}

/** Confere eventos já assentados contra estados que o serviço observou quando aconteceram. */
internal class PielotSampler(private val context: Context) : AutoCloseable {
    private data class Checkpoint(val wall: Long, val elapsed: Long, val state: ScreenState)

    private var watcher: PielotInterruptions? = null
    private var generation = 0L
    private val checkpoints = ArrayDeque<Checkpoint>()
    private var previous: Checkpoint? = null
    private var anchor: Checkpoint? = null
    private var collector: DeviceDayCollector? = null
    private var owner: LocalAuthorization? = null
    private var zone: ZoneId? = null
    private var recoveredFor: LocalDate? = null

    override fun close() {
        watcher?.close()
        watcher = null
    }

    private fun reset() {
        checkpoints.clear()
        collector = null
        previous = null
        anchor = null
    }

    fun sample(auth: LocalAuthorization?, timezone: ZoneId) {
        if (Build.VERSION.SDK_INT < 28 || auth == null || !SignalInputs.authorized(context, auth) ||
            timezone != ZoneId.systemDefault()
        ) {
            reset()
            close()
            recoveredFor = null
            return
        }
        val watch = watcher ?: runCatching { PielotInterruptions(context) }.getOrNull()
            ?.also { watcher = it } ?: return
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val now = Checkpoint(System.currentTimeMillis(), SystemClock.elapsedRealtime(), when {
            !power.isInteractive -> ScreenState.OFF
            keyguard.isKeyguardLocked -> ScreenState.LOCKED
            else -> ScreenState.UNLOCKED
        })
        val currentGeneration = watch.generation
        val origin = anchor
        val last = checkpoints.lastOrNull() ?: previous
        if (auth !== owner || timezone != zone || currentGeneration != generation ||
            last == null || now.wall - last.wall !in 1..MAX_SAMPLE_GAP_MS ||
            now.elapsed - last.elapsed !in 1..MAX_SAMPLE_GAP_MS || origin == null ||
            abs((now.wall - origin.wall) - (now.elapsed - origin.elapsed)) > MAX_CLOCK_DRIFT_MS
        ) reset()
        if (auth !== owner || timezone != zone || currentGeneration != generation) recoveredFor = null
        owner = auth
        zone = timezone
        generation = currentGeneration
        if (anchor == null) anchor = now
        checkpoints.addLast(now)

        while (checkpoints.first().elapsed <= now.elapsed - PIELOT_EVENT_SETTLE_MS) {
            val end = checkpoints.removeFirst()
            val start = previous
            previous = end
            if (start != null && collector != null) {
                val complete = runCatching {
                    val events = readScreenEvents(context, start.wall, end.wall)
                    check(watch.generation == generation && SignalInputs.authorized(context, auth) &&
                        timezone == ZoneId.systemDefault())
                    collector?.sample(end.wall, events, end.state)
                }.getOrNull()
                if (complete == null || watch.generation != generation) collector = null
                else for (day in complete) SignalInputs.recordCoverage(context, auth, timezone, day)
            }
            if (collector == null && end.state == ScreenState.OFF) {
                collector = DeviceDayCollector(timezone, end.wall)
            }
        }

        val today = Instant.ofEpochMilli(now.wall).atZone(timezone).toLocalDate()
        // Depois do atraso das amostras, confirma a data ao menos uma vez mesmo sem rodada HTTP.
        if (recoveredFor != today && now.wall - today.startMs(timezone) >=
            PIELOT_DAY_SETTLE_MS + PIELOT_EVENT_SETTLE_MS + MAX_SAMPLE_GAP_MS
        ) {
            recoveredFor = today
            SignalInputs.recover(context, auth, timezone, today.minusDays(1), now.wall)
        }
    }
}
