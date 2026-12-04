package com.fluia.fluiagent.profile

import android.content.Context
import android.util.AtomicFile
import com.fluia.fluiagent.usage.UsageAccessStatus
import com.fluia.fluiagent.usage.UsagePeriod
import com.fluia.fluiagent.usage.UsageRepository
import com.fluia.fluiagent.usage.UsageResult
import com.fluia.fluiagent.usage.toJson
import org.json.JSONObject
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Janela do onboarding: hoje desde a meia-noite local até o instante da coleta
 * mais sete dias calendário completos anteriores. Diferente de LAST_7_DAYS (168h).
 */
fun onboardingUsagePeriod(now: Instant, zone: ZoneId): UsagePeriod? {
    val localDate = now.atZone(zone).toLocalDate()
    val start = localDate.minusDays(7).atStartOfDay(zone).toInstant()
    return if (start.toEpochMilli() < now.toEpochMilli()) UsagePeriod(start, now) else null
}

/** Estado explícito: ausência de uso nunca vira zero nem mock. */
enum class OnboardingUsageStatus {
    IDLE,
    COLLECTING,
    READY,
    ACCESS_DENIED,
    UNAVAILABLE,
    FAILED,
}

/**
 * Snapshot local separado do perfil. Guarda qualidade da coleta e o JSON do
 * contrato de uso já versionado; não envia nada à rede nesta etapa.
 */
data class OnboardingUsageSnapshot(
    val id: String = UUID.randomUUID().toString(),
    val status: OnboardingUsageStatus = OnboardingUsageStatus.IDLE,
    val zoneId: String,
    val requestedStart: String? = null,
    val requestedEnd: String? = null,
    val collectedAt: String? = null,
    val resultJson: String? = null,
    val message: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    init {
        require(id.isNotBlank() && zoneId.isNotBlank() && updatedAtMs >= 0)
    }
}

object OnboardingUsageJson {
    fun encode(snapshot: OnboardingUsageSnapshot): String = JSONObject()
        .put("schemaVersion", 1)
        .put("id", snapshot.id)
        .put("status", snapshot.status.name)
        .put("zoneId", snapshot.zoneId)
        .put("requestedStart", snapshot.requestedStart)
        .put("requestedEnd", snapshot.requestedEnd)
        .put("collectedAt", snapshot.collectedAt)
        .put("resultJson", snapshot.resultJson)
        .put("message", snapshot.message)
        .put("updatedAtMs", snapshot.updatedAtMs)
        .toString()

    fun decode(text: String): OnboardingUsageSnapshot {
        val json = JSONObject(text)
        require(json.getInt("schemaVersion") == 1)
        fun optional(key: String): String? =
            if (!json.has(key) || json.isNull(key)) null else json.getString(key).takeUnless { it.isBlank() }
        return OnboardingUsageSnapshot(
            id = json.getString("id"),
            status = OnboardingUsageStatus.valueOf(json.getString("status")),
            zoneId = json.getString("zoneId"),
            requestedStart = optional("requestedStart"),
            requestedEnd = optional("requestedEnd"),
            collectedAt = optional("collectedAt"),
            resultJson = optional("resultJson"),
            message = optional("message"),
            updatedAtMs = json.getLong("updatedAtMs"),
        )
    }
}

interface OnboardingUsageRepository {
    fun read(): OnboardingUsageSnapshot?
    fun save(snapshot: OnboardingUsageSnapshot)
    fun delete()
}

/** Mesmo isolamento por escopo do perfil; arquivo distinto. */
class LocalOnboardingUsageRepository(context: Context, scope: String) : OnboardingUsageRepository {
    private val file = AtomicFile(File(context.noBackupFilesDir, "usage_snapshots/${profileStorageKey(scope)}.json"))

    override fun read(): OnboardingUsageSnapshot? {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return file.openRead().use { OnboardingUsageJson.decode(it.readBytes().toString(Charsets.UTF_8)) }
    }

