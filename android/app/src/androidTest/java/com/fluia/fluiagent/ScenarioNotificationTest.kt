package com.fluia.fluiagent

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.deliverReviewedScenario
import com.fluia.fluiagent.localdemo.monitor.MONITOR_KIND
import com.fluia.fluiagent.localdemo.monitor.LocalMonitorNotifications
import com.fluia.fluiagent.localdemo.monitor.approvedLocalCard
import com.fluia.fluiagent.localdemo.monitor.localAutomaticResponse
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Resposta controlada só para a entrega. A análise e suas RAGs são verificadas pelo backend real. */
@RunWith(AndroidJUnit4::class)
class ScenarioNotificationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun bloqueiaAvisoTardioETocaNaNotificacaoQuandoContinua() {
        assumeTrue(BuildConfig.LOCAL_SCENARIOS)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val manager = activity.getSystemService(NotificationManager::class.java)
        check(manager.areNotificationsEnabled()) { "Autorize notificações no AVD antes da instrumentação." }
        val id = "4d964687-fb54-4bc3-b60e-b8a54326863f"
        val text = "Cartão controlado · teste de entrega"
        val response = JSONObject("""
            {"protocol_version":3,"requestId":"$id","simulado":true,"cenario":true,"teste_monitor":false,
             "status":"ok","reason_code":"aprovada",
             "suggestions":[{"id":"$id","title":"Teste controlado de entrega","body":"$text","motivo":"",
             "refs":["trecho-teste"],"chunkIds":["trecho-teste"],"origin":"android_local","kind":"$MONITOR_KIND"}]}
        """.trimIndent())
        val card = requireNotNull(localAutomaticResponse(response, id, scenario = true).approvedLocalCard(MONITOR_KIND))
        val tapFromShade = InstrumentationRegistry.getArguments().getString("toqueManual") == "true"

        try {
            compose.runOnIdle {
                LocalAdvice.dismissScenario(activity)
                assertTrue(deliverReviewedScenario(activity, card, false, notify = true).contains("sem aviso tardio"))
                assertFalse(manager.activeNotifications.any { it.id == LocalMonitorNotifications.SCENARIO_REVIEW })
                assertTrue(deliverReviewedScenario(activity, card, true, notify = true).contains("aviso enviado"))
                assertTrue(manager.activeNotifications.any { it.id == LocalMonitorNotifications.SCENARIO_REVIEW })
            }
            val notification = manager.activeNotifications.single { it.id == LocalMonitorNotifications.SCENARIO_REVIEW }
            if (tapFromShade) {
                println("FluIA Cenários · notificação de teste pronta para toque no AVD")
            } else {
                notification.notification.contentIntent.send()
            }
            compose.waitUntil(timeoutMillis = if (tapFromShade) 120_000L else 15_000L) {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(text).assertIsDisplayed()
            println("FluIA Cenários · cartão controlado aberto")
            compose.onNodeWithText("Fechar").performClick()
        } finally {
            instrumentation.runOnMainSync {
                LocalAdvice.dismissScenario(activity)
                activity.finish()
            }
        }
    }
}
