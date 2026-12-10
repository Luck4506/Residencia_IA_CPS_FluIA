package com.fluia.fluiagent.ui

import android.content.Context
import com.fluia.fluiagent.profile.LocalProfileRepository
import org.json.JSONObject
import java.io.File

internal fun resolveStartupWelcomeCompleted(
    storedNoBackupCompleted: Boolean?,
    legacySharedPrefCompleted: Boolean,
    hasLocalInstallEvidence: Boolean,
): Boolean = when {
    storedNoBackupCompleted != null -> storedNoBackupCompleted
    legacySharedPrefCompleted && hasLocalInstallEvidence -> true
    else -> false
}

/**
 * A apresentação com pedidos de permissão acontece uma vez por instalação real.
 * Salva em [Context.getNoBackupFilesDir] para não pular permissões após reinstalação com Auto Backup.
 */
object WelcomeStore {
    private const val LEGACY_PREF = "fluia-welcome"
    private const val KEY = "completed"
    private const val FILE_NAME = "welcome-state.json"

    fun isCompleted(
        context: Context,
        firebaseSignedIn: Boolean = false,
        firebaseUid: String? = null,
    ): Boolean {
        val file = storeFile(context)
        val stored = readCompleted(file)
        val legacyPrefs = context.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
        val legacyCompleted = legacyPrefs.getBoolean(KEY, false)
        val hasLocalEvidence = runCatching {
            val accountDone = if (firebaseSignedIn && !firebaseUid.isNullOrBlank()) {
                LocalProfileRepository(context, "account:$firebaseUid").read()?.completed == true
            } else false
            val guestDone = LocalProfileRepository(context, "guest").read()?.completed == true
            val hasGoal = File(context.noBackupFilesDir, "daily-goal.json").exists()
            accountDone || guestDone || hasGoal
        }.getOrDefault(false)

        val resolved = resolveStartupWelcomeCompleted(
            storedNoBackupCompleted = stored,
            legacySharedPrefCompleted = legacyCompleted,
            hasLocalInstallEvidence = hasLocalEvidence,
        )
        if (legacyPrefs.contains(KEY)) {
            legacyPrefs.edit().remove(KEY).commit()
        }
        if (stored == null && resolved) {
            writeCompleted(file, true)
        }
        return resolved
    }

    fun complete(context: Context) {
        writeCompleted(storeFile(context), true)
    }

    private fun storeFile(context: Context): File =
        File(context.noBackupFilesDir, FILE_NAME)

    internal fun readCompleted(file: File): Boolean? {
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            if (json.has(KEY)) json.getBoolean(KEY) else null
        }.getOrNull()
    }

    internal fun writeCompleted(file: File, completed: Boolean) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(JSONObject().put(KEY, completed).toString(), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(JSONObject().put(KEY, completed).toString(), Charsets.UTF_8)
            temp.delete()
        }
    }
}
