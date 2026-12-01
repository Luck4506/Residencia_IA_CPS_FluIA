package com.fluia.fluiagent.usage

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Faz round-trip com JSON real; não verifica apenas pedaços de texto concatenados. */
class UsageJsonTest {
    private val start = Instant.parse("2026-11-26T10:00:00Z")
    private val period = UsagePeriod(start, start.plusSeconds(60))

    @Test fun `preserva caracteres especiais tipos unidades e timestamps`() {
        val name = "Leitor \"ação\"\n\\ teste"
        val app = AppUsage("example.reader", name, 12_345, "Educação", start, 2, start)
        val report = UsageReport(period, period.end, UsageSource.ANDROID_USAGE_STATS, listOf(app), UsageEventsStatus.OBSERVED_COVERAGE_UNKNOWN)
        val json = JSONObject(UsageResult.Success(report).toJson())
        val item = json.getJSONArray("apps").getJSONObject(0)
        assertEquals(name, item.getString("appName"))
        assertEquals(12_345L, item.getLong("foregroundTimeMs"))
        assertEquals(2, item.getInt("observedForegroundEntries"))
        assertEquals(start.toString(), item.getString("firstObservedOpeningAt"))
        assertEquals("Educação", item.getString("category"))
        assertEquals("unknown", json.getString("eventsCoverage"))
        assertTrue(json.getJSONObject("requestedPeriod").getBoolean("endExclusive"))
    }

    @Test fun `ausencia de observacoes e categoria usa null e nao zero`() {
        val report = UsageReport(period, period.end, UsageSource.SIMULATED, listOf(AppUsage("a", "A", 1)))
        val json = JSONObject(UsageResult.Success(report).toJson(false))
        val item = json.getJSONArray("apps").getJSONObject(0)
        for (key in listOf("category", "lastTimeUsed", "observedForegroundEntries", "firstObservedOpeningAt")) {
            assertTrue(item.has(key))
            assertTrue(item.isNull(key))
        }
        assertEquals("simulated", json.getString("precision"))
    }

    @Test fun `erros nao sao confundidos com lista vazia e facade devolve json`() {
        assertEquals("access_denied", JSONObject(UsageResult.AccessDenied.toJson()).getString("status"))
        assertEquals("error", JSONObject(UsageResult.Failure("Falha").toJson()).getString("status"))
        val repository: UsageRepository = FakeUsageRepository(FakeUsageRepository.Scenario.EMPTY)
        val empty = JSONObject(repository.queryUsageJson(period))
        assertEquals("success", empty.getString("status"))
        assertEquals(0, empty.getJSONArray("apps").length())
    }
}
