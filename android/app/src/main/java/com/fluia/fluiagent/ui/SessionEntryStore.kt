package com.fluia.fluiagent.ui

import android.content.Context
import com.fluia.fluiagent.profile.LocalProfileRepository
import org.json.JSONObject
import java.io.File

internal data class StartupSessionDecision(
    val mode: String?,
    val clearLegacyPref: Boolean,
) {
    val entered: Boolean get() = mode != null
    val isGuest: Boolean get() = mode == SessionEntryStore.MODE_GUEST
}

/**
 * Reconcilia o modo de entrada salvo localmente com o estado real do Firebase Auth
 * e evita restaurar sessões fantasmas vindas do Auto Backup do Android após reinstalação.
 */
internal fun resolveStartupSession(
    storedNoBackupMode: String?,
    legacySharedPrefMode: String?,
    firebaseSignedIn: Boolean,
    hasCompletedLocalGuestProfile: Boolean,
): StartupSessionDecision {
    if (firebaseSignedIn) {
        return StartupSessionDecision(
            mode = SessionEntryStore.MODE_ACCOUNT,
            clearLegacyPref = legacySharedPrefMode != null,
        )
    }
    return when (storedNoBackupMode) {
        SessionEntryStore.MODE_GUEST -> StartupSessionDecision(
            mode = SessionEntryStore.MODE_GUEST,
            clearLegacyPref = legacySharedPrefMode != null,
        )
        // Sessão de conta sem login Firebase ativo (ex.: logout ou expiração) volta ao Login.
        SessionEntryStore.MODE_ACCOUNT -> StartupSessionDecision(
            mode = null,
            clearLegacyPref = legacySharedPrefMode != null,
        )
        else -> {
            // Só migra convidado legado se noBackupFilesDir comprovar instalação in-place real.
            val migrated = if (legacySharedPrefMode == SessionEntryStore.MODE_GUEST && hasCompletedLocalGuestProfile) {
                SessionEntryStore.MODE_GUEST
            } else {
                null
            }
            StartupSessionDecision(
                mode = migrated,
                clearLegacyPref = legacySharedPrefMode != null,
            )
        }
    }
}

/**
 * Porta de entrada da sessão: conta Firebase ou uso temporário sem login.
 * Salvo em [Context.getNoBackupFilesDir] para nunca ser restaurado sem credenciais após reinstalação.
 */
object SessionEntryStore {
    private const val LEGACY_PREF = "fluia-session-entry"
    private const val KEY = "mode"
    private const val FILE_NAME = "session-entry.json"
    internal const val MODE_GUEST = "guest"
    internal const val MODE_ACCOUNT = "account"

    fun reconcileOnStart(
        context: Context,
        firebaseSignedIn: Boolean,
    ): Pair<Boolean, Boolean> {
        val file = storeFile(context)
        val stored = readMode(file)
        val legacyPrefs = context.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
        val legacyMode = legacyPrefs.getString(KEY, null)
        val hasGuestProfile = runCatching {
            LocalProfileRepository(context, "guest").read()?.completed == true
        }.getOrDefault(false)

        val decision = resolveStartupSession(
            storedNoBackupMode = stored,
            legacySharedPrefMode = legacyMode,
            firebaseSignedIn = firebaseSignedIn,
            hasCompletedLocalGuestProfile = hasGuestProfile,
        )
        if (decision.clearLegacyPref) {
            legacyPrefs.edit().remove(KEY).commit()
        }
        if (decision.mode != stored) {
            writeMode(file, decision.mode)
        }
        return decision.entered to decision.isGuest
    }

    fun enterAsGuest(context: Context) {
        writeMode(storeFile(context), MODE_GUEST)
    }

    fun enterWithAccount(context: Context) {
        writeMode(storeFile(context), MODE_ACCOUNT)
    }

    fun clear(context: Context) {
        writeMode(storeFile(context), null)
        context.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY)
            .commit()
    }

    private fun storeFile(context: Context): File =
        File(context.noBackupFilesDir, FILE_NAME)

    internal fun readMode(file: File): String? {
        if (!file.exists()) return null
        return runCatching {
            JSONObject(file.readText(Charsets.UTF_8))
                .optString(KEY)
                .takeIf { it == MODE_GUEST || it == MODE_ACCOUNT }
        }.getOrNull()
    }

    internal fun writeMode(file: File, mode: String?) {
        if (mode == null) {
            file.delete()
            return
        }
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(JSONObject().put(KEY, mode).toString(), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(JSONObject().put(KEY, mode).toString(), Charsets.UTF_8)
            temp.delete()
        }
    }
}
