package com.fluia.fluiagent.usage

import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.os.Build
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.UserManager
import java.time.Clock
import java.time.Instant
import java.util.concurrent.CancellationException

/**
 * Adapta a API Android ao contrato do FluIA. Não agenda coletas nem grava dados.
 * As funções do construtor interno permitem testar autorização e transformação
 * sem acessar o dispositivo; o construtor público conecta os serviços reais.
 */
class AndroidUsageRepository internal constructor(
    private val checkAccess: () -> UsageAccessStatus,
    private val readUsage: (Long, Long) -> List<AppUsage>?,
    private val clock: Clock = Clock.systemUTC(),
    private val readEvents: ((Long, Long) -> List<UsageObservation>?)? = null,
) : UsageRepository {
    constructor(context: Context) : this(
        checkAccess = UsageAccessChecker(context.applicationContext)::checkAccess,
        readUsage = createReader(context.applicationContext),
        readEvents = createEventReader(context.applicationContext),
    )

    override fun queryUsage(period: UsagePeriod): UsageResult {
        return try {
            accessProblem()?.let { return it }
            // A API recebe milissegundos desde o epoch. Rejeitamos intervalos que
            // perdem toda a duração na conversão, em vez de consultar limites iguais.
            val startMs = period.start.toEpochMilli()
            val endMs = period.end.toEpochMilli()
            if (startMs >= endMs) {
                return UsageResult.Failure("O período precisa ter ao menos um milissegundo.")
            }
            val records = readUsage(startMs, endMs)
            // Falha da consulta complementar de entradas não inutiliza as durações; o relatório
            // informa indisponibilidade. Recusa de acesso continua sendo erro de acesso.
            val events = try {
                readEvents?.invoke(startMs, endMs)
            } catch (error: CancellationException) {
                throw error
            } catch (error: SecurityException) {
                throw error
            } catch (_: RuntimeException) {
                null
            }
            // Uma revogação durante a leitura não deve resultar em lista vazia ou
            // na exibição de um relatório obtido com uma autorização já revogada.
            accessProblem()?.let { return it }
            if (records == null) {
                return UsageResult.Failure("Dados indisponíveis. Desbloqueie o aparelho e tente novamente.")
            }

            val summaries = summarizeEntries(events.orEmpty(), period)
            val eventsStatus = when {
                readEvents == null -> UsageEventsStatus.NOT_QUERIED
                events == null -> UsageEventsStatus.UNAVAILABLE
                events.isEmpty() -> UsageEventsStatus.NO_RELEVANT_EVENTS_RETURNED
                else -> UsageEventsStatus.OBSERVED_COVERAGE_UNKNOWN
            }
            val apps = records.filter { it.foregroundTimeMs > 0 }.map { app ->
                val summary = summaries[app.packageName]
                app.copy(observedForegroundEntries = summary?.count, firstObservedOpeningAt = summary?.first)
            }
                .sortedWith(compareByDescending<AppUsage> { it.foregroundTimeMs }.thenBy { it.packageName })
            UsageResult.Success(
                UsageReport(period, clock.instant(), UsageSource.ANDROID_USAGE_STATS, apps, eventsStatus),
            )
        } catch (error: CancellationException) {
            throw error // Cancelar uma consulta não é uma falha a mostrar ao usuário.
        } catch (_: SecurityException) {
            UsageResult.AccessDenied
        } catch (_: RuntimeException) {
            // Não exibimos mensagens internas que possam conter dados do aparelho.
            UsageResult.Failure("Não foi possível consultar o uso. Tente novamente.")
        }
    }

    /** Falha na verificação é diferente de uma recusa conhecida. */
    private fun accessProblem(): UsageResult? = when (checkAccess()) {
        UsageAccessStatus.GRANTED -> null
        UsageAccessStatus.DENIED -> UsageResult.AccessDenied
        UsageAccessStatus.UNAVAILABLE -> UsageResult.Failure("Não foi possível verificar o acesso ao uso.")
    }

    companion object {
        /** Usa somente applicationContext para não reter uma Activity antiga. */
        private fun createReader(context: Context): (Long, Long) -> List<AppUsage>? = { start, end ->
            // Totais agregados expandem a janela e podem fazer Hoje parecer 24h.
            // Um dia anterior serve apenas para reconstruir sessões que cruzam a borda.
            val events = createEventReader(context)((start - 86_400_000L).coerceAtLeast(0), end)
            events?.let {
                summarizeDurations(it, UsagePeriod(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end)))
                    .map { (pkg, duration) ->
                        resolveApp(context, pkg, duration).copy(
                            lastTimeUsed = it.lastOrNull { event ->
                                event.packageName == pkg && event.kind == UsageObservation.Kind.RESUMED
                            }?.at,
                        )
                    }
            }
        }

        /** Consulta eventos na mesma janela, mantendo somente os necessários à duração e à contagem. */
        @Suppress("DEPRECATION") // MOVE_TO_FOREGROUND é o equivalente disponível nas APIs 26–28.
        private fun createEventReader(context: Context): (Long, Long) -> List<UsageObservation>? = { start, end ->
            val manager = context.getSystemService(UsageStatsManager::class.java)
            val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
            val stream = if (unlocked) manager?.queryEvents(start, end) else null
            if (stream == null) null else {
                val result = mutableListOf<UsageObservation>()
                val event = UsageEvents.Event()
                val resumed = if (Build.VERSION.SDK_INT >= 29) UsageEvents.Event.ACTIVITY_RESUMED
                    else UsageEvents.Event.MOVE_TO_FOREGROUND
                val paused = if (Build.VERSION.SDK_INT >= 29) UsageEvents.Event.ACTIVITY_PAUSED
                    else UsageEvents.Event.MOVE_TO_BACKGROUND
                while (stream.hasNextEvent()) {
                    stream.getNextEvent(event)
                    val screenReset = Build.VERSION.SDK_INT >= 28 &&
                        (event.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE ||
                            event.eventType == UsageEvents.Event.KEYGUARD_SHOWN)
                    val deviceReset = Build.VERSION.SDK_INT >= 29 &&
                        (event.eventType == UsageEvents.Event.DEVICE_SHUTDOWN ||
                            event.eventType == UsageEvents.Event.DEVICE_STARTUP)
                    val reset = screenReset || deviceReset
                    if (event.eventType == resumed || event.eventType == paused || reset) {
                        result += UsageObservation(Instant.ofEpochMilli(event.timeStamp), event.packageName,
                            when {
                                reset -> UsageObservation.Kind.RESET
                                event.eventType == paused -> UsageObservation.Kind.PAUSED
                                else -> UsageObservation.Kind.RESUMED
                            })
                    }
                }
                result
            }
        }

        @Suppress("DEPRECATION") // Esta sobrecarga continua compatível com o mínimo API 26.
        private fun resolveApp(context: Context, packageName: String, durationMs: Long): AppUsage = try {
            // A visibilidade de pacotes pode impedir obter o nome; isso não elimina
            // a estatística. Não solicitamos QUERY_ALL_PACKAGES para resolver nomes.
            val packages = context.packageManager
            val info = packages.getApplicationInfo(packageName, 0)
            val name = packages.getApplicationLabel(info).toString().ifBlank { packageName }
            // Categoria é metadado de ApplicationInfo, não uma estatística de uso.
            // API disponível desde 26; categorias indefinidas retornam null.
            val category = ApplicationInfo.getCategoryTitle(context, info.category)
                ?.toString()?.takeIf { it.isNotBlank() }
            AppUsage(packageName, name, durationMs, category)
        } catch (_: PackageManager.NameNotFoundException) {
            AppUsage(packageName, packageName, durationMs)
        } catch (_: SecurityException) {
            AppUsage(packageName, packageName, durationMs)
        }
    }
}
