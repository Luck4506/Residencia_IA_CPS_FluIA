package com.fluia.fluiagent.localdemo

import android.content.Context
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.localdemo.monitor.FOCUS_RECOMMENDATION
import com.fluia.fluiagent.localdemo.monitor.MONITOR_RECOMMENDATION
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

/** A chave é fornecida por adb run-as apenas ao pacote de debug pareado. */
internal class LocalDemoClient(private val context: Context) {
    private val keyFile = File(context.noBackupFilesDir, "fluia-local-key")

    fun paired(): Boolean = keyFile.isFile

    fun analyze(path: String, profileId: String, payload: JSONObject): JSONObject {
        require(path == MONITOR_RECOMMENDATION || path == FOCUS_RECOMMENDATION)
        return post(path, profileId, payload)
    }

    fun post(path: String, profileId: String, payload: JSONObject = JSONObject()): JSONObject {
        check(BuildConfig.LOCAL_DEMO)
        val key = keyFile
            .takeIf { it.isFile }?.readText()?.trim()
            ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
            ?: throw LocalDemoFailure("Conecte esta instalação ao Mac com o comando de pareamento.")
        val connection = URL("http://127.0.0.1:${BuildConfig.LOCAL_DEMO_PORT}$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = if (path.startsWith("/recommendations/local")) 300_000 else 10_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer $key")
            val body = payload.put("perfilId", profileId).toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            when (connection.responseCode) {
                200 -> return JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                401 -> throw LocalDemoFailure("O pareamento expirou. Pareie o app novamente com o Mac.")
                403 -> throw LocalDemoFailure("Revise as autorizações da análise em Privacidade.")
                400 -> throw LocalDemoFailure("Confira a meta, a data e as preferências antes de tentar novamente.")
                else -> throw LocalDemoFailure("O servidor local não concluiu o pedido. Tente novamente.")
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal class LocalDemoFailure(message: String) : Exception(message)
