package com.fluia.fluiagent.recommendations

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class BackgroundSessionAnalysisTest {
    private val card = RemoteSuggestion("card", "Sugestão", "Faça uma pausa", "Limite escolhido", emptyList(), listOf("CHUNK 1"), "agents")
    private class Fixture {
        var stored: BackgroundAttempt? = null
        var owner: String? = "account:a"
        var revision: Long? = 1
        var calls = 0
        val published = mutableListOf<String>()
    }
    private fun runner(f: Fixture, reply: suspend () -> RecommendationsResult?) = BackgroundAnalysisRunner(
        load = { f.stored }, save = { f.stored = it }, currentOwner = { f.owner },
        authorization = { f.revision }, send = { f.calls++; reply() },
        publish = { owner, cards -> f.published += "$owner:${cards.first().id}" },
    )
    private fun success() = RecommendationsResult("r", "ok", null, listOf(card))

    @Test fun backgroundSuccessPersistsAndRecreatedRunnerDoesNotRepeat() = runTest {
        val f = Fixture()
        runner(f) { success() }.process("s", false, 0)
        assertEquals(0, f.calls)
        runner(f) { success() }.process("s", true, 100)
        runner(f) { success() }.process("s", true, 100_000)
        assertEquals(1, f.calls)
        assertEquals(listOf("account:a:card"), f.published)
        assertTrue(f.stored!!.complete)
    }

    @Test fun failuresAreBoundedAndNeverPublishFakeSuggestion() = runTest {
        val f = Fixture()
        for (time in listOf(0L, 10L, 60_000L, 120_000L, 180_000L)) {
            runner(f) { RecommendationsResult("r", "unavailable", "review_rejected", emptyList()) }
                .process("s", true, time)
        }
        assertEquals(3, f.calls)
        assertTrue(f.published.isEmpty())
        assertFalse(f.stored!!.complete)
    }

    @Test fun newSessionCanRequestAfterPreviousSuccess() = runTest {
        val f = Fixture()
        val run = runner(f) { success() }
        run.process("first", true, 0)
        run.process("second", true, 1)
        assertEquals(2, f.calls)
    }

    @Test fun guestOrMissingConsentNeverSends() = runTest {
        val f = Fixture().apply { owner = null }
        val run = runner(f) { success() }
        run.process("guest", false, 0)
        f.owner = "account:a"
        run.process("guest", true, 1)
        f.revision = null
        run.process("new", true, 2)
        assertEquals(0, f.calls)
    }

    @Test fun sessionDoesNotFollowAccountSwitch() = runTest {
        val f = Fixture()
        val run = runner(f) { success() }
        run.process("s", false, 0)
        f.owner = "account:b"
        run.process("s", true, 1)
        assertEquals(0, f.calls)
    }

    @Test fun logoutDuringHttpDiscardsResponse() = runTest {
        val f = Fixture()
        runner(f) { f.owner = null; success() }.process("s", true, 0)
        assertTrue(f.published.isEmpty())
    }

    @Test fun revokedOrRenewedConsentDiscardsResponse() = runTest {
        for (revision in listOf(null, 2L)) {
            val f = Fixture()
            runner(f) { f.revision = revision; success() }.process("s", true, 0)
            assertTrue(f.published.isEmpty())
        }
    }

    @Test fun cancellationDoesNotPublishOrMarkComplete() = runTest {
        val f = Fixture()
        try {
            runner(f) { throw CancellationException() }.process("s", true, 0)
            fail("cancelamento esperado")
        } catch (_: CancellationException) { }
        assertTrue(f.published.isEmpty())
        assertFalse(f.stored!!.complete)
    }

    @Test fun clockRollbackDoesNotRearmAttempts() {
        assertFalse(BackgroundAttempt("s", "account:a", 1, 100_000).canAttempt(1))
    }
}
