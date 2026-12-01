package com.fluia.fluiagent.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*

/** Falhas não criam falas fictícias e duplo toque não duplica requisições. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun `envia uma vez preserva historico e limpa conversa`() = runTest {
        var calls = 0
        val vm = ChatViewModel({ input ->
            calls++
            assertEquals("Oi", input.last().content)
            ChatMessage("assistant", "Olá")
        }, dispatcher)
        assertEquals(0, calls)
        vm.draft = "Oi"
        vm.send()
        vm.send()
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(2, vm.messages.size)
        assertEquals("", vm.draft)
        vm.clear()
        assertTrue(vm.messages.isEmpty())
    }

    @Test fun `sugestao sem conexao publica a resposta local e o servico substitui se responder`() = runTest {
        val offline = ChatMessage("assistant", "Sobre seus dados", action = "sources")
        val failing = ChatViewModel({ throw java.io.IOException() }, dispatcher)
        failing.sendSuggested("Que pequena mudança posso experimentar?", offline)
        assertEquals("Sobre seus dados", failing.messages.last().content)
        advanceUntilIdle()
        assertEquals("Sobre seus dados", failing.messages.last().content)
        assertNull(failing.error)

        val connected = ChatViewModel({ ChatMessage("assistant", "Resposta do serviço") }, dispatcher)
        connected.sendSuggested("Que pequena mudança posso experimentar?", offline)
        assertEquals("Sobre seus dados", connected.messages.last().content)
        advanceUntilIdle()
        assertEquals("Resposta do serviço", connected.messages.last().content)
    }

    @Test fun `erro mantem rascunho sem inventar resposta`() = runTest {
        val vm = ChatViewModel({ throw java.io.IOException() }, dispatcher)
        vm.draft = "Quero focar"
        vm.send()
        advanceUntilIdle()
        assertFalse(vm.loading)
        assertNotNull(vm.error)
        assertEquals("Quero focar", vm.draft)
        assertTrue(vm.messages.isEmpty())
    }

    @Test fun `atualiza contexto em cada envio inclusive depois de limpar chat`() = runTest {
        var reads = 0
        val contexts = mutableListOf<String?>()
        val repository = object : ChatRepository {
            override fun reply(messages: List<ChatMessage>) = error("Usar contrato com contexto")
            override fun reply(messages: List<ChatMessage>, focusContext: String?): ChatMessage {
                contexts += focusContext
                return ChatMessage("assistant", "Resposta")
            }
        }
        val vm = ChatViewModel(repository, dispatcher, { (++reads).toString() })
        vm.draft = "Como estou?"
        vm.send()
        advanceUntilIdle()
        assertEquals(1, reads)
        repeat(2) {
            vm.draft = "Como estou?"
            vm.send()
            advanceUntilIdle()
        }
        assertEquals(listOf("1", "2", "3"), contexts)
        vm.clear()
        vm.draft = "Como estou?"
        vm.send()
        advanceUntilIdle()
        assertEquals("4", contexts.last())
    }
}