    override fun save(snapshot: OnboardingUsageSnapshot) {
        check(file.baseFile.parentFile!!.isDirectory || file.baseFile.parentFile!!.mkdirs())
        val output = file.startWrite()
        try {
            output.write(OnboardingUsageJson.encode(snapshot).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    override fun delete() {
        file.delete()
        check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists())
    }
}

/**
 * Uma coleta por snapshot quando o acesso está concedido. Não promete terminar
 * antes do questionário; reconsulta a permissão antes de gravar sucesso.
 */
class OnboardingUsageCollector(
    private val usageRepository: UsageRepository,
    private val checkAccess: () -> UsageAccessStatus,
    private val store: OnboardingUsageRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun existingReady(): OnboardingUsageSnapshot? =
        store.read()?.takeIf { it.status == OnboardingUsageStatus.READY }

    fun collectIfNeeded(): OnboardingUsageSnapshot {
        val now = clock.instant()
        val zoneId = zone.id
        when (checkAccess()) {
            UsageAccessStatus.DENIED -> {
                val denied = OnboardingUsageSnapshot(
                    status = OnboardingUsageStatus.ACCESS_DENIED,
                    zoneId = zoneId,
                    message = "Acesso ao uso não concedido.",
                    updatedAtMs = now.toEpochMilli(),
                )
                store.save(denied)
                return denied
            }
            UsageAccessStatus.UNAVAILABLE -> {
                val unavailable = OnboardingUsageSnapshot(
                    status = OnboardingUsageStatus.UNAVAILABLE,
                    zoneId = zoneId,
                    message = "Não foi possível verificar o acesso ao uso.",
                    updatedAtMs = now.toEpochMilli(),
                )
                store.save(unavailable)
                return unavailable
            }
            UsageAccessStatus.GRANTED -> Unit
        }
        // Revalida a permissão antes de reutilizar qualquer snapshot persistido.
        existingReady()?.let { return it }
        val period = onboardingUsagePeriod(now, zone)
        if (period == null) {
            val empty = OnboardingUsageSnapshot(
                status = OnboardingUsageStatus.UNAVAILABLE,
                zoneId = zoneId,
                message = "Ainda não há intervalo consultável neste instante.",
                updatedAtMs = now.toEpochMilli(),
            )
            store.save(empty)
            return empty
        }
        val collecting = OnboardingUsageSnapshot(
            status = OnboardingUsageStatus.COLLECTING,
            zoneId = zoneId,
            requestedStart = period.start.toString(),
            requestedEnd = period.end.toString(),
            updatedAtMs = now.toEpochMilli(),
        )
        store.save(collecting)
        val result = usageRepository.queryUsage(period)
        // Revogação durante a leitura não deve gravar sucesso.
        if (checkAccess() != UsageAccessStatus.GRANTED && result is UsageResult.Success) {
            val denied = collecting.copy(
                status = OnboardingUsageStatus.ACCESS_DENIED,
                message = "Acesso ao uso foi revogado durante a coleta.",
                updatedAtMs = clock.instant().toEpochMilli(),
            )
            store.save(denied)
            return denied
        }
        val finished = when (result) {
            UsageResult.AccessDenied -> collecting.copy(
                status = OnboardingUsageStatus.ACCESS_DENIED,
                resultJson = result.toJson(pretty = false),
                message = "Acesso ao uso não concedido.",
                updatedAtMs = clock.instant().toEpochMilli(),
            )
            is UsageResult.Failure -> collecting.copy(
                status = OnboardingUsageStatus.FAILED,
                resultJson = result.toJson(pretty = false),
                message = result.message,
                updatedAtMs = clock.instant().toEpochMilli(),
            )
            is UsageResult.Success -> collecting.copy(
                status = OnboardingUsageStatus.READY,
                collectedAt = result.report.collectedAt.toString(),
                resultJson = result.toJson(pretty = false),
                message = null,
                updatedAtMs = clock.instant().toEpochMilli(),
            )
        }
        store.save(finished)
        return finished
    }
}
