package com.fluia.fluiagent

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.fluia.fluiagent.localdemo.DeviceDay
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.LocalDemoSettings
import com.fluia.fluiagent.localdemo.ScreenObservation
import com.fluia.fluiagent.localdemo.ScreenState
import com.fluia.fluiagent.localdemo.ScreenTransition
import com.fluia.fluiagent.localdemo.SignalInputs
import com.fluia.fluiagent.localdemo.replayScreenEvents
import com.fluia.fluiagent.localdemo.startMs
import com.fluia.fluiagent.profile.UserProfile
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Só roda no APK descartável. Os eventos históricos usados no teste são fictícios. */
class PielotRecoveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val profile = UserProfile()
    private val settings = LocalDemoSettings(analyze = true, pielot = true)
    private val zone = ZoneId.systemDefault()
    private val last = Instant.now().atZone(zone).toLocalDate().minusDays(2)
    private val observedAt = last.plusDays(1).startMs(zone)
    private val now = System.currentTimeMillis()

    private fun shell(command: String) {
        val result = instrumentation.uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(result).bufferedReader().use { it.readText() }
    }

    private fun usage(mode: String) = shell("appops set ${context.packageName} GET_USAGE_STATS $mode")

    @Before fun prepare() {
        assumeTrue(BuildConfig.LOCAL_MONITOR_CHECK)
        SignalInputs.clear(context)
        usage("allow")
        LocalAdvice.configure(context, profile, settings)
    }

    @After fun restore() {
        if (!BuildConfig.LOCAL_MONITOR_CHECK) return
        LocalAdvice.configure(context, null, null)
        SignalInputs.clear(context)
        usage("default")
    }

    @Test fun recoversOnlyCoveredDatesAndKeepsTheVerifiedTotal() {
        val auth = checkNotNull(LocalAdvice.authorization)
        val preserved = last.minusDays(4)
        val zero = last.minusDays(2)
        val incomplete = last.minusDays(1)
        val prefs = context.getSharedPreferences("pielot_daily", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().putString("profile", auth.profile).putString("zone", zone.id)
            .putLong(preserved.toString(), 60_000).commit())
        for (date in listOf(preserved, zero, incomplete, last)) {
            val hasUsage = date == last || date == incomplete
            SignalInputs.recordCoverage(context, auth, zone, DeviceDay(
                date, ScreenState.OFF, ScreenState.OFF, if (hasUsage) 3 else 0, if (hasUsage) 60_000 else 0,
            ))
        }
        var reads = 0
        SignalInputs.recover(context, auth, zone, last, now) { start, end ->
            reads++
            if (start == last.startMs(zone)) {
                assertTrue(start + 60_000 < end)
                listOf(
                    ScreenObservation(start, ScreenTransition.ON),
                    ScreenObservation(start, ScreenTransition.HIDE_KEYGUARD),
                    ScreenObservation(start + 60_000, ScreenTransition.OFF),
                )
            } else emptyList()
        }
        val payload = JSONObject()
        SignalInputs.addPielot(context, auth, payload, observedAt, zone)
        val history = payload.getJSONObject("pielot_android").getJSONArray("historico")
        assertEquals(3, reads)
        assertEquals(1.0, history.getJSONObject(2).getDouble("uso_total_minutos"), 0.0)
        assertEquals(0.0, history.getJSONObject(4).getDouble("uso_total_minutos"), 0.0)
        assertTrue(history.getJSONObject(5).isNull("uso_total_minutos"))
        assertEquals(1.0, history.getJSONObject(6).getDouble("uso_total_minutos"), 0.0)

        SignalInputs.recordCoverage(context, auth, zone, DeviceDay(last, ScreenState.OFF, ScreenState.OFF, 0, 0))
        SignalInputs.recover(context, auth, zone, last, now) { _, _ -> error("Não deve consultar de novo") }
        val next = JSONObject()
        SignalInputs.addPielot(context, auth, next, observedAt, zone)
        assertEquals(payload.toString(), next.toString())
    }

    @Test fun respectsPielotDenialAndAndroidRevocationDuringRecovery() {
        val auth = checkNotNull(LocalAdvice.authorization)
        SignalInputs.recordCoverage(context, auth, zone, DeviceDay(last, ScreenState.OFF, ScreenState.OFF, 0, 0))
        var reads = 0
        SignalInputs.recover(context, auth, zone, last, now) { _, _ ->
            usage("ignore")
            reads++
            emptyList()
        }
        val denied = JSONObject()
        SignalInputs.addPielot(context, auth, denied, observedAt, zone)
        assertFalse(denied.has("pielot_android"))
        usage("allow")
        LocalAdvice.configure(context, profile, settings.copy(pielot = false))
        val revoked = checkNotNull(LocalAdvice.authorization)
        SignalInputs.recover(context, revoked, zone, last, now) { _, _ ->
            reads++
            emptyList()
        }
        SignalInputs.addPielot(context, revoked, denied, observedAt, zone)
        assertFalse(denied.has("pielot_android"))
        assertEquals(1, reads)
    }

    @Test fun readsRealScreenTransitionsFromTheIsolatedEmulator() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        SystemClock.sleep(1_000)
        val start = System.currentTimeMillis()
        shell("input keyevent KEYCODE_SLEEP")
        SystemClock.sleep(1_000)
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        SystemClock.sleep(2_000)
        val transitions = replayScreenEvents(context, start, System.currentTimeMillis()).map { it.transition }
        val sleep = transitions.indexOf(ScreenTransition.OFF)
        assertTrue(transitions.toString(), sleep >= 0 && ScreenTransition.ON in transitions.drop(sleep + 1))
    }
}
