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

    @Test fun `endpoint remoto exige token em memoria e limpa credencial`() = runTest {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var lastAuth: String? = null
        server.createContext("/chat") { exchange ->
            lastAuth = exchange.requestHeaders.getFirst("Authorization")
            val ok = lastAuth == "Bearer token-sintetico-de-homologacao-32chars"
            val status = if (ok) 200 else 401
            val body = if (ok) {
                """{"answer":"Resposta autenticada","sources":[],"mode":"conversa geral sem RAG","protocol_version":3}"""
            } else {
                """{"error":"Acesso não autorizado.","protocol_version":3}"""
            }.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port
            val store = InMemoryChatAuthStore()
            val repo = LocalChatRepository("http://127.0.0.1:$port/chat") { store.token }
            try {
                repo.reply(listOf(ChatMessage("user", "Oi")))
                fail("Esperava 401 sem token")
            } catch (_: ChatUnauthorizedException) {
            }
            store.update("  token-sintetico-de-homologacao-32chars  ")
            val reply = repo.reply(listOf(ChatMessage("user", "Oi")))
            assertEquals("Resposta autenticada", reply.content)
            assertEquals("Bearer token-sintetico-de-homologacao-32chars", lastAuth)
            store.clear()
            assertEquals("", store.token)

            assertFalse(canSendBearerHeader("http://exemplo.com/chat"))
            assertTrue(canSendBearerHeader("https://residenciaiacpsfluia-production.up.railway.app/chat"))

            val remoteVm = ChatViewModel(
                repository = null,
                ioDispatcher = dispatcher,
                endpointUrl = "https://residenciaiacpsfluia-production.up.railway.app/chat",
            )
            assertTrue(remoteVm.isRemoteEndpoint)
            assertTrue(remoteVm.authRequired)
            remoteVm.draft = "Teste"
            remoteVm.send()
            assertNotNull(remoteVm.error)
            assertTrue(remoteVm.messages.isEmpty())

            remoteVm.setAuthToken("token\ninvalido")
            assertFalse(remoteVm.hasAuthToken)
            remoteVm.setAuthToken("token-sintetico-de-homologacao-32chars")
            assertTrue(remoteVm.hasAuthToken)
            assertFalse(remoteVm.authRequired)
            remoteVm.clearAuthToken()
            assertFalse(remoteVm.hasAuthToken)
            assertTrue(remoteVm.authRequired)

            assertTrue(ChatNetworkException("timeout").message!!.contains("hibernar"))
            assertTrue(ChatHttpException(503, "http_404:NOT_FOUND").message!!.contains("http_404:NOT_FOUND"))
        } finally {
            server.stop(0)
        }
    }

    @Test fun `login firebase preenche bearer sem token compartilhado`() = runTest {
        val identity = object : ChatIdentity {
            override val available = true
            override var signedIn = false
            override var email: String? = null
            private var token: String? = null
            override suspend fun signIn(email: String, password: String) {
                signedIn = true
                this.email = email
                token = "firebase-id-token"
            }
            override suspend fun signOut() {
                signedIn = false
                email = null
                token = null
            }
            override fun bearerToken() = token
        }
        var lastAuth: String? = null
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/chat") { exchange ->
            lastAuth = exchange.requestHeaders.getFirst("Authorization")
            val body = """{"answer":"ok","sources":[],"mode":"conversa geral sem RAG","protocol_version":3}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port
            val repo = LocalChatRepository("http://127.0.0.1:$port/chat") {
                identity.bearerToken()
            }
            val vm = ChatViewModel(
                repository = repo,
                ioDispatcher = dispatcher,
                endpointUrl = "https://residenciaiacpsfluia-production.up.railway.app/chat",
                identity = identity,
            )
            assertTrue(vm.firebaseAvailable)
            assertTrue(vm.authRequired)
            vm.signIn("membro@exemplo.com", "senha")
            advanceUntilIdle()
            assertTrue(vm.firebaseSignedIn)
            assertFalse(vm.authRequired)
            vm.draft = "Como estou?"
            vm.send()
            advanceUntilIdle()
            assertEquals("Bearer firebase-id-token", lastAuth)
            assertEquals("ok", vm.messages.last().content)
        } finally {
            server.stop(0)
        }
    }
}
