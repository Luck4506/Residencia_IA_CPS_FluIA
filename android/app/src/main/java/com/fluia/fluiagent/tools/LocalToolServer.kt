package com.fluia.fluiagent.tools

import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID

/**
 * Ponte de desenvolvimento explicitamente ativada, somente em loopback.
 * O computador alcança essa porta por adb forward; não abrimos servidor na LAN.
 * O token muda a cada ativação. Nenhum histórico, comando ou token vai para logs.
 */
class LocalToolServer(private val executor: AgentToolExecutor) : AutoCloseable {
    val token: String = UUID.randomUUID().toString()
    private val server = ServerSocket(8766, 4, InetAddress.getByName("127.0.0.1"))
    @Volatile private var client: Socket? = null
    private val worker = Thread({
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: Exception) { break }
            client = socket
            socket.use {
                it.soTimeout = 5000
                runCatching { ToolHttpProtocol.handle(it.getInputStream(), it.getOutputStream(), token, executor::execute) }
            }
            client = null
        }
    }, "fluia-tools").apply { isDaemon = true; start() }

    override fun close() {
        server.close()
        runCatching { client?.close() }
    }
}

/** HTTP mínimo e limitado para o protótipo, sem dependência de framework web. */
internal object ToolHttpProtocol {
    fun handle(input: InputStream, output: OutputStream, token: String,
               execute: (String, JSONObject) -> JSONObject) {
        fun respond(code: Int, json: JSONObject) {
            val data = json.toString().toByteArray(Charsets.UTF_8)
            output.write(("HTTP/1.1 $code Response\r\nContent-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${data.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n").toByteArray(Charsets.US_ASCII))
            output.write(data)
            output.flush()
        }
        try {
            var budget = 8192
            fun line(): String {
                val bytes = ArrayList<Byte>()
                while (true) {
                    require(--budget >= 0)
                    val byte = input.read()
                    require(byte >= 0)
                    if (byte == 10) return bytes.toByteArray().toString(Charsets.US_ASCII).trimEnd('\r')
                    bytes.add(byte.toByte())
                }
            }
            val request = line().split(' ')
            val headers = mutableMapOf<String, String>()
            while (true) {
                val header = line()
                if (header.isEmpty()) break
                val split = header.indexOf(':')
                require(split > 0)
                val name = header.take(split).lowercase()
                require(name !in headers)
                headers[name] = header.drop(split + 1).trim()
            }
            if (!MessageDigest.isEqual((headers["authorization"] ?: "").toByteArray(), "Bearer $token".toByteArray())) {
                respond(401, failure("Token ausente ou inválido.")); return
            }
            if (request.size != 3 || request[0] != "POST" || request[1] != "/tools/execute") {
                respond(404, failure("Use POST /tools/execute.")); return
            }
            require("transfer-encoding" !in headers)
            require(headers["content-type"]?.substringBefore(';')?.trim() == "application/json")
            val size = headers["content-length"]?.toIntOrNull() ?: 0
            require(size in 1..16384)
            val body = ByteArray(size)
            var read = 0
            while (read < size) {
                val count = input.read(body, read, size - read)
                require(count > 0)
                read += count
            }
            val json = JSONObject(body.toString(Charsets.UTF_8))
            require(json.keys().asSequence().all { it in setOf("nome", "parametros") })
            require(json.get("nome") is String)
            respond(200, execute(json.getString("nome"), json.getJSONObject("parametros")))
        } catch (_: Exception) {
            runCatching { respond(400, failure("Requisição inválida ou incompleta.")) }
        }
    }
}
