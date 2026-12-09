package com.fluia.fluiagent.localdemo.monitor

import com.fluia.fluiagent.focus.FocusEvent
import com.fluia.fluiagent.focus.FocusEvent.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

class UsageWindowCollectorTest {
    @Test
    fun quietWindowNeedsNoRequestAndCommonUsageStillCloses() {
        val collector = UsageWindowCollector(30_000, emptySet(), 0)
        assertTrue(collector.sample(15_000, emptyList(), true).isEmpty())
        assertTrue(collector.sample(30_000, emptyList(), true).isEmpty())
        assertTrue(collector.sample(45_000, listOf(
            FocusEvent(32_000, "com.example.app", Kind.RESUME),
            FocusEvent(32_600, "com.example.app", Kind.PAUSE),
        ), true).isEmpty())
        val ordinary = collector.sample(60_000, emptyList(), true).single()
        assertEquals(UsageWindow(30_000, 60_000, listOf(ObservedApp("com.example.app", 600, 600, 1)), null), ordinary)
    }

    @Test
    fun keepsContinuityAcrossWindowAndCountsSwapsWithoutMergingSeparateVisits() {
        val collector = UsageWindowCollector(30_000, emptySet(), 0)
        collector.sample(15_000, listOf(FocusEvent(2_000, "com.example.a", Kind.RESUME)), true)
        val first = collector.sample(30_000, emptyList(), true).single()
        assertEquals(ObservedApp("com.example.a", 28_000, 28_000, 1), first.apps.single())
        collector.sample(45_000, emptyList(), true)
        val next = collector.sample(60_000, listOf(
            FocusEvent(46_000, "com.example.b", Kind.RESUME),
            FocusEvent(55_000, "com.example.a", Kind.RESUME),
        ), true).single()
        assertEquals(listOf(
            ObservedApp("com.example.a", 21_000, 44_000, 2),
            ObservedApp("com.example.b", 9_000, 9_000, 1),
        ), next.apps)
    }

    @Test
    fun pauseNeutralAndKnownGapsEndContinuity() {
        val neutral = "com.example.launcher"
        val collector = UsageWindowCollector(30_000, setOf(neutral), 0)
        collector.sample(15_000, listOf(
            FocusEvent(1_000, "com.example.app", Kind.RESUME),
            FocusEvent(3_000, neutral, Kind.RESUME),
        ), true)
        assertEquals(2_000L, collector.sample(30_000, emptyList(), true).single().apps.single().foregroundMs)
        collector.sample(45_000, listOf(FocusEvent(31_000, "com.example.app", Kind.RESUME)), true)
        assertTrue(collector.sample(100_000, emptyList(), false).isEmpty())
        assertTrue(collector.sample(130_000, emptyList(), true).isEmpty())
    }

    @Test
    fun delayedResponseRequiresNewReadingOfSameUse() {
        val ongoing = OngoingUsage("com.example.app", 100)
        val window = UsageWindow(0, 30_000, listOf(ObservedApp("com.example.app", 29_900, 29_900, 1)), ongoing)
        val responseAt = 42_000L
        assertFalse(window.continuesAfter(MonitorReading(40_000L, ongoing), responseAt))
        assertFalse(window.continuesAfter(MonitorReading(45_000L, null), responseAt))
        assertFalse(window.continuesAfter(MonitorReading(45_000L, ongoing.copy(since = 44_000)), responseAt))
        assertTrue(window.continuesAfter(MonitorReading(45_000L, ongoing), responseAt))
        val other = OngoingUsage("com.example.other", 29_000)
        assertFalse(window.copy(ongoing = other).continuesAfter(MonitorReading(45_000L, other), responseAt))
    }

    @Test
    fun quietHoursCrossMidnightInTheirOwnZone() {
        val quiet = QuietHours(LocalTime.of(23, 0), LocalTime.of(7, 0), ZoneId.of("America/Sao_Paulo"))
        assertTrue(quiet.covers(Instant.parse("2026-12-09T06:00:00Z")))
        assertFalse(quiet.covers(Instant.parse("2026-12-09T10:00:00Z")))
    }
}
