package com.fluia.fluiagent.chat

import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/** Contas no Firebase Authentication; nenhum histórico de chat é gravado aqui. */
class FirebaseChatIdentity : ChatIdentity {
    override val available: Boolean = true

    private fun auth(): FirebaseAuth = FirebaseAuth.getInstance()

    override val signedIn: Boolean
        get() = runCatching { auth().currentUser != null }.getOrDefault(false)

    override val uid: String?
        get() = runCatching { auth().currentUser?.uid }.getOrNull()

    override val email: String?
        get() = runCatching { auth().currentUser?.email }.getOrNull()

    override suspend fun signIn(email: String, password: String) {
        val cleanEmail = email.trim()
        require(cleanEmail.isNotEmpty() && password.isNotEmpty()) { "Informe e-mail e senha." }
        try {
            auth().signInWithEmailAndPassword(cleanEmail, password).await()
        } catch (error: Exception) {
            val root = (error as? ExecutionException)?.cause ?: error
            val code = (root as? FirebaseAuthException)?.errorCode
            throw IllegalStateException(
                when (code) {
                    "ERROR_INVALID_EMAIL" -> "E-mail inválido."
                    "ERROR_USER_NOT_FOUND", "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" ->
                        "E-mail ou senha incorretos."
                    "ERROR_USER_DISABLED" -> "Conta desativada."
                    "ERROR_NETWORK_REQUEST_FAILED" -> "Falha de rede no login. Confira a conexão."
                    else -> "Não foi possível entrar. Confira e-mail, senha e o projeto Firebase."
                }
            )
        }
    }

    override suspend fun signOut() {
        runCatching { auth().signOut() }
    }

    override fun developerRole(): Boolean {
        val user = auth().currentUser ?: return false
        return Tasks.await(user.getIdToken(true), 20, TimeUnit.SECONDS).claims["developer"] == true
    }

    override fun bearerToken(): String? {
        val user = runCatching { auth().currentUser }.getOrNull() ?: return null
        return try {
            // Bloqueante: o ViewModel já chama o repositório em Dispatchers.IO.
            val fresh = Tasks.await(user.getIdToken(false), 20, TimeUnit.SECONDS).token
            if (!fresh.isNullOrBlank()) return fresh
            Tasks.await(user.getIdToken(true), 20, TimeUnit.SECONDS).token
        } catch (_: Exception) {
            null
        }
    }
}
