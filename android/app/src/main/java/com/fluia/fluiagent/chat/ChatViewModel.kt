package com.fluia.fluiagent.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluia.fluiagent.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Histórico e credenciais de homologação apenas em memória (salvo sessão Firebase no SDK). */
class ChatViewModel(
    repository: ChatRepository? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val focusContextProvider: () -> String? = { null },
    val endpointUrl: String = BuildConfig.CHAT_URL,
    private val identity: ChatIdentity = defaultChatIdentity(),
) : ViewModel() {
    private val authStore = InMemoryChatAuthStore()
    private val usesDefaultHttpRepository = repository == null
    private val activeRepository: ChatRepository =
        repository ?: LocalChatRepository(
            endpointUrl = endpointUrl,
            tokenProvider = {
                identity.bearerToken()?.takeIf { it.isNotBlank() }
                    ?: authStore.token.takeIf { it.isNotBlank() }
            },
        )

    val isRemoteEndpoint: Boolean = endpointUrl.startsWith("https://")
    val firebaseAvailable: Boolean = identity.available
    var firebaseSignedIn by mutableStateOf(identity.signedIn)
        private set
    var firebaseUid by mutableStateOf(identity.uid)
        private set
    var firebaseEmail by mutableStateOf(identity.email)
        private set
    var developerRole by mutableStateOf(false)
        private set
    var developerChatEnabled by mutableStateOf(true)
        private set
    val showDeveloperChat: Boolean
        get() = firebaseSignedIn && developerRole && developerChatEnabled
    private var roleRefresh: Job? = null

    fun updateDeveloperChatEnabled(enabled: Boolean) {
        if (developerRole && firebaseSignedIn) developerChatEnabled = enabled
    }

    fun refreshDeveloperRole() {
        if (authBusy || roleRefresh?.isActive == true) return
        refreshAuthState()
        developerRole = false
        if (!firebaseSignedIn) return
        roleRefresh = viewModelScope.launch {
            developerRole = try {
                withContext(ioDispatcher) { identity.developerRole() } && identity.signedIn
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { false }
        }
    }

    var hasAuthToken by mutableStateOf(false)
        private set
    var authRequired by mutableStateOf(isRemoteEndpoint && !identity.signedIn)
        private set
    var messages by mutableStateOf<List<ChatMessage>>(emptyList())
        private set
    var draft by mutableStateOf("")
    var loading by mutableStateOf(false)
        private set
    var authBusy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var suggestionUpgrade: Job? = null

    private fun refreshAuthState() {
        firebaseSignedIn = identity.signedIn
        if (!firebaseSignedIn) developerRole = false
        firebaseUid = identity.uid
        firebaseEmail = identity.email
        hasAuthToken = authStore.token.isNotEmpty() || firebaseSignedIn
        authRequired = isRemoteEndpoint && !hasAuthToken
    }

    /** Mesma credencial do chat, para outros POSTs autenticados (recomendações). */
    fun apiBearer(): String? =
        identity.bearerToken()?.takeIf { it.isNotBlank() }
            ?: authStore.token.takeIf { it.isNotBlank() }

    /** Recomendações pessoais exigem a identidade Firebase, sem fallback técnico. */
    fun recommendationsBearer(): String? {
        val expectedUid = firebaseUid ?: return null
        if (!identity.signedIn || identity.uid != expectedUid) return null
        val token = identity.bearerToken()
        return token?.takeIf { identity.signedIn && identity.uid == expectedUid }
    }

    fun setAuthToken(raw: String) {
        val clean = raw.trim()
        if (clean.any { it == '\r' || it == '\n' }) {
            error = "Formato de token inválido."
            return
        }
        authStore.update(clean)
        refreshAuthState()
        if (hasAuthToken) error = null
    }

    fun clearAuthToken() {
        authStore.clear()
        refreshAuthState()
    }

    fun signIn(email: String, password: String) {
        if (authBusy || loading || !identity.available) return
        authBusy = true
        error = null
        viewModelScope.launch {
            try {
                roleRefresh?.cancel()
                developerRole = false
                withContext(ioDispatcher) { identity.signIn(email, password) }
                refreshAuthState()
                developerRole = withContext(ioDispatcher) { identity.developerRole() } && identity.signedIn
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                error = err.message ?: "Falha no login."
                refreshAuthState()
            } finally {
                authBusy = false
            }
        }
    }

    fun signOut() {
        if (authBusy || loading) return
        authBusy = true
        roleRefresh?.cancel()
        developerRole = false
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) { identity.signOut() }
            } catch (_: Exception) {
            } finally {
                refreshAuthState()
                authBusy = false
            }
        }
    }

    private fun missingRemoteAuth(): Boolean =
        isRemoteEndpoint && usesDefaultHttpRepository && !hasAuthToken && !firebaseSignedIn

    fun send() {
        val text = draft.trim()
        if (loading || authBusy || text.isEmpty() || text.length > 4000) return
        refreshAuthState()
        if (missingRemoteAuth()) {
            authRequired = true
            error = if (firebaseAvailable) {
                "Entre com sua conta do time ou informe o token de homologação antes de enviar."
            } else {
                "Informe o token de homologação em memória antes de enviar ao serviço HTTPS."
            }
            return
        }
        val input = (messages + ChatMessage("user", text)).takeLast(20)
        loading = true
        error = null
        viewModelScope.launch {
            try {
                if (firebaseSignedIn && usesDefaultHttpRepository) {
                    val token = withContext(ioDispatcher) { identity.bearerToken() }
                    if (token.isNullOrBlank()) {
                        error = "Conta conectada, mas o ID token Firebase não foi obtido. Saia, entre de novo e confira a rede."
                        return@launch
                    }
                }
                val answer = withContext(ioDispatcher) {
                    // Cada mensagem acompanha um snapshot atualizado do foco.
                    activeRepository.reply(input, focusContextProvider())
                }
                messages = input + answer
                draft = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (outdated: ChatServiceVersionException) {
                error = outdated.message
            } catch (unauthorized: ChatUnauthorizedException) {
                authRequired = true
                error = unauthorized.message
            } catch (rateLimited: ChatRateLimitException) {
                error = rateLimited.message
            } catch (http: ChatHttpException) {
                error = http.message
            } catch (network: ChatNetworkException) {
                error = network.message
            } catch (_: Exception) {
                error = if (isRemoteEndpoint) {
                    "Não foi possível responder. Confira a conexão HTTPS, a autenticação e a disponibilidade do serviço."
                } else {
                    "Não foi possível responder. Confira o serviço local e o Ollama no computador e tente novamente."
                }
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
        if (loading || authBusy || suggestionUpgrade?.isActive == true || clean.isEmpty() || clean.length > 4000) return
        val input = (messages + ChatMessage("user", clean)).takeLast(20)
        val shown = input + offlineReply
        messages = shown
        error = null
        refreshAuthState()
        if (missingRemoteAuth()) return
        // A resposta local já vale. A tentativa no serviço não trava o restante da tela.
        suggestionUpgrade = viewModelScope.launch {
            try {
                val answer = withContext(ioDispatcher) { activeRepository.reply(input, focusContextProvider()) }
                if (messages == shown) messages = input + answer.copy(action = offlineReply.action)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (outdated: ChatServiceVersionException) {
                if (messages == shown) error = outdated.message
            } catch (unauthorized: ChatUnauthorizedException) {
                authRequired = true
                if (messages == shown) error = unauthorized.message
            } catch (http: ChatHttpException) {
                if (messages == shown) error = http.message
            } catch (network: ChatNetworkException) {
                if (messages == shown) error = network.message
            } catch (_: Exception) {
                // Sem conexão, a resposta configurada para essa sugestão permanece.
            }
        }
    }

    fun clear() {
        if (loading || authBusy) return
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
