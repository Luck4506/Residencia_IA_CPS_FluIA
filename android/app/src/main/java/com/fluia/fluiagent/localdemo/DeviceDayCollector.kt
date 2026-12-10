package com.fluia.fluiagent.localdemo

import com.fluia.fluiagent.localdemo.monitor.MAX_SAMPLE_GAP_MS
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val MAX_PIELOT_MS = 86_400_000L

internal fun LocalDate.startMs(zone: ZoneId) = atStartOfDay(zone).toInstant().toEpochMilli()

internal enum class ScreenState {
    OFF, LOCKED, UNLOCKED, RELOCKED;

    val measuring: Boolean get() = this == UNLOCKED || this == RELOCKED

    fun after(transition: ScreenTransition): ScreenState = when (transition) {
        ScreenTransition.ON -> if (this == OFF) LOCKED else this
        ScreenTransition.OFF -> OFF
        ScreenTransition.HIDE_KEYGUARD -> if (this == OFF) OFF else UNLOCKED
        ScreenTransition.SHOW_KEYGUARD -> if (measuring) RELOCKED else this
    }

    fun matches(snapshot: ScreenState) = this == snapshot || this == RELOCKED && snapshot == LOCKED
}

internal enum class ScreenTransition { ON, OFF, HIDE_KEYGUARD, SHOW_KEYGUARD }
internal data class ScreenObservation(val at: Long, val transition: ScreenTransition)

/** Evidência local agregada de uma passagem completa pelo dia, antes da conferência retroativa. */
internal data class DeviceDay(
    val date: LocalDate,
    val initial: ScreenState,
    val closing: ScreenState,
    val eventCount: Int,
    val valueMs: Long,
) {
    fun verify(zone: ZoneId, events: List<ScreenObservation>): Long? {
        val start = date.startMs(zone)
        val end = date.plusDays(1).startMs(zone)
        if (end <= start || valueMs !in 0..MAX_PIELOT_MS || eventCount != events.size ||
            !events.orderedWithin(start, end)
        ) return null
        val duration = ScreenDuration(start, initial)
        for (event in events) duration.apply(event)
        duration.advance(end)
        return duration.total.takeIf { it == valueMs && duration.state == closing }
    }
}

private fun List<ScreenObservation>.orderedWithin(start: Long, end: Long): Boolean =
    all { it.at in start until end } && zipWithNext().all { (first, next) -> first.at <= next.at }

private class ScreenDuration(start: Long, initial: ScreenState) {
    var cursor = start
        private set
    var state = initial
        private set
    var total = 0L
        private set
    var count = 0
        private set

    fun advance(to: Long) {
        if (state.measuring) total += to - cursor
        cursor = to
    }

    fun apply(event: ScreenObservation) {
        advance(event.at)
        state = state.after(event.transition)
        count++
    }
}

/** A coleta começa com a tela não interativa. Uma amostra parcial nunca atesta o dia. */
internal class DeviceDayCollector(private val zone: ZoneId, start: Long) {
    private var date = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    private var boundary = date.plusDays(1).startMs(zone)
    private var complete = start == date.startMs(zone)
    private var initial = ScreenState.OFF
    private var duration = ScreenDuration(start, initial)

    fun sample(end: Long, events: List<ScreenObservation>, snapshot: ScreenState): List<DeviceDay>? {
        val start = duration.cursor
        if (end - start !in 1..MAX_SAMPLE_GAP_MS || !events.orderedWithin(start, end)) return null
        val days = mutableListOf<DeviceDay>()

        fun crossMidnightBeforeOrAt(at: Long) {
            if (at < boundary) return
            duration.advance(boundary)
            if (complete) days += DeviceDay(date, initial, duration.state, duration.count, duration.total)
            date = Instant.ofEpochMilli(boundary).atZone(zone).toLocalDate()
            initial = duration.state
            duration = ScreenDuration(boundary, initial)
            boundary = date.plusDays(1).startMs(zone)
            complete = true
        }

        for (event in events) {
            crossMidnightBeforeOrAt(event.at)
            duration.apply(event)
        }
        crossMidnightBeforeOrAt(end)
        duration.advance(end)
        return days.takeIf { duration.state.matches(snapshot) }
    }
}
