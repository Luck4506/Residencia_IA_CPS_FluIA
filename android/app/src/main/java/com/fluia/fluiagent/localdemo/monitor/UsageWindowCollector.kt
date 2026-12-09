package com.fluia.fluiagent.localdemo.monitor

import com.fluia.fluiagent.focus.FocusEvent
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

internal const val MONITOR_SAMPLE_MS = 15_000L
internal const val MAX_SAMPLE_GAP_MS = 45_000L
internal const val CHECK_INTERVAL_MS = 30_000L
private const val MAX_CONTINUOUS_MS = 24 * 60 * 60_000L
private const val MAX_APPS_PER_WINDOW = 3

internal data class ObservedApp(
    val packageName: String, val foregroundMs: Long, val longestContinuousMs: Long, val stretches: Int,
)
internal data class OngoingUsage(val packageName: String, val since: Long)
internal data class UsageWindow(
    val since: Long, val until: Long, val apps: List<ObservedApp>, val ongoing: OngoingUsage?,
)
internal data class MonitorReading(val startedAt: Long, val ongoing: OngoingUsage?)

internal fun UsageWindow.continuesAfter(reading: MonitorReading?, responseAt: Long): Boolean {
    val principal = apps.maxByOrNull { it.foregroundMs }?.packageName
    return reading != null && reading.startedAt > responseAt &&
        ongoing != null && ongoing.packageName == principal && ongoing == reading.ongoing
}

internal data class QuietHours(val start: LocalTime, val end: LocalTime, val zone: ZoneId) {
    fun covers(now: Instant): Boolean {
        val time = now.atZone(zone).toLocalTime()
        return if (start < end) time >= start && time < end else time >= start || time < end
    }
}

/** Soma os intervalos observados por app. Conserva a retomada ativa na fronteira da janela. */
internal class UsageWindowCollector(
    private val intervalMs: Long,
    private val ignoredPackages: Set<String>,
    start: Long,
) {
    private var windowStart = start
    private var cursor = start
    var foreground: OngoingUsage? = null
        private set
    private val totals = mutableMapOf<String, ObservedApp>()
    private val lastStarts = mutableMapOf<String, Long>()

    fun sample(end: Long, events: List<FocusEvent>, available: Boolean): List<UsageWindow> {
        if (end <= cursor || end - cursor > MAX_SAMPLE_GAP_MS) {
            // A lacuna não prova nem uso nem sua ausência. Recomeça a medir após ela.
            resetAt(end)
            return emptyList()
        }
        if (!available) foreground = null
        val completed = mutableListOf<UsageWindow>()
        if (available) {
            events.asSequence().filter { it.atMs in cursor until end }.sortedBy { it.atMs }.forEach { event ->
                advance(event.atMs, completed)
                val pkg = event.packageName
                when (event.kind) {
                    FocusEvent.Kind.RESUME -> {
                        if (pkg == null || pkg in ignoredPackages) foreground = null
                        else if (pkg != foreground?.packageName) foreground = OngoingUsage(pkg, event.atMs)
                    }
                    FocusEvent.Kind.PAUSE -> if (pkg == foreground?.packageName) foreground = null
                    FocusEvent.Kind.RESET -> foreground = null
                }
            }
        }
        advance(end, completed)
        return completed
    }

    private fun resetAt(end: Long) {
        cursor = end
        windowStart = end
        foreground = null
        totals.clear()
        lastStarts.clear()
    }

    private fun advance(end: Long, completed: MutableList<UsageWindow>) {
        while (cursor < end) {
            val boundary = windowStart + intervalMs
            val next = minOf(end, boundary)
            foreground?.let { (pkg, start) ->
                val previous = totals[pkg]
                val newStretch = if (lastStarts.put(pkg, start) == start) 0 else 1
                totals[pkg] = ObservedApp(
                    pkg, (previous?.foregroundMs ?: 0L) + next - cursor,
                    maxOf(previous?.longestContinuousMs ?: 0L, (next - start).coerceAtMost(MAX_CONTINUOUS_MS)),
                    (previous?.stretches ?: 0) + newStretch,
                )
            }
            cursor = next
            if (cursor == boundary) {
                val apps = totals.values.sortedByDescending { it.foregroundMs }.take(MAX_APPS_PER_WINDOW)
                if (apps.isNotEmpty()) {
                    val ongoing = foreground?.takeIf { current -> apps.any { it.packageName == current.packageName } }
                    completed += UsageWindow(windowStart, boundary, apps, ongoing)
                }
                windowStart = boundary
                totals.clear()
                lastStarts.clear()
            }
        }
    }
}
