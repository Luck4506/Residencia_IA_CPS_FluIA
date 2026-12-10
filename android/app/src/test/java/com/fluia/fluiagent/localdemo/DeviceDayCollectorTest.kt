package com.fluia.fluiagent.localdemo

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceDayCollectorTest {
    private val utc = ZoneOffset.UTC
    private val date = LocalDate.parse("2026-12-10")
    private val midnight = date.startMs(utc)
    private val nextDay = date.plusDays(1).startMs(utc)

    private fun event(at: Long, transition: ScreenTransition) = ScreenObservation(at, transition)

    private fun collect(
        zone: ZoneId, day: LocalDate, events: List<ScreenObservation>, finish: Long,
    ): List<DeviceDay> {
        val start = day.startMs(zone)
        val collector = DeviceDayCollector(zone, start)
        var state = ScreenState.OFF
        val days = mutableListOf<DeviceDay>()
        var cursor = start
        while (cursor < finish) {
            val end = minOf(cursor + 15_000, finish)
            val changes = events.filter { it.at in cursor until end }
            for (change in changes) state = state.after(change.transition)
            val snapshot = if (state == ScreenState.RELOCKED) ScreenState.LOCKED else state
            days += checkNotNull(collector.sample(end, changes, snapshot))
            cursor = end
        }
        return days
    }

    @Test fun countsFromUnlockToNonInteractiveEvenIfRelocked() {
        val events = listOf(
            event(midnight + 3_000, ScreenTransition.ON),
            event(midnight + 5_000, ScreenTransition.HIDE_KEYGUARD),
            event(midnight + 12_000, ScreenTransition.SHOW_KEYGUARD),
            event(midnight + 25_000, ScreenTransition.OFF),
        )
        val proof = collect(utc, date, events, nextDay).single()
        assertEquals(20_000L, proof.valueMs)
        assertEquals(20_000L, proof.verify(utc, events))
        assertNull(proof.verify(utc, events.drop(1)))
        assertNull(proof.verify(utc, events + event(nextDay - 1, ScreenTransition.ON)))
        assertNull(proof.verify(utc, events.map { if (it == events.last()) it.copy(at = it.at + 1) else it }))
    }

    @Test fun splitsAnActiveSessionAtMidnightAndUsesHalfOpenDays() {
        val events = listOf(
            event(nextDay - 20_000, ScreenTransition.ON),
            event(nextDay - 10_000, ScreenTransition.HIDE_KEYGUARD),
            event(nextDay, ScreenTransition.SHOW_KEYGUARD),
            event(nextDay + 7_000, ScreenTransition.OFF),
        )
        val proofs = collect(utc, date, events, date.plusDays(2).startMs(utc))
        assertEquals(listOf(10_000L, 7_000L), proofs.map { it.valueMs })
        assertEquals(10_000L, proofs[0].verify(utc, events.take(2)))
        assertNull(proofs[0].verify(utc, events.take(3)))
        assertEquals(7_000L, proofs[1].verify(utc, events.drop(2)))
    }

    @Test fun zeroNeedsCoverageAndDayBoundariesFollowTheDeviceZone() {
        val zone = ZoneId.of("America/New_York")
        val dst = LocalDate.parse("2026-03-08")
        val start = dst.startMs(zone)
        val end = dst.plusDays(1).startMs(zone)
        assertEquals(23 * 3_600_000L, end - start)
        val proof = collect(zone, dst, emptyList(), end).single()
        assertEquals(0L, proof.verify(zone, emptyList()))

        val partial = DeviceDayCollector(utc, nextDay - 15_000)
        assertEquals(emptyList<DeviceDay>(), partial.sample(nextDay, emptyList(), ScreenState.OFF))
        val gap = DeviceDayCollector(utc, midnight)
        assertNull(gap.sample(midnight + 60_000, emptyList(), ScreenState.OFF))
        assertNull(gap.sample(midnight + 15_000, emptyList(), ScreenState.UNLOCKED))
    }

    @Test fun payloadContainsOnlyThePreviousCivilDatesAndDistinguishesZeroFromMissing() {
        val history = pielotHistory(date) { when (it) {
            date -> 90_000L
            date.minusDays(6) -> 0L
            else -> null
        } }.getJSONArray("historico")
        assertEquals(7, history.length())
        for (i in 0..6) {
            val row = history.getJSONObject(i)
            assertEquals(setOf("data", "uso_total_minutos"), row.keys().asSequence().toSet())
            assertEquals(date.minusDays(6L - i).toString(), row.getString("data"))
        }
        assertFalse(history.getJSONObject(0).isNull("uso_total_minutos"))
        assertEquals(0.0, history.getJSONObject(0).getDouble("uso_total_minutos"), 0.0)
        org.junit.Assert.assertTrue(history.getJSONObject(1).isNull("uso_total_minutos"))
        assertEquals(1.5, history.getJSONObject(6).getDouble("uso_total_minutos"), 0.0)
    }
}
