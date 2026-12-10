package com.fluia.fluiagent.ui

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PermissionSettingsTest {
    @Test
    fun `ajustes de uso abrem a lista geral oficial sem deep link package que aciona ECM no One UI`() {
        val specs = usageSettingsSpecs()
        assertEquals(1, specs.size)
        val single = specs.single()
        assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, single.action)
        assertNull(single.packageSchemeUri)
        assertNull(single.appPackageExtra)
    }

    @Test
    fun `ajustes de notificacoes apontam para o proprio pacote com fallback em detalhes do app`() {
        val specs = notificationSettingsSpecs("com.fluia.fluiagent")
        assertEquals(2, specs.size)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, specs[0].action)
        assertEquals("com.fluia.fluiagent", specs[0].appPackageExtra)
        assertNull(specs[0].packageSchemeUri)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, specs[1].action)
        assertEquals("package:com.fluia.fluiagent", specs[1].packageSchemeUri)
    }
}
