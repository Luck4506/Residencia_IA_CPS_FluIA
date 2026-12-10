package com.fluia.fluiagent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GreetingNameTest {
    @Test
    fun `nome escolhido na conversa prevalece na saudacao tanto em conta quanto em convidado`() {
        val accountGreeting = homeGreeting(
            resolveGreetingName(
                preferredName = "Niko",
                namePromptAnswered = true,
                firebaseSignedIn = true,
                firebaseEmail = "nicholasborba@gmail.com",
            ),
            hour = 20,
        )
        assertEquals("Olá Niko, boa noite!", accountGreeting)

        val guestGreeting = homeGreeting(
            resolveGreetingName(
                preferredName = "Ana",
                namePromptAnswered = true,
                firebaseSignedIn = false,
                firebaseEmail = null,
            ),
            hour = 9,
        )
        assertEquals("Olá Ana, bom dia!", guestGreeting)
    }

    @Test
    fun `preferir nao informar respeita escolha sem cair no prefixo do email`() {
        val resolved = resolveGreetingName(
            preferredName = null,
            namePromptAnswered = true,
            firebaseSignedIn = true,
            firebaseEmail = "nicholasborba@gmail.com",
        )
        assertNull(resolved)
        assertEquals("Olá, boa tarde!", homeGreeting(resolved, hour = 14))
    }

    @Test
    fun `quando perfil foi adiado usa fallback do email apenas se autenticado`() {
        assertEquals(
            "Maria Silva",
            resolveGreetingName(
                preferredName = null,
                namePromptAnswered = false,
                firebaseSignedIn = true,
                firebaseEmail = "maria.silva@exemplo.com",
            ),
        )
        assertNull(
            resolveGreetingName(
                preferredName = null,
                namePromptAnswered = false,
                firebaseSignedIn = false,
                firebaseEmail = "maria.silva@exemplo.com",
            ),
        )
    }
}
