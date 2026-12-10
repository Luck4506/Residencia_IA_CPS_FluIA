package com.fluia.fluiagent.goals

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Meta diária pessoal, independente da demonstração e da sessão de foco. */
data class DailyGoal(val minutes: Int, val objective: String, val active: Boolean = true) {
    init {
        require(minutes in 30..480)
        require(objective.isNotBlank() && objective.length <= 200)
    }
}

/** Mesma leitura para a tela e o monitor; nenhum dado de uso é gravado aqui. */
internal fun readDailyGoal(context: Context): DailyGoal? {
    val file = AtomicFile(File(context.noBackupFilesDir, "daily-goal.json"))
    if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
    return file.openRead().use {
        val json = JSONObject(it.readBytes().toString(Charsets.UTF_8))
        DailyGoal(json.getInt("minutes"), json.getString("objective"), json.getBoolean("active"))
    }
}

class DailyGoalViewModel(application: Application) : AndroidViewModel(application) {
    private val file = AtomicFile(File(application.noBackupFilesDir, "daily-goal.json"))
    var goal by mutableStateOf<DailyGoal?>(null)
        private set
    var busy by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    init {
        viewModelScope.launch {
            try {
                goal = withContext(Dispatchers.IO) {
                    readDailyGoal(application)
                }
            } catch (_: Exception) { error = "Não foi possível ler a meta salva. Você pode definir uma nova meta." }
            finally { busy = false }
        }
    }

    fun save(value: DailyGoal) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val json = JSONObject().put("minutes", value.minutes)
                        .put("objective", value.objective).put("active", value.active)
                    val output = file.startWrite()
                    try {
                        output.write(json.toString().toByteArray(Charsets.UTF_8))
                        file.finishWrite(output)
                    } catch (failure: Exception) { file.failWrite(output); throw failure }
                }
                goal = value
                error = null
            } catch (_: Exception) { error = "Não foi possível salvar a meta. Tente novamente." }
            finally { busy = false }
        }
    }

    fun delete() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    file.delete()
                    check(!file.baseFile.exists())
                }
                goal = null
                error = null
            } catch (_: Exception) { error = "Não foi possível excluir a meta." }
            finally { busy = false }
        }
    }
}
