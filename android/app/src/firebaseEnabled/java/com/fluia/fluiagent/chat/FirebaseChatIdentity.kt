package com.fluia.fluiagent.chat

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ExecutionException

/** Contas no Firebase Authentication; nenhum histórico de chat é gravado aqui. */
class FirebaseChatIdentity(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) : ChatIdentity {
    override val available: Boolean = true
    override val signedIn: Boolean get() = auth.currentUser != null
    override val email: String? get() = auth.currentUser?.email

    override suspend fun signIn(email: String, password: String) {
        val cleanEmail = email.trim()
        require(cleanEmail.isNotEmpty() && password.isNotEmpty()) { "Informe e-mail e senha." }
        try {
            auth.signInWithEmailAndPassword(cleanEmail, password).await()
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
        auth.signOut()
    }

    override fun bearerToken(): String? {
        val user = auth.currentUser ?: return null
        return try {
            // Bloqueante: o ViewModel já chama o repositório em Dispatchers.IO.
            com.google.android.gms.tasks.Tasks.await(user.getIdToken(false)).token
        } catch (_: Exception) {
            null
        }
    }
}
