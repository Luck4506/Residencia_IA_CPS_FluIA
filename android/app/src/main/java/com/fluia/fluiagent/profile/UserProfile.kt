package com.fluia.fluiagent.profile

import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** IDs estáveis desacoplam as respostas dos textos e da futura persistência remota. */
data class ProfileOption(val id: String, val label: String)
data class ProfileQuestion(val id: String, val title: String, val options: List<ProfileOption>) {
    val multiple: Boolean get() = id !in setOf("impulse_frequency", "notification_preference")
    private val exclusive = setOf("unknown", "none", "later", "information")

    fun accepts(values: List<String>): Boolean = values.isNotEmpty() &&
        values.distinct().size == values.size && values.all { value -> options.any { it.id == value } } &&
        (values.size == 1 || (multiple && values.none { it in exclusive }))

    /** Respostas como "não sei" substituem escolhas concretas e vice-versa. */
    fun toggle(selected: List<String>, option: String): List<String> {
        require(options.any { it.id == option })
        return when {
            option in selected -> selected - option
            !multiple || option in exclusive -> listOf(option)
            else -> (selected.filterNot { it in exclusive } + option)
        }
    }
}
private fun question(id: String, title: String, vararg options: Pair<String, String>) =
    ProfileQuestion(id, title, options.map { ProfileOption(it.first, it.second) })

val profileQuestions = listOf(
    question("interruption_period", "Em quais momentos o celular costuma interromper o que você queria fazer?",
        "study_work" to "Durante o estudo ou trabalho", "bedtime" to "À noite, antes de dormir",
        "breaks" to "Nos intervalos do dia", "unknown" to "Ainda não sei"),
    question("priority", "O que você gostaria de priorizar nas próximas semanas?",
        "study" to "Ter mais foco para estudar", "work" to "Ter mais foco no trabalho",
        "night" to "Reduzir o uso à noite", "intentional" to "Reduzir aberturas por impulso",
        "understand" to "Entender meus hábitos"),
    question("essential_use", "Para quais atividades o celular precisa continuar disponível?",
        "study" to "Estudo", "work" to "Trabalho", "care" to "Comunicação e cuidado de outras pessoas",
        "none" to "Não tenho uma atividade específica", "later" to "Prefiro definir depois"),
    question("impulse_frequency", "Com que frequência você percebe que abriu um aplicativo sem ter planejado?",
        "rarely" to "Raramente", "sometimes" to "Às vezes", "often" to "Frequentemente",
        "unknown" to "Ainda não sei"),
    question("support_type", "Que tipo de ajuda você gostaria de receber?",
        "goal" to "Um lembrete do meu objetivo", "break" to "Uma sugestão de pausa",
        "organize" to "Uma dica para organizar meu uso", "information" to "Apenas informações sobre meu uso"),
    question("availability", "Há alguma necessidade que as sugestões devem respeitar?",
        "reachable" to "Preciso estar disponível para contatos importantes",
        "apps" to "Preciso manter apps de estudo ou trabalho acessíveis",
        "none" to "Nenhuma necessidade específica por enquanto", "later" to "Prefiro definir depois"),
    question("notification_preference", "Como prefere acompanhar as sugestões?",
        "cards" to "Apenas dentro do aplicativo", "notifications" to "Também gostaria de notificações",
        "later" to "Quero decidir depois"),
)

/** Perfil declarado, não diagnóstico nem configuração automática de metas/monitor. */
data class UserProfile(
    val id: String = UUID.randomUUID().toString(),
    val answers: Map<String, List<String>> = emptyMap(),
    val completed: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = createdAtMs,
) {
    init {
        require(id.isNotBlank() && createdAtMs >= 0 && updatedAtMs >= createdAtMs)
        require(answers.all { (key, value) -> profileQuestions.any { q -> q.id == key && q.accepts(value) } })
        require(!completed || answers.size == profileQuestions.size)
    }
    fun answer(question: String, option: String, now: Long = System.currentTimeMillis()) =
        answer(question, listOf(option), now)
    fun answer(question: String, options: List<String>, now: Long = System.currentTimeMillis()) =
        copy(answers = answers + (question to options.toList()), completed = false, updatedAtMs = maxOf(now, updatedAtMs))
    fun finish(now: Long = System.currentTimeMillis()) = copy(completed = true, updatedAtMs = maxOf(now, updatedAtMs))
}

/** Conta e convidado têm arquivos separados; nunca usamos e-mail como identidade. */
fun profileStorageKey(scope: String): String {
    require(scope == "guest" || (scope.startsWith("account:") && scope.length > 8))
    return MessageDigest.getInstance("SHA-256").digest(scope.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

object ProfileJson {
    fun encode(profile: UserProfile): String = JSONObject()
        .put("schemaVersion", 2).put("questionnaireVersion", 2).put("id", profile.id)
        .put("answers", JSONObject(profile.answers)).put("completed", profile.completed)
        .put("createdAtMs", profile.createdAtMs).put("updatedAtMs", profile.updatedAtMs).toString()
    fun decode(text: String): UserProfile {
        val json = JSONObject(text)
        val version = json.getInt("schemaVersion")
        require(version in 1..2 && json.getInt("questionnaireVersion") == version)
        val answers = json.getJSONObject("answers")
        return UserProfile(json.getString("id"), answers.keys().asSequence().associateWith { key ->
            if (version == 1) listOf(answers.getString(key))
            else answers.getJSONArray(key).let { values -> List(values.length()) { values.getString(it) } }
        },
            json.getBoolean("completed"), json.getLong("createdAtMs"), json.getLong("updatedAtMs"))
    }
}
