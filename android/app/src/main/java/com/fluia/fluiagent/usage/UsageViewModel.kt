package com.fluia.fluiagent.usage

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Estado em memória, preservado na rotação e descartado ao encerrar o processo. */
data class UsageUiState(
    val loading: Boolean = false,
    val result: UsageResult? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
    val preset: UsagePeriodPreset = UsagePeriodPreset.TODAY,
    /** Cache por período para Início/Hábitos sem pedir “Consultar” de novo. */
    val cache: Map<UsagePeriodPreset, UsageResult> = emptyMap(),
)

/** Coordena a consulta sem colocar acesso ao Android dentro dos composables. */
class UsageViewModel(
    private val repository: UsageRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val autoRefreshMs: Long = 180_000L,
) : ViewModel() {
    var state by mutableStateOf(UsageUiState())
        private set
    /** 0f→1f no ciclo de 3 min do ícone de atualização (só visual). */
    var refreshProgress by mutableFloatStateOf(0f)
        private set
    private var queryJob: Job? = null
    private var autoRefreshJob: Job? = null
    private var autoRefreshEnabled = false

    /** Compatibilidade para chamadas que explicitamente pedem o dia atual. */
    fun queryToday() {
        if (state.loading) return
        if (state.preset != UsagePeriodPreset.TODAY) {
            state = state.copy(preset = UsagePeriodPreset.TODAY, result = state.cache[UsagePeriodPreset.TODAY])
        }
        querySelectedPeriod(soft = state.result != null || state.cache.containsKey(UsagePeriodPreset.TODAY))
    }

    /**
     * Troca o período. Se já houver cache, mostra na hora e atualiza em segundo plano.
     * Sem cache, consulta automaticamente (não exige botão “Consultar uso”).
     */
    fun selectPreset(preset: UsagePeriodPreset) {
        if (state.loading) return
        if (preset == state.preset && state.result != null) return
        val cached = state.cache[preset]
        state = state.copy(preset = preset, result = cached, zone = state.zone)
        querySelectedPeriod(soft = cached != null)
    }

    /** Primeira carga (e reentrada) quando o acesso já foi concedido. */
    fun bootstrapIfNeeded() {
        if (state.loading) return
        if (state.result == null && state.cache[state.preset] == null) {
            querySelectedPeriod()
        }
        startAutoRefresh()
    }

    fun startAutoRefresh() {
        autoRefreshEnabled = true
        if (autoRefreshJob?.isActive == true) return
        autoRefreshJob = viewModelScope.launch {
            while (isActive && autoRefreshEnabled) {
                val started = System.currentTimeMillis()
                while (isActive && autoRefreshEnabled) {
                    val elapsed = System.currentTimeMillis() - started
                    if (elapsed >= autoRefreshMs) break
                    refreshProgress = (elapsed.toFloat() / autoRefreshMs).coerceIn(0f, 1f)
                    delay(100)
                }
                refreshProgress = 0f
                if (isActive && autoRefreshEnabled && !state.loading) {
                    querySelectedPeriod(soft = true)
                }
            }
        }
    }

    fun stopAutoRefresh() {
        autoRefreshEnabled = false
        autoRefreshJob?.cancel()
        autoRefreshJob = null
        refreshProgress = 0f
    }

    /** Toque no ícone: atualiza agora e reinicia o ciclo visual. */
    fun refreshNow() {
        if (state.loading) return
        autoRefreshJob?.cancel()
        autoRefreshJob = null
        refreshProgress = 0f
        querySelectedPeriod(soft = state.result != null)
        if (autoRefreshEnabled) startAutoRefresh()
    }

    /** O relógio é lido no clique/ciclo, não quando o usuário abriu o seletor. */
    fun querySelectedPeriod(soft: Boolean = false) {
        if (state.loading) return
        val zone = zoneProvider()
        val preset = state.preset
        val period = preset.resolve(clock.instant(), zone)
        if (period == null) {
            val failure = UsageResult.Failure("O dia acabou de começar. Aguarde e tente novamente.")
            state = state.copy(loading = false, result = failure, zone = zone, preset = preset)
            return
        }
        val previous = if (soft) state.result else null
        val previousCache = state.cache
        state = state.copy(loading = true, result = previous, zone = zone, preset = preset)
        queryJob?.cancel()
        queryJob = viewModelScope.launch {
            val result = try {
                withContext(ioDispatcher) { repository.queryUsage(period) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                UsageResult.Failure("Não foi possível consultar o uso. Tente novamente.")
            }
            val nextCache = when (result) {
                is UsageResult.Success -> previousCache + (preset to result)
                else -> previousCache
            }
            state = UsageUiState(
                loading = false,
                result = result,
                zone = zone,
                preset = preset,
                cache = nextCache,
            )
        }
    }

    /** Ao perder autorização, cancela a leitura e remove dados antigos da tela. */
    fun clearUsage() {
        queryJob?.cancel()
        queryJob = null
        stopAutoRefresh()
        state = UsageUiState(preset = state.preset)
    }

    override fun onCleared() {
        stopAutoRefresh()
        super.onCleared()
    }
}
