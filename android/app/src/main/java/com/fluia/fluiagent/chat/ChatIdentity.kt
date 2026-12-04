package com.fluia.fluiagent.chat

import com.fluia.fluiagent.BuildConfig

/**
 * Identidade de homologação para o chat remoto.
 * Não persiste conversas; Firebase Auth (quando ativo) só autentica a chamada HTTPS.
 */
interface ChatIdentity {
    val available: Boolean
    val signedIn: Boolean
    val uid: String? get() = null
    val email: String?
    suspend fun signIn(email: String, password: String)
    suspend fun signOut()
    /** Bearer atual (ID token Firebase ou null). Chamado em thread de IO. */
    fun bearerToken(): String?
    /** Flag visual do ID token; autorização da API permanece no servidor. */
    fun developerRole(): Boolean = false
}

object DisabledChatIdentity : ChatIdentity {
    override val available: Boolean = false
    override val signedIn: Boolean = false
    override val email: String? = null
    override suspend fun signIn(email: String, password: String) {
        error("Firebase Auth não está habilitado neste APK. Adicione google-services.json.")
    }
    override suspend fun signOut() = Unit
    override fun bearerToken(): String? = null
}

fun defaultChatIdentity(): ChatIdentity {
    if (!BuildConfig.FIREBASE_AUTH_ENABLED) return DisabledChatIdentity
    return try {
        Class.forName("com.fluia.fluiagent.chat.FirebaseChatIdentity")
            .getDeclaredConstructor()
            .newInstance() as ChatIdentity
    } catch (error: Throwable) {
        // Falha de empacotamento/init: a UI ainda precisa avisar, não sumir o login.
        object : ChatIdentity {
            override val available: Boolean = true
            override val signedIn: Boolean = false
            override val email: String? = null
            override suspend fun signIn(email: String, password: String) {
                throw IllegalStateException(
                    "Firebase Auth não inicializou neste APK (${error.javaClass.simpleName}). Reinstale após o google-services.json."
                )
            }
            override suspend fun signOut() = Unit
            override fun bearerToken(): String? = null
        }
    }
}
