package com.fluia.fluiagent.chat

import com.fluia.fluiagent.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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

internal fun requireChatProtocol(json: JSONObject) {
    if (json.optInt("protocol_version", 0) < 3) throw ChatServiceVersionException()
}

/** Contexto opcional é separado das mensagens e substituído a cada envio. */
fun interface ChatRepository {
    fun reply(messages: List<ChatMessage>): ChatMessage
    fun reply(messages: List<ChatMessage>, focusContext: String?): ChatMessage = reply(messages)
}

/** Ponte de desenvolvimento: 10.0.2.2 aponta para o computador do emulador. */
class LocalChatRepository : ChatRepository {
    override fun reply(messages: List<ChatMessage>): ChatMessage {
        return reply(messages, null)
    }

    override fun reply(messages: List<ChatMessage>, focusContext: String?): ChatMessage {
        val connection = URL(BuildConfig.CHAT_URL).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 120_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val history = JSONArray()
            messages.takeLast(20).forEach {
                history.put(JSONObject().put("role", it.role).put("content", it.content))
            }
            connection.outputStream.use {
                val payload = JSONObject().put("messages", history)
                focusContext?.let { context -> payload.put("focus_context", JSONObject(context)) }
                it.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            check(connection.responseCode == 200) { "Serviço local indisponível." }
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
        } finally {
            connection.disconnect()
        }
    }
}
