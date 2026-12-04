package com.fluia.fluiagent.profile

import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** IDs estáveis desacoplam as respostas dos textos e da futura persistência remota. */
data class ProfileOption(val id: String, val label: String)
data class ProfileQuestion(val id: String, val title: String, val options: List<ProfileOption>)
private fun question(id: String, title: String, vararg options: Pair<String, String>) =
    ProfileQuestion(id, title, options.map { ProfileOption(it.first, it.second) })

val profileQuestions = listOf(
    question("interruption_period", "Em qual momento o celular costuma interromper mais o que você queria fazer?",
        "study_work" to "Durante o estudo ou trabalho", "bedtime" to "À noite, antes de dormir",
        "breaks" to "Nos intervalos do dia", "unknown" to "Ainda não sei"),
    question("priority", "O que você gostaria de priorizar nas próximas semanas?",
        "study" to "Ter mais foco para estudar", "work" to "Ter mais foco no trabalho",
        "night" to "Reduzir o uso à noite", "intentional" to "Reduzir aberturas por impulso",
        "understand" to "Entender meus hábitos"),
    question("essential_use", "Para qual atividade o celular mais precisa continuar disponível?",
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
    val answers: Map<String, String> = emptyMap(),
    val completed: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = createdAtMs,
) {
    init {
        require(id.isNotBlank() && createdAtMs >= 0 && updatedAtMs >= createdAtMs)
        require(answers.all { (key, value) -> profileQuestions.any { q -> q.id == key && q.options.any { it.id == value } } })
        require(!completed || answers.size == profileQuestions.size)
    }
    fun answer(question: String, option: String, now: Long = System.currentTimeMillis()) =
        copy(answers = answers + (question to option), completed = false, updatedAtMs = maxOf(now, updatedAtMs))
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
        .put("schemaVersion", 1).put("questionnaireVersion", 1).put("id", profile.id)
        .put("answers", JSONObject(profile.answers)).put("completed", profile.completed)
        .put("createdAtMs", profile.createdAtMs).put("updatedAtMs", profile.updatedAtMs).toString()
    fun decode(text: String): UserProfile {
        val json = JSONObject(text)
        require(json.getInt("schemaVersion") == 1 && json.getInt("questionnaireVersion") == 1)
        val answers = json.getJSONObject("answers")
        return UserProfile(json.getString("id"), answers.keys().asSequence().associateWith { answers.getString(it) },
            json.getBoolean("completed"), json.getLong("createdAtMs"), json.getLong("updatedAtMs"))
    }
}
