package com.fluia.fluiagent.focus

import android.content.Context
import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Dois JSONs privados, fora de backup. AtomicFile protege cada arquivo contra
 * escrita parcial. O relatório contém uma cópia da configuração da sessão,
 * portanto editar o próximo objetivo não reinterpreta uso já observado.
 */
class FocusStore private constructor(context: Context) {
    private val directory = File(context.noBackupFilesDir, "focus").apply { mkdirs() }
    private val configFile = AtomicFile(File(directory, "configuracao.json"))
    private val usageFile = AtomicFile(File(directory, "uso.json"))
    private val mutable = MutableStateFlow(load())
    val state = mutable.asStateFlow()

    private fun load(): FocusState = try {
        val raw = if (configFile.baseFile.exists()) read(configFile) else null
        val config = raw?.let { configFromJson(it) } ?: FocusConfig()
        val validationArmed = raw?.let { validationArmedFromJson(it) } ?: false
        // Padrão inicial no disco, sem armar validação nem iniciar sessão.
        if (!configFile.baseFile.exists()) write(configFile, config.toJson(validationArmed = false))
        val session = if (usageFile.baseFile.exists()) sessionFromJson(read(usageFile)) else null
        // Processo novo não significa monitor ativo: não retomamos coleta após morte/reboot.
        val restored = session?.let {
            if (it.status == "ativo") it.copy(status = "interrompido", message = "Processo encerrado. Inicie uma nova sessão para monitorar.") else it
        }
        if (restored != session && restored != null) write(usageFile, restored.toJson())
        FocusState(
            config = config,
            session = restored,
            configSaved = configFile.baseFile.exists(),
            validationArmed = validationArmed,
        )
    } catch (_: Exception) {
        FocusState(error = "Não foi possível ler os JSONs locais. Revise e salve a configuração antes de iniciar.")
    }

    private fun read(file: AtomicFile): JSONObject = file.openRead().use {
        JSONObject(it.readBytes().toString(Charsets.UTF_8))
    }

    private fun write(file: AtomicFile, json: JSONObject) {
        val output = file.startWrite()
        try {
            output.write(json.toString(2).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    @Synchronized fun saveConfig(config: FocusConfig, armValidation: Boolean = true) {
        check(mutable.value.session?.status != "ativo") { "Encerre a sessão antes de editar." }
        write(configFile, config.toJson(validationArmed = armValidation))
        // Nova ativação descarta relatório encerrado/interrompido para permitir outra sessão.
        val previous = mutable.value.session
        if (armValidation && previous != null && previous.status != "ativo") {
            usageFile.delete()
            mutable.value = mutable.value.copy(
                config = config,
                session = null,
                error = null,
                configSaved = true,
                validationArmed = true,
            )
            return
        }
        mutable.value = mutable.value.copy(
            config = config,
            error = null,
            configSaved = true,
            validationArmed = armValidation,
        )
    }

    @Synchronized fun setValidationArmed(armed: Boolean) {
        check(mutable.value.session?.status != "ativo") { "Encerre a sessão antes de alterar a validação." }
        val config = mutable.value.config
        write(configFile, config.toJson(validationArmed = armed))
        mutable.value = mutable.value.copy(
            config = config,
            error = null,
            configSaved = true,
            validationArmed = armed,
        )
    }

    @Synchronized fun update(session: FocusSession) {
        write(usageFile, session.toJson())
        mutable.value = mutable.value.copy(session = session, error = null)
    }

    /** Uma leitura tardia não reativa sessão encerrada pelo ciclo de vida. */
    @Synchronized fun record(session: FocusSession): Boolean {
        val current = mutable.value.session
        if (current?.id != session.id || current.status != "ativo") return false
        update(session)
        return true
    }

    @Synchronized fun error(message: String) {
        mutable.value = mutable.value.copy(error = message)
    }

    @Synchronized fun interrupted(message: String) {
        val session = mutable.value.session?.copy(status = "interrompido", message = message)
        // Mesmo sem espaço em disco, a UI não deve continuar dizendo "ativo".
        if (session != null) runCatching { write(usageFile, session.toJson()) }
        mutable.value = mutable.value.copy(session = session, error = message)
    }

    @Synchronized fun deleteUsage() {
        check(mutable.value.session?.status != "ativo")
        usageFile.delete()
        mutable.value = mutable.value.copy(session = null, error = null)
    }

    companion object {
        @Volatile private var instance: FocusStore? = null
        fun get(context: Context): FocusStore = instance ?: synchronized(this) {
            instance ?: FocusStore(context.applicationContext).also { instance = it }
        }
    }
}
