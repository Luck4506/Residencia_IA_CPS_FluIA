package com.fluia.fluiagent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StartupSessionReconciliationTest {
    @Test fun `conta ativa no Firebase sempre entra como conta e limpa preferencia legada`() {
        val decision = resolveStartupSession(
            storedNoBackupMode = null,
            legacySharedPrefMode = "guest",
            firebaseSignedIn = true,
            hasCompletedLocalGuestProfile = false,
        )
        assertTrue(decision.entered)
        assertFalse(decision.isGuest)
        assertEquals(SessionEntryStore.MODE_ACCOUNT, decision.mode)
        assertTrue(decision.clearLegacyPref)
    }

    @Test fun `modo conta sem login Firebase ativo volta para a tela de login`() {
        val fromNoBackup = resolveStartupSession(
            storedNoBackupMode = SessionEntryStore.MODE_ACCOUNT,
            legacySharedPrefMode = null,
            firebaseSignedIn = false,
            hasCompletedLocalGuestProfile = true,
        )
        assertFalse(fromNoBackup.entered)
        assertNull(fromNoBackup.mode)

        val fromAutoBackup = resolveStartupSession(
            storedNoBackupMode = null,
            legacySharedPrefMode = SessionEntryStore.MODE_ACCOUNT,
            firebaseSignedIn = false,
            hasCompletedLocalGuestProfile = false,
        )
        assertFalse(fromAutoBackup.entered)
        assertNull(fromAutoBackup.mode)
        assertTrue(fromAutoBackup.clearLegacyPref)
    }

    @Test fun `convidado legado restaurado pelo Auto Backup sem perfil local volta para o login`() {
        val restored = resolveStartupSession(
            storedNoBackupMode = null,
            legacySharedPrefMode = SessionEntryStore.MODE_GUEST,
            firebaseSignedIn = false,
            hasCompletedLocalGuestProfile = false,
        )
        assertFalse(restored.entered)
        assertNull(restored.mode)
        assertTrue(restored.clearLegacyPref)
    }

    @Test fun `convidado legado em atualizacao in-place com perfil local concluido e preservado`() {
        val inPlace = resolveStartupSession(
            storedNoBackupMode = null,
            legacySharedPrefMode = SessionEntryStore.MODE_GUEST,
            firebaseSignedIn = false,
            hasCompletedLocalGuestProfile = true,
        )
        assertTrue(inPlace.entered)
        assertTrue(inPlace.isGuest)
        assertEquals(SessionEntryStore.MODE_GUEST, inPlace.mode)
        assertTrue(inPlace.clearLegacyPref)
    }

    @Test fun `welcome restaurado pelo Auto Backup sem dados locais nao pula permissoes`() {
        assertFalse(
            resolveStartupWelcomeCompleted(
                storedNoBackupCompleted = null,
                legacySharedPrefCompleted = true,
                hasLocalInstallEvidence = false,
            ),
        )
        assertTrue(
            resolveStartupWelcomeCompleted(
                storedNoBackupCompleted = null,
                legacySharedPrefCompleted = true,
                hasLocalInstallEvidence = true,
            ),
        )
        assertTrue(
            resolveStartupWelcomeCompleted(
                storedNoBackupCompleted = true,
                legacySharedPrefCompleted = false,
                hasLocalInstallEvidence = false,
            ),
        )
    }

    @Test fun `persistencia local de sessao e welcome grava e limpa fora de SharedPreferences`() {
        val dir = Files.createTempDirectory("fluia-session-test").toFile()
        try {
            val sessionFile = dir.resolve("session-entry.json")
            assertNull(SessionEntryStore.readMode(sessionFile))
            SessionEntryStore.writeMode(sessionFile, SessionEntryStore.MODE_GUEST)
            assertEquals(SessionEntryStore.MODE_GUEST, SessionEntryStore.readMode(sessionFile))
            SessionEntryStore.writeMode(sessionFile, null)
            assertFalse(sessionFile.exists())

            val welcomeFile = dir.resolve("welcome-state.json")
            assertNull(WelcomeStore.readCompleted(welcomeFile))
            WelcomeStore.writeCompleted(welcomeFile, true)
            assertEquals(true, WelcomeStore.readCompleted(welcomeFile))
        } finally {
            dir.deleteRecursively()
        }
    }
}
