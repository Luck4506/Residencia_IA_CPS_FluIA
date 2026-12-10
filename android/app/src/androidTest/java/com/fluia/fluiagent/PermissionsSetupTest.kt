package com.fluia.fluiagent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.fluia.fluiagent.ui.PermissionsSetupScreen
import com.fluia.fluiagent.ui.usageSettingsIntents
import com.fluia.fluiagent.ui.notificationSettingsIntents
import com.fluia.fluiagent.usage.UsageAccessStatus
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** UI sintética: não abre ajustes reais nem coleta estatísticas do emulador. */
class PermissionsSetupTest {
    @get:Rule val compose = createComposeRule()
    private var usageRequests = 0
    private var notificationRequests = 0
    private var networkRequests = 0
    private var continued = 0

    private fun launch() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PermissionsSetupScreen(
                        accessStatus = UsageAccessStatus.DENIED,
                        settingsError = false,
                        notificationsGranted = false,
                        showLocalNetwork = true,
                        localNetworkGranted = false,
                        welcomeCompleted = false,
                        onOpenUsageSettings = { usageRequests++ },
                        onRefreshAccess = {},
                        onRequestNotifications = { notificationRequests++ },
                        onRequestLocalNetwork = { networkRequests++ },
                        onContinue = { continued++ },
                        onBackToMain = {},
                    )
                }
            }
        }
    }

    @Test fun continueDoesNotLaunchThreePermissionsOrBlockUser() {
        launch()
        compose.onNodeWithText("Continuar").performScrollTo().performClick()
        assertEquals(1, continued)
        assertEquals(0, usageRequests + notificationRequests + networkRequests)
    }

    @Test fun usageActionOnlyOpensUsageSettings() {
        launch()
        compose.onNodeWithText("Abrir ajustes do Android").performScrollTo().performClick()
        assertEquals(1, usageRequests)
        assertEquals(0, notificationRequests + networkRequests + continued)
    }

    @Test fun restrictedHelpExplainsAndDoesNotGrantPermission() {
        launch()
        compose.onNodeWithText("Acesso ao uso bloqueado? Veja a ajuda").performScrollTo().performClick()
        compose.onNodeWithText("Acesso especial ao uso").assertIsDisplayed()
        compose.onNodeWithText("Informações do app").assertExists()
        assertEquals(0, usageRequests + notificationRequests)
        compose.onNodeWithText("Voltar").performClick()
        compose.onNodeWithText("Abrir ajustes de notificações").assertExists()
    }

    @Test fun usageSettingsIntentOpensGeneralListWithoutPackageDeepLink() {
        val usage = usageSettingsIntents()
        assertEquals(1, usage.size)
        assertEquals(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS, usage.single().action)
        assertNull(usage.single().data)
        val notifications = notificationSettingsIntents("com.fluia.fluiagent")
        assertEquals("com.fluia.fluiagent", notifications.first().getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
    }
}
