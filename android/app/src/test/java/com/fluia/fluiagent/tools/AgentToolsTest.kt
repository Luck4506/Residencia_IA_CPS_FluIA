package com.fluia.fluiagent.tools

import com.fluia.fluiagent.chat.ChatServiceVersionException
import com.fluia.fluiagent.chat.requireChatProtocol
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Testa efeitos por injeção: não gera notificações nem lê uso real. */
class AgentToolsTest {
    private class Actions : ToolActions {
        var calls = 0
        var args = ""
        override fun notify(message: String, priority: String, app: String?): JSONObject {
            calls++; args = "$message|$priority|$app"; return JSONObject().put("status", "enviada")
        }
        override fun tasks(category: String): JSONObject {
            calls++; args = category; return JSONObject().put("total_encontradas", 0)
        }
        override fun history(app: String, days: Int): JSONObject {
            calls++; args = "$app|$days"; return JSONObject().put("aplicativo", app)
        }
    }

    @Test fun `contrato encaminha parametros e retorna envelope de sucesso`() {
        val actions = Actions()
        val executor = AgentToolExecutor(actions)
        val result = executor.execute("enviar_notificacao", JSONObject().put("mensagem", " Teste "))
        assertTrue(result.getBoolean("sucesso"))
        assertEquals("Teste|media|null", actions.args)
        executor.execute("consultar_tarefas", JSONObject())
        assertEquals("todas", actions.args)
        executor.execute("consultar_historico", JSONObject().put("aplicativo", "com.example.app"))
        assertEquals("com.example.app|7", actions.args)
    }

    @Test fun `argumentos invalidos nao executam efeitos`() {
        val actions = Actions()
        val executor = AgentToolExecutor(actions)
        val invalid = listOf(
            "bloquear_celular" to JSONObject(),
            "enviar_notificacao" to JSONObject().put("mensagem", " "),
            "enviar_notificacao" to JSONObject().put("mensagem", "a").put("prioridade", "urgente"),
            "consultar_tarefas" to JSONObject().put("categoria", "segredos"),
            "consultar_tarefas" to JSONObject().put("arquivo", "/qualquer"),
            "consultar_historico" to JSONObject().put("aplicativo", "Instagram"),
            "consultar_historico" to JSONObject().put("aplicativo", "com.a").put("dias", 0),
            "consultar_historico" to JSONObject().put("aplicativo", "com.a").put("dias", 31),
            "consultar_historico" to JSONObject().put("aplicativo", "com.a").put("dias", 2.5),
        )
        invalid.forEach { (name, args) -> assertFalse(executor.execute(name, args).getBoolean("sucesso")) }
        assertEquals(0, actions.calls)
    }

    @Test fun `permissao negada nao vira sucesso simulado`() {
        val actions = object : ToolActions {
            override fun notify(message: String, priority: String, app: String?): JSONObject = throw ToolUnavailable("Autorize notificações.")
            override fun tasks(category: String) = JSONObject()
            override fun history(app: String, days: Int) = JSONObject()
        }
        val result = AgentToolExecutor(actions).execute("enviar_notificacao", JSONObject().put("mensagem", "Teste"))
        assertFalse(result.getBoolean("sucesso"))
        assertEquals("Autorize notificações.", result.getString("erro"))
    }

    private fun request(body: String, token: String = "token", extra: String = "", length: Int = body.toByteArray().size): ByteArray =
        ("POST /tools/execute HTTP/1.1\r\nAuthorization: Bearer $token\r\n" +
            "Content-Type: application/json\r\nContent-Length: $length\r\n$extra\r\n$body").toByteArray()

    @Test fun `ponte autorizada executa o mesmo contrato`() {
        val actions = Actions()
        val body = """{"nome":"consultar_tarefas","parametros":{"categoria":"estudo"}}"""
        val output = ByteArrayOutputStream()
        ToolHttpProtocol.handle(ByteArrayInputStream(request(body)), output, "token", AgentToolExecutor(actions)::execute)
        assertTrue(output.toString("UTF-8").startsWith("HTTP/1.1 200"))
        assertEquals("estudo", actions.args)
        assertEquals(1, actions.calls)
    }

    @Test fun `token errado body truncado e tamanho excessivo nao executam`() {
        val actions = Actions()
        val body = """{"nome":"consultar_tarefas","parametros":{}}"""
        val requests = listOf(request(body, token = "outro"), request(body, length = 20000),
            request(body, length = body.length + 10), request(body, extra = "Transfer-Encoding: chunked\r\n"))
        requests.forEach {
            val output = ByteArrayOutputStream()
            ToolHttpProtocol.handle(ByteArrayInputStream(it), output, "token", AgentToolExecutor(actions)::execute)
            assertTrue(output.toString("UTF-8").startsWith("HTTP/1.1 4"))
        }
        assertEquals(0, actions.calls)
    }

    @Test fun `ponte antiga do chat e rejeitada explicitamente`() {
        assertThrows(ChatServiceVersionException::class.java) { requireChatProtocol(JSONObject().put("answer", "Estou bem")) }
        assertThrows(ChatServiceVersionException::class.java) { requireChatProtocol(JSONObject().put("protocol_version", 2)) }
        requireChatProtocol(JSONObject().put("protocol_version", 3))
    }
}
