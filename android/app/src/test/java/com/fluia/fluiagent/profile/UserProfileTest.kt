package com.fluia.fluiagent.profile

import org.junit.Assert.*
import org.junit.Test

class UserProfileTest {
    private fun completeAnswers() = profileQuestions.associate { it.id to listOf(it.options.first().id) }

    @Test fun `rascunho e perfil completo preservam respostas e identidade no JSON`() {
        val draft = UserProfile(id = "synthetic", createdAtMs = 100, updatedAtMs = 100)
            .answer(profileQuestions[0].id, profileQuestions[0].options[0].id, now = 200)
        assertEquals(draft, ProfileJson.decode(ProfileJson.encode(draft)))
        assertFalse(draft.completed)
        val completed = draft.copy(answers = completeAnswers()).finish(300)
        assertEquals(completed, ProfileJson.decode(ProfileJson.encode(completed)))
        assertTrue(completed.completed)
    }

    @Test fun `respostas desconhecidas e conclusao incompleta sao rejeitadas`() {
        assertThrows(IllegalArgumentException::class.java) { UserProfile(answers = mapOf("unknown" to listOf("x"))) }
        assertThrows(IllegalArgumentException::class.java) { UserProfile(answers = mapOf("priority" to listOf("unknown"))) }
        assertThrows(IllegalArgumentException::class.java) { UserProfile().finish() }
    }

    @Test fun `editar reabre revisao sem perder outras respostas nem identidade`() {
        val saved = UserProfile(id = "synthetic", answers = completeAnswers(), completed = true,
            createdAtMs = 100, updatedAtMs = 200)
        val edited = saved.answer("priority", "night", now = 150)
        assertEquals(saved.id, edited.id)
        assertEquals(saved.answers.size, edited.answers.size)
        assertEquals(listOf("night"), edited.answers["priority"])
        assertFalse(edited.completed)
        assertEquals(200L, edited.updatedAtMs)
    }

    @Test fun `contas e convidado nao compartilham arquivo nem expoem UID no caminho`() {
        val guest = profileStorageKey("guest")
        val first = profileStorageKey("account:user-a")
        val second = profileStorageKey("account:user-b")
        assertEquals(3, setOf(guest, first, second).size)
        assertTrue(first.matches(Regex("[a-f0-9]{64}")))
        assertEquals(first, profileStorageKey("account:user-a"))
        assertThrows(IllegalArgumentException::class.java) { profileStorageKey("account:") }
    }

    @Test fun `versao futura nao e sobrescrita silenciosamente`() {
        val text = ProfileJson.encode(UserProfile()).replace("\"schemaVersion\":2", "\"schemaVersion\":99")
        assertThrows(IllegalArgumentException::class.java) { ProfileJson.decode(text) }
    }

    @Test fun `migra perfil v1 sem perder identidade conclusao ou datas`() {
        val old = org.json.JSONObject().put("schemaVersion", 1).put("questionnaireVersion", 1)
            .put("id", "legacy").put("completed", true).put("createdAtMs", 100).put("updatedAtMs", 200)
            .put("answers", org.json.JSONObject(profileQuestions.associate { it.id to it.options.first().id }))
        val migrated = ProfileJson.decode(old.toString())
        assertEquals("legacy", migrated.id)
        assertTrue(migrated.completed)
        assertEquals(100L, migrated.createdAtMs)
        assertEquals(200L, migrated.updatedAtMs)
        assertEquals(listOf("study"), migrated.answers["priority"])
        assertEquals(migrated, ProfileJson.decode(ProfileJson.encode(migrated)))
    }

    @Test fun `multiplas escolhas persistem sem aceitar combinacoes contraditorias`() {
        val profile = UserProfile().answer("essential_use", listOf("study", "care"))
        assertEquals(profile, ProfileJson.decode(ProfileJson.encode(profile)))
        for ((key, values) in listOf(
            "essential_use" to listOf("study", "none"),
            "priority" to listOf("study", "study"),
            "priority" to emptyList(),
            "impulse_frequency" to listOf("rarely", "often"),
            "notification_preference" to listOf("cards", "notifications"),
        )) assertThrows(IllegalArgumentException::class.java) { UserProfile().answer(key, values) }
    }

    @Test fun `opcao exclusiva limpa selecao e pode ser substituida`() {
        val question = profileQuestions.first { it.id == "essential_use" }
        assertEquals(listOf("study", "care"), question.toggle(listOf("study"), "care"))
        assertEquals(listOf("none"), question.toggle(listOf("study", "care"), "none"))
        assertEquals(listOf("care"), question.toggle(listOf("none"), "care"))
        assertEquals(emptyList<String>(), question.toggle(listOf("care"), "care"))
    }

    @Test fun `nome preferido opcional persiste localmente e controla o cursor inicial`() {
        val fresh = UserProfile(id = "synthetic", createdAtMs = 100, updatedAtMs = 100)
        assertEquals(0, initialProfileCursor(fresh))

        val named = fresh.withPreferredName("  Niko   Borba  ", now = 150)
        assertEquals("Niko Borba", named.preferredName)
        assertTrue(named.namePromptAnswered)
        assertEquals(1, initialProfileCursor(named))
        assertEquals(named, ProfileJson.decode(ProfileJson.encode(named)))

        val skippedName = fresh.withPreferredName("   ", now = 160)
        assertNull(skippedName.preferredName)
        assertTrue(skippedName.namePromptAnswered)
        assertEquals(1, initialProfileCursor(skippedName))
        assertEquals(skippedName, ProfileJson.decode(ProfileJson.encode(skippedName)))

        val completed = named.copy(answers = completeAnswers()).finish(200)
        assertEquals(totalProfileSteps, initialProfileCursor(completed))
        assertEquals(completed, ProfileJson.decode(ProfileJson.encode(completed)))
    }
}
