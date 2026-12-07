package com.fluia.fluiagent.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class DeveloperChatTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { Dispatchers.resetMain() }

    private class Identity : ChatIdentity {
        override val available = true
        override var signedIn = false
        override var uid: String? = "synthetic-a"
        override val email: String? = "synthetic@example.invalid"
        var developer = false
        var fail = false
        override suspend fun signIn(email: String, password: String) { signedIn = true }
        override suspend fun signOut() { signedIn = false }
        override fun bearerToken() = if (signedIn) "synthetic" else null
        override fun developerRole(): Boolean {
            if (fail) error("offline")
            return developer
        }
    }

    @Test fun `recomendacoes rejeitam token tecnico e identidade trocada`() = runTest {
        val identity = Identity()
        val vm = ChatViewModel(ioDispatcher = dispatcher, identity = identity)
        vm.setAuthToken("technical-token")
        assertNull(vm.recommendationsBearer())
        vm.signIn("synthetic@example.invalid", "test")
        advanceUntilIdle()
        assertEquals("synthetic", vm.recommendationsBearer())
        // Simula mudança no Firebase antes de a UI receber o novo estado.
        identity.uid = "synthetic-b"
        assertNull(vm.recommendationsBearer())
    }

    @Test fun `conta comum e bearer compartilhado nao liberam chat`() = runTest {
        val identity = Identity()
        val vm = ChatViewModel(ioDispatcher = dispatcher, identity = identity)
        vm.setAuthToken("synthetic")
        vm.updateDeveloperChatEnabled(true)
        assertFalse(vm.showDeveloperChat)
        vm.signIn("synthetic@example.invalid", "test")
        advanceUntilIdle()
        assertTrue(vm.firebaseSignedIn)
        assertFalse(vm.showDeveloperChat)
    }

    @Test fun `desenvolvedor pode ocultar restaurar e sair sem perder controle de acesso`() = runTest {
        val identity = Identity().apply { developer = true }
        val vm = ChatViewModel(ioDispatcher = dispatcher, identity = identity)
        vm.signIn("synthetic@example.invalid", "test")
        advanceUntilIdle()
        assertTrue(vm.showDeveloperChat)
        vm.updateDeveloperChatEnabled(false)
        assertFalse(vm.showDeveloperChat)
        vm.refreshDeveloperRole()
        advanceUntilIdle()
        assertFalse(vm.showDeveloperChat)
        vm.updateDeveloperChatEnabled(true)
        assertTrue(vm.showDeveloperChat)
        vm.signOut()
        advanceUntilIdle()
        assertFalse(vm.showDeveloperChat)
    }

    @Test fun `revogacao e falha ao atualizar claim ocultam chat`() = runTest {
        val identity = Identity().apply { developer = true; signedIn = true }
        val vm = ChatViewModel(ioDispatcher = dispatcher, identity = identity)
        vm.refreshDeveloperRole()
        advanceUntilIdle()
        assertTrue(vm.showDeveloperChat)
        identity.developer = false
        vm.refreshDeveloperRole()
        advanceUntilIdle()
        assertFalse(vm.showDeveloperChat)
        identity.developer = true
        identity.fail = true
        vm.refreshDeveloperRole()
        advanceUntilIdle()
        assertFalse(vm.showDeveloperChat)
    }
}
