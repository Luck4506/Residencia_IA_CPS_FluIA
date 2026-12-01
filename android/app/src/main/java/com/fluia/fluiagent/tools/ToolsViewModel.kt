package com.fluia.fluiagent.tools

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ToolsState(val busy: Boolean = false, val result: String = "", val bridgeToken: String? = null)

/** Mantém a ponte durante rotação. Encerrar o app/processo não deixa serviço oculto. */
class ToolsViewModel(app: Application) : AndroidViewModel(app) {
    private val executor = AgentToolExecutor(AndroidToolActions(app))
    private val mutable = MutableStateFlow(ToolsState())
    val state = mutable.asStateFlow()
    private var server: LocalToolServer? = null

    fun execute(name: String, parameters: JSONObject) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { executor.execute(name, parameters).toString(2) }
                mutable.value = mutable.value.copy(result = result)
            } finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }

    fun toggleBridge() {
        if (mutable.value.busy) return
        if (server != null) {
            server?.close()
            server = null
            mutable.value = mutable.value.copy(bridgeToken = null, result = "Ponte desativada.")
            return
        }
        if (getApplication<Application>().applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            mutable.value = mutable.value.copy(result = "A ponte ADB só está disponível no APK debug.")
            return
        }
        mutable.value = mutable.value.copy(busy = true)
        viewModelScope.launch {
            try {
                // Atribui dentro da operação: onCleared fecha mesmo se houver cancelamento.
                withContext(Dispatchers.IO) { server = LocalToolServer(executor) }
                mutable.value = mutable.value.copy(bridgeToken = server?.token, result = "Ponte ativa em 127.0.0.1:8766 no Android.")
            } catch (cancelled: CancellationException) {
                server?.close(); server = null
                throw cancelled
            } catch (_: Exception) {
                mutable.value = mutable.value.copy(result = "Não foi possível abrir a porta 8766. Confira se já existe outra ponte ativa.")
            } finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }

    override fun onCleared() {
        server?.close()
        super.onCleared()
    }
}
