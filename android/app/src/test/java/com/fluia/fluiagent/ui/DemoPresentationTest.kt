package com.fluia.fluiagent.ui

import org.junit.Assert.*
import org.junit.Test

class DemoPresentationTest {
    @Test fun totalsMatchVisibleAppsAndWeeklyAverage() {
        assertEquals(200, demoApps.sumOf { it.second })
        assertEquals(185, demoWeek.sum() / demoWeek.size)
        assertEquals(demoApps.sumOf { it.second }, demoWeek.last())
    }
    @Test fun comparisonRespectsPausedAndChangedGoals() {
        assertTrue(goalComparison(200, 180, true).startsWith("20 min acima"))
        assertTrue(goalComparison(200, 240, true).startsWith("40 min abaixo"))
        assertTrue(goalComparison(200, 200, true).contains("no tempo"))
        assertTrue(goalComparison(200, 180, false).contains("pausada"))
    }
}
