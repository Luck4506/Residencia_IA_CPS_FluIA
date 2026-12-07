package com.fluia.fluiagent.ui

import com.fluia.fluiagent.chat.ChatMessage

/** Destino interno quando a sugestão aponta para um ajuste configurável no app. */
enum class SuggestionActionTarget { GOALS, NOTIFICATION_SETTINGS }

/**
 * Sugestão opcional a partir de uma observação de uso e da meta escolhida.
 * Sem observação real, o chamador usa o exemplo da demonstração e marca illustrative.
 * actionTarget é atalho local; cards dos agentes (ainda não ligados) devem reutilizar o mesmo padrão.
 */
internal data class FluiaSuggestion(
    val text: String,
    val illustrative: Boolean,
    val observation: String,
    val relation: String,
    val sourceNote: String,
    val actionLabel: String? = null,
    val actionTarget: SuggestionActionTarget? = null,
)

internal fun buildSuggestion(
    totalMinutes: Int,
    goalMinutes: Int?,
    goalActive: Boolean,
    objective: String?,
    topAppsLabel: String,
    illustrative: Boolean,
): FluiaSuggestion {
    val text = when {
        goalMinutes == null ->
            "Uma possibilidade é definir sua meta diária e usar esse tempo como referência."
        !goalActive ->
            "Sua meta está pausada. Quando quiser, retome-a e escolha uma mudança pequena."
        totalMinutes > goalMinutes ->
            "Se fizer sentido, reserve um intervalo sem celular no próximo período de estudo."
        else ->
            "Se quiser manter esse ritmo, um intervalo sem celular no próximo período de estudo continua sendo uma possibilidade."
    }
    val comparison = if (goalMinutes == null) "Sem meta definida para comparar."
        else goalComparison(totalMinutes, goalMinutes, goalActive)
    val relation = listOfNotNull(objective?.takeIf { it.isNotBlank() }, comparison).joinToString("\n")
    val observation = if (illustrative) {
        "Exemplo desta demonstração: ${minutesLabel(totalMinutes)}. $topAppsLabel"
    } else {
        "Tempo em primeiro plano somado neste aparelho: ${minutesLabel(totalMinutes)}. $topAppsLabel A soma não é uma medição exata de tempo de tela."
    }
    val sourceNote = if (illustrative) {
        "Nenhuma fonte recuperada. Esta sugestão usa o exemplo da demonstração, não uma consulta ao aparelho."
    } else {
        "A observação vem das estatísticas de uso do Android nesta consulta. Nenhuma fonte documental foi recuperada, e a sugestão não é um diagnóstico."
    }
    val (actionLabel, actionTarget) = when {
        goalMinutes == null -> "Definir meta" to SuggestionActionTarget.GOALS
        !goalActive -> "Abrir metas" to SuggestionActionTarget.GOALS
        else -> null to null
    }
    return FluiaSuggestion(text, illustrative, observation, relation, sourceNote, actionLabel, actionTarget)
}

internal val suggestedPrompts = listOf(
    "Como meu uso se compara com minha meta?",
    "Quero organizar melhor meus momentos de estudo.",
    "Que pequena mudança posso experimentar?",
)

/** Resposta local de cada sugestão. Não substitui uma resposta recebida do serviço. */
internal fun offlineCommandReply(
    prompt: String,
    usageLabel: String?,
    comparison: String,
    objective: String,
    suggestionText: String,
    illustrative: Boolean,
): ChatMessage {
    val usageLine = when {
        usageLabel == null -> "Ainda não há consulta de uso neste aparelho."
        illustrative -> "No exemplo, seu uso é de $usageLabel. $comparison"
        else -> "Nesta consulta, o tempo somado é de $usageLabel. $comparison"
    }
    val about = "Sobre seus dados\n$usageLine"
    val (content, action) = when (prompt) {
        suggestedPrompts[0] -> about to null
        suggestedPrompts[1] ->
            "$about\n\nObjetivo: $objective\n\nUma possibilidade\nSe fizer sentido, reserve o próximo período de estudo e deixe o celular fora desse intervalo." to "sources"
        else ->
            "$about\n\nUma possibilidade\n$suggestionText" to "sources"
    }
    return ChatMessage("assistant", content, "Resposta local, sem conexão com o assistente.", action)
}
