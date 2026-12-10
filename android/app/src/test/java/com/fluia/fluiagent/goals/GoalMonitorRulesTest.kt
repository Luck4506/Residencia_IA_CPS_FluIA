package com.fluia.fluiagent.goals

import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalMonitorRulesTest {
    private fun at(value: String) = ZonedDateTime.parse(value)

    @Test fun bedtimeWindowCrossesMidnightAndKeepsPreviousCivilDay() {
        val window = bedtimeWindow(at("2026-12-11T01:00:00-03:00[America/Sao_Paulo]"), LocalTime.of(22, 0))!!
        assertEquals("2026-12-10", window.first.toLocalDate().toString())
        assertEquals(6, window.second.hour)
        assertNull(bedtimeWindow(at("2026-12-11T07:00:00-03:00[America/Sao_Paulo]"), LocalTime.of(22, 0)))
    }

    @Test fun thresholdsUseObservedMinutesOnly() {
        assertFalse(bedtimeExceeded(299_999, 5))
        assertTrue(bedtimeExceeded(300_000, 5))
        assertFalse(dailyGoalExceeded(180 * 60_000L, 180))
        assertTrue(dailyGoalExceeded(180 * 60_000L + 1, 180))
    }
}
