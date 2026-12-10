package com.fluia.fluiagent

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluia.fluiagent.focus.FocusEvent
import com.fluia.fluiagent.focus.FocusEventReader
import com.fluia.fluiagent.localdemo.monitor.UsageWindowCollector
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Leitura real breve e isolada das fixtures, sem enviar dados ao backend. */
@RunWith(AndroidJUnit4::class)
class ScenarioAndroidUsageTest {
    @Test
    fun coletaTransicoesReaisDosAjustesDoAvd() {
        assumeTrue(BuildConfig.LOCAL_SCENARIOS)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val packageName = context.packageName
        val settings = "com.android.settings"
        fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

        shell("am start -W -n $packageName/com.fluia.fluiagent.MainActivity")
        val start = System.currentTimeMillis()
        val result = shell("am start -W -a android.settings.SETTINGS")
        check(result.contains("Status: ok")) { "Os Ajustes do AVD não abriram." }
        SystemClock.sleep(3_000L)
        shell("am start -W -n $packageName/com.fluia.fluiagent.MainActivity")
        SystemClock.sleep(1_000L)
        val end = System.currentTimeMillis()
        val events = FocusEventReader(context).read(start, end)
        assertTrue(events.any { it.packageName == settings && it.kind == FocusEvent.Kind.RESUME })
        assertTrue(events.any { it.packageName == settings && it.kind == FocusEvent.Kind.PAUSE })
        val summary = UsageWindowCollector(end - start, setOf(packageName), start)
            .sample(end, events, available = true)
            .single().apps.single { it.packageName == settings }
        assertTrue(summary.foregroundMs >= 2_000L)
        println("Ajustes do AVD · ${summary.foregroundMs} ms estimados · ${summary.stretches} trecho(s)")
    }
}
