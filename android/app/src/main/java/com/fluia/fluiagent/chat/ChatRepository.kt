package com.fluia.fluiagent.chat

import com.fluia.fluiagent.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.net.URL
import javax.net.ssl.SSLException

data class ChatMessage(
    val role: String,
    val content: String,
    val evidence: String = "",
    /** "sources" mostra o caminho para explicar a sugestão. Não vai para o serviço. */
    val action: String? = null,
)

class ChatServiceVersionException : Exception(
    "Ponte Python desatualizada. Reinicie o servidor com chat_service/.venv/bin/python chat_service/server.py."
)

class ChatUnauthorizedException(
    detail: String = "Acesso não autorizado (401). Entre com a conta Firebase ou confira o token de homologação.",
) : Exception(detail)

class ChatRateLimitException : Exception(
    "Limite temporário de requisições atingido (429). Aguarde alguns instantes e tente novamente."
)

class ChatHttpException(val status: Int, detail: String = "") : Exception(
    when (status) {
        400 -> "Requisição rejeitada pelo serviço (400). Confira o app atualizado e tente novamente."
        503 -> "Serviço de IA indisponível (503)${if (detail.isBlank()) "" else ": $detail"}."
        else -> "Serviço indisponível (HTTP $status)."
    }
)

class ChatNetworkException(kind: String) : Exception(
    when (kind) {
        "timeout" -> "Tempo esgotado ao falar com o serviço. Em homologação no Railway, a primeira chamada após hibernar pode demorar; tente de novo."
        "ssl" -> "Falha de certificado TLS. Confira a data do emulador/aparelho e a URL HTTPS."
        "dns" -> "Não foi possível resolver o endereço do serviço. Confira a conexão de internet do emulador/aparelho."
        else -> "Falha de rede ao falar com o serviço. Confira a conexão e tente novamente."
    }
)

/**
 * Credencial temporária de homologação mantida exclusivamente em RAM.
 * Nunca persiste em disco, SharedPreferences, Bundle ou APK.
 */
class InMemoryChatAuthStore {
    @Volatile
    var token: String = ""
        private set

    fun update(raw: String) {
        val clean = raw.trim()
        require(clean.none { it == '\r' || it == '\n' }) { "Token inválido." }
        token = clean
    }

    fun clear() {
        token = ""
    }
}

internal fun canSendBearerHeader(endpointUrl: String): Boolean {
    val uri = runCatching { URI(endpointUrl) }.getOrNull() ?: return false
    if (uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null) return false
    if (uri.scheme == "https" && !uri.host.isNullOrBlank()) return true
    return uri.scheme == "http" && uri.host in setOf("10.0.2.2", "127.0.0.1", "localhost")
}

internal fun requireChatProtocol(json: JSONObject) {
    if (json.optInt("protocol_version", 0) < 3) throw ChatServiceVersionException()
}

/** Contexto opcional é separado das mensagens e substituído a cada envio. */
fun interface ChatRepository {
    fun reply(messages: List<ChatMessage>): ChatMessage
    fun reply(messages: List<ChatMessage>, focusContext: String?): ChatMessage = reply(messages)
}

/** Ponte local (10.0.2.2) ou endpoint HTTPS configurado no build, com Bearer em memória opcional. */
class LocalChatRepository(
    private val endpointUrl: String = BuildConfig.CHAT_URL,
    private val tokenProvider: () -> String? = { null },
) : ChatRepository {
    override fun reply(messages: List<ChatMessage>): ChatMessage {
        return reply(messages, null)
    }

    override fun reply(messages: List<ChatMessage>, focusContext: String?): ChatMessage {
        val rawToken = tokenProvider()?.trim().orEmpty()
        if (rawToken.isNotEmpty()) {
            require(rawToken.none { it == '\r' || it == '\n' }) { "Token inválido." }
            check(canSendBearerHeader(endpointUrl)) { "Transporte inseguro para credencial Bearer." }
        }
        val remoteHttps = endpointUrl.startsWith("https://")
        val connection = URL(endpointUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            // Railway pode hibernar: HTTPS precisa de margem maior que a ponte local.
            connection.connectTimeout = if (remoteHttps) 30_000 else 5_000
            connection.readTimeout = if (remoteHttps) 120_000 else 120_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (rawToken.isNotEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer $rawToken")
            }
            val history = JSONArray()
            messages.takeLast(20).forEach {
                history.put(JSONObject().put("role", it.role).put("content", it.content))
            }
            try {
                connection.outputStream.use {
                    val payload = JSONObject().put("messages", history)
                    focusContext?.let { context -> payload.put("focus_context", JSONObject(context)) }
                    it.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
                when (val status = connection.responseCode) {
                    200 -> Unit
                    401 -> throw ChatUnauthorizedException(
                        if (rawToken.isEmpty()) {
                            "Acesso não autorizado (401). Nenhuma credencial foi enviada. Entre com Firebase ou aplique o token."
                        } else {
                            "Acesso não autorizado (401). Credencial rejeitada pelo serviço. Saia e entre de novo, ou confira FLUIA_FIREBASE_PROJECT_ID no Railway."
                        }
                    )
                    429 -> throw ChatRateLimitException()
                    else -> {
                        val errBody = runCatching {
                            (connection.errorStream ?: connection.inputStream)
                                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                        }.getOrDefault("")
                        val reason = runCatching {
                            JSONObject(errBody).optString("reason_code").takeIf { it.isNotBlank() }
                        }.getOrNull()
                        throw ChatHttpException(status, reason.orEmpty())
                    }
                }
                val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(response)
                requireChatProtocol(json)
                val answer = json.getString("answer")
                check(answer.isNotBlank())
                val sources = json.getJSONArray("sources")
                val ids = (0 until sources.length()).joinToString(", ") { sources.getString(it) }
                // Recuperado e citado são estados diferentes; nenhum comprova validade científica.
                val cited = json.optJSONArray("cited_sources") ?: JSONArray()
                val citedIds = (0 until cited.length()).map { cited.getString(it) }
                val details = json.optJSONArray("source_details") ?: JSONArray()
                val references = (0 until details.length()).map { details.getJSONObject(it) }
                    .filter { it.optString("id") in citedIds && it.optString("reference").isNotBlank() }
                    .joinToString("\n") { "${it.getString("id")}: ${it.getString("reference")}" }
                val evidence = if (ids.isEmpty()) {
                    "Sem referências recuperadas · ${json.getString("mode")}"
                } else {
                    "${json.getString("mode")} · Recuperados: $ids" +
                        "\nCitados pelo agente: ${citedIds.joinToString().ifEmpty { "nenhum" }}" +
                        "\nBase experimental; referências não verificadas." +
                        if (references.isBlank()) "" else "\n$references"
                }
                return ChatMessage("assistant", answer, evidence)
            } catch (known: ChatUnauthorizedException) {
                throw known
            } catch (known: ChatRateLimitException) {
                throw known
            } catch (known: ChatHttpException) {
                throw known
            } catch (known: ChatServiceVersionException) {
                throw known
            } catch (timeout: SocketTimeoutException) {
                throw ChatNetworkException("timeout")
            } catch (ssl: SSLException) {
                throw ChatNetworkException("ssl")
            } catch (dns: UnknownHostException) {
                throw ChatNetworkException("dns")
            } catch (io: IOException) {
                throw ChatNetworkException("io")
            }
        } finally {
            connection.disconnect()
        }
    }
}
