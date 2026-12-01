package com.fluia.fluiagent.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Histórico apenas em memória. Falhas preservam o rascunho para nova tentativa. */
class ChatViewModel(
    private val repository: ChatRepository = LocalChatRepository(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val focusContextProvider: () -> String? = { null },
) : ViewModel() {
    var messages by mutableStateOf<List<ChatMessage>>(emptyList())
        private set
    var draft by mutableStateOf("")
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var suggestionUpgrade: Job? = null

    fun send() {
        val text = draft.trim()
        if (loading || text.isEmpty() || text.length > 4000) return
        val input = (messages + ChatMessage("user", text)).takeLast(20)
        loading = true
        error = null
        viewModelScope.launch {
            try {
                val answer = withContext(ioDispatcher) {
                    // Cada mensagem acompanha um snapshot atualizado do foco.
                    repository.reply(input, focusContextProvider())
                }
                messages = input + answer
                draft = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (outdated: ChatServiceVersionException) {
                error = outdated.message
            } catch (_: Exception) {
                error = "Não foi possível responder. Confira o serviço local e o Ollama no computador e tente novamente."
            } finally {
                loading = false
            }
        }
    }

    /**
     * Mensagem sugerida. Tenta o serviço e, sem conexão, publica a resposta local
     * já configurada para esse texto. Uma mensagem digitada continua em [send].
     */
    fun sendSuggested(text: String, offlineReply: ChatMessage) {
        val clean = text.trim()
        if (loading || suggestionUpgrade?.isActive == true || clean.isEmpty() || clean.length > 4000) return
        val input = (messages + ChatMessage("user", clean)).takeLast(20)
        val shown = input + offlineReply
        messages = shown
        error = null
        // A resposta local já vale. A tentativa no serviço não trava o restante da tela.
        suggestionUpgrade = viewModelScope.launch {
            try {
                val answer = withContext(ioDispatcher) { repository.reply(input, focusContextProvider()) }
                if (messages == shown) messages = input + answer.copy(action = offlineReply.action)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (outdated: ChatServiceVersionException) {
                if (messages == shown) error = outdated.message
            } catch (_: Exception) {
                // Sem conexão, a resposta configurada para essa sugestão permanece.
            }
        }
    }

    fun clear() {
        if (loading) return
        messages = emptyList()
        draft = ""
        error = null
    }
}

/** Gesto discreto, não autenticação: sete toques com no máximo 2 s entre eles. */
class DeveloperTapGate {
    private var count = 0
    private var last = Long.MIN_VALUE
    fun tap(nowMs: Long): Boolean {
        count = if (last == Long.MIN_VALUE || nowMs - last > 2000 || nowMs < last) 1 else count + 1
        last = nowMs
        if (count < 7) return false
        count = 0
        return true
    }
}
