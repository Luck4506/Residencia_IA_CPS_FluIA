package com.fluia.fluiagent.profile

import com.fluia.fluiagent.usage.UsageAccessStatus
import com.fluia.fluiagent.usage.UsagePeriod
import com.fluia.fluiagent.usage.UsageReport
import com.fluia.fluiagent.usage.UsageRepository
import com.fluia.fluiagent.usage.UsageResult
import com.fluia.fluiagent.usage.UsageSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class OnboardingUsageTest {
    private val zone = ZoneId.of("America/Sao_Paulo")

    @Test
    fun `janela cobre sete dias calendario anteriores mais hoje parcial`() {
        val now = Instant.parse("2026-12-03T22:00:00-03:00")
        val period = onboardingUsagePeriod(now, zone)!!
        assertEquals(Instant.parse("2026-11-26T00:00:00-03:00"), period.start)
        assertEquals(now, period.end)
        // LAST_7_DAYS seria 168h móveis e começaria em outro instante.
        assertNotEquals(now.minusSeconds(168 * 3600L), period.start)
    }

    @Test
    fun `snapshot JSON preserva estados e rejeita schema futuro`() {
        val snapshot = OnboardingUsageSnapshot(
            id = "snap-1",
            status = OnboardingUsageStatus.READY,
            zoneId = zone.id,
            requestedStart = "2026-11-26T03:00:00Z",
            requestedEnd = "2026-12-04T01:00:00Z",
            collectedAt = "2026-12-04T01:00:00Z",
            resultJson = """{"status":"success"}""",
            updatedAtMs = 100,
        )
        assertEquals(snapshot, OnboardingUsageJson.decode(OnboardingUsageJson.encode(snapshot)))
        val future = OnboardingUsageJson.encode(snapshot).replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        assertThrows(IllegalArgumentException::class.java) { OnboardingUsageJson.decode(future) }
    }

    @Test
    fun `coleta negada nao inventa uso zero e nao reconsulta quando ja pronto`() {
        val store = InMemoryUsageStore()
        val denied = OnboardingUsageCollector(
            usageRepository = FakeUsageRepository { error("não deveria consultar") },
            checkAccess = { UsageAccessStatus.DENIED },
            store = store,
            clock = Clock.fixed(Instant.parse("2026-12-03T15:00:00Z"), zone),
            zone = zone,
        ).collectIfNeeded()
        assertEquals(OnboardingUsageStatus.ACCESS_DENIED, denied.status)
        assertNull(denied.resultJson)

        store.save(
            OnboardingUsageSnapshot(
                id = "ready",
                status = OnboardingUsageStatus.READY,
                zoneId = zone.id,
                updatedAtMs = 1,
            ),
        )
        val reused = OnboardingUsageCollector(
            usageRepository = FakeUsageRepository { error("não deveria consultar") },
            checkAccess = { UsageAccessStatus.GRANTED },
            store = store,
            clock = Clock.fixed(Instant.parse("2026-12-03T15:00:00Z"), zone),
            zone = zone,
        ).collectIfNeeded()
        assertEquals("ready", reused.id)
        assertEquals(OnboardingUsageStatus.READY, reused.status)
    }

    @Test
    fun `coleta autorizada grava sucesso com periodo e JSON de uso`() {
        val store = InMemoryUsageStore()
        val now = Instant.parse("2026-12-03T15:00:00Z")
        val period = onboardingUsagePeriod(now, zone)!!
        val collector = OnboardingUsageCollector(
            usageRepository = FakeUsageRepository {
                UsageResult.Success(
                    UsageReport(period, now, UsageSource.ANDROID_USAGE_STATS, emptyList()),
                )
            },
            checkAccess = { UsageAccessStatus.GRANTED },
            store = store,
            clock = Clock.fixed(now, zone),
            zone = zone,
        )
        val snapshot = collector.collectIfNeeded()
        assertEquals(OnboardingUsageStatus.READY, snapshot.status)
        assertEquals(period.start.toString(), snapshot.requestedStart)
        assertEquals(period.end.toString(), snapshot.requestedEnd)
        assertNotNull(snapshot.resultJson)
        assertTrue(snapshot.resultJson!!.contains("\"status\":\"success\""))
        assertEquals(snapshot, store.read())
    }

    @Test
    fun `revogacao impede reutilizar snapshot previamente pronto`() {
        val store = InMemoryUsageStore()
        store.save(OnboardingUsageSnapshot(status = OnboardingUsageStatus.READY, zoneId = zone.id, resultJson = "dados antigos"))
        val result = OnboardingUsageCollector(
            usageRepository = FakeUsageRepository { error("não deve consultar") },
            checkAccess = { UsageAccessStatus.DENIED }, store = store,
        ).collectIfNeeded()
        assertEquals(OnboardingUsageStatus.ACCESS_DENIED, result.status)
        assertNull(result.resultJson)
        assertEquals(result, store.read())
    }

    private class InMemoryUsageStore : OnboardingUsageRepository {
        private var value: OnboardingUsageSnapshot? = null
        override fun read() = value
        override fun save(snapshot: OnboardingUsageSnapshot) {
            value = snapshot
        }
        override fun delete() {
            value = null
        }
    }

    private class FakeUsageRepository(
        private val answer: (UsagePeriod) -> UsageResult,
    ) : UsageRepository {
        override fun queryUsage(period: UsagePeriod) = answer(period)
    }
}
