package com.fluia.fluiagent.goals

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.time.LocalTime

/** Preferências locais. A meta de dormir é declarada pela pessoa, não inferida do uso. */
data class GoalMonitorSettings(
    val bedtime: String = "",
    val graceMinutes: Int = 5,
    val enabled: Boolean = false,
) {
    init {
        require(bedtime.isBlank() || runCatching { LocalTime.parse(bedtime) }.isSuccess)
        require(graceMinutes in 1..60)
    }
}

/** Guarda configuração e avisos já emitidos sem incluir pacotes ou histórico de uso. */
object GoalMonitorSettingsStore {
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "goal-monitor.json"))

    @Synchronized
    fun read(context: Context): GoalMonitorSettings = runCatching {
        val file = file(context)
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) {
            GoalMonitorSettings()
        } else file.openRead().use { input ->
            val json = JSONObject(input.readBytes().toString(Charsets.UTF_8))
            GoalMonitorSettings(
                bedtime = json.optString("bedtime"),
                graceMinutes = json.optInt("graceMinutes", 5),
                enabled = json.optBoolean("enabled"),
            )
        }
    }.getOrDefault(GoalMonitorSettings())

    @Synchronized
    fun save(context: Context, settings: GoalMonitorSettings) {
        val file = file(context)
        val json = JSONObject().put("bedtime", settings.bedtime)
            .put("graceMinutes", settings.graceMinutes).put("enabled", settings.enabled)
        val output = file.startWrite()
        try {
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    /** Chave por tipo e dia civil: reiniciar o serviço não repete o aviso. */
    @Synchronized
    fun firstAlert(context: Context, kind: String, day: String): Boolean {
        val marker = File(context.noBackupFilesDir, "goal-alert-$kind.txt")
        if (marker.exists() && marker.readText() == day) return false
        marker.writeText(day)
        return true
    }
}
