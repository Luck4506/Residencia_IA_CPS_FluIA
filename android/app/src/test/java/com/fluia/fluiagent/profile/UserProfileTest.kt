package com.fluia.fluiagent.profile

import org.junit.Assert.*
import org.junit.Test

class UserProfileTest {
    private fun completeAnswers() = profileQuestions.associate { it.id to it.options.first().id }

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
        assertThrows(IllegalArgumentException::class.java) { UserProfile(answers = mapOf("unknown" to "x")) }
        assertThrows(IllegalArgumentException::class.java) { UserProfile(answers = mapOf("priority" to "unknown")) }
        assertThrows(IllegalArgumentException::class.java) { UserProfile().finish() }
    }

    @Test fun `editar reabre revisao sem perder outras respostas nem identidade`() {
        val saved = UserProfile(id = "synthetic", answers = completeAnswers(), completed = true,
            createdAtMs = 100, updatedAtMs = 200)
        val edited = saved.answer("priority", "night", now = 150)
        assertEquals(saved.id, edited.id)
        assertEquals(saved.answers.size, edited.answers.size)
        assertEquals("night", edited.answers["priority"])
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
        val text = ProfileJson.encode(UserProfile()).replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        assertThrows(IllegalArgumentException::class.java) { ProfileJson.decode(text) }
    }
}
