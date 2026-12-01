package com.fluia.fluiagent.tools

import org.json.JSONObject

/** Contrato de ferramentas de Agente_Acao@0832d05. Só estes nomes são executáveis. */
class AgentToolExecutor(private val actions: ToolActions) {
    fun execute(name: String, parameters: JSONObject): JSONObject = try {
        val allowed = when (name) {
            "enviar_notificacao" -> setOf("mensagem", "prioridade", "aplicativo")
            "consultar_tarefas" -> setOf("categoria")
            "consultar_historico" -> setOf("aplicativo", "dias")
            else -> throw IllegalArgumentException("Ferramenta desconhecida: $name")
        }
        require(parameters.keys().asSequence().all { it in allowed }) { "Parâmetro desconhecido." }
        fun text(key: String, default: String? = null): String {
            val value = if (parameters.has(key)) parameters.get(key) else default
            require(value is String && value.isNotBlank() && value.length <= 1000) { "Informe $key como texto não vazio (até 1000 caracteres)." }
            return value.trim()
        }
        val result = when (name) {
            "enviar_notificacao" -> {
                val priority = text("prioridade", "media").lowercase()
                require(priority in setOf("baixa", "media", "alta")) { "Prioridade: baixa, media ou alta." }
                val app = if (!parameters.has("aplicativo") || parameters.isNull("aplicativo")) null else text("aplicativo")
                actions.notify(text("mensagem"), priority, app)
            }
            "consultar_tarefas" -> {
                val category = text("categoria", "todas").lowercase()
                require(category in setOf("todas", "estudo", "trabalho", "saude")) { "Categoria inválida." }
                actions.tasks(category)
            }
            else -> {
                val app = text("aplicativo")
                require(app.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))) {
                    "No Android, aplicativo deve ser o pacote (ex.: com.android.chrome), não o nome exibido."
                }
                val days = if (!parameters.has("dias")) 7 else {
                    val value = parameters.get("dias")
                    require(value is Int || value is Long) { "dias deve ser inteiro." }
                    val number = (value as Number).toLong()
                    require(number in 1..30) { "dias deve estar entre 1 e 30." }
                    number.toInt()
                }
                actions.history(app, days)
            }
        }
        JSONObject().put("sucesso", true).put("resultado", result).put("erro", JSONObject.NULL)
    } catch (error: IllegalArgumentException) {
        failure(error.message ?: "Parâmetros inválidos.")
    } catch (error: ToolUnavailable) {
        failure(error.message ?: "Ferramenta indisponível.")
    } catch (_: Exception) {
        failure("Não foi possível executar a ferramenta no Android.")
    }
}

fun failure(message: String): JSONObject = JSONObject().put("sucesso", false)
    .put("resultado", JSONObject.NULL).put("erro", message)

class ToolUnavailable(message: String) : Exception(message)

/** Injeção permite testar validação e resultados sem notificações ou dados reais. */
interface ToolActions {
    fun notify(message: String, priority: String, app: String?): JSONObject
    fun tasks(category: String): JSONObject
    fun history(app: String, days: Int): JSONObject
}
