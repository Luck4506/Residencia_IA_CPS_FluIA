package com.fluia.fluiagent

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.chat.ChatViewModel
import com.fluia.fluiagent.goals.DailyGoal
import com.fluia.fluiagent.ui.FluiaApp
import com.fluia.fluiagent.ui.theme.MyApplicationTheme
import com.fluia.fluiagent.usage.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.Instant

/** Contrato da UI com relatórios sintéticos injetados. Nenhuma leitura do aparelho. */
class FluiaModesTest {
    @get:Rule val compose = createComposeRule()
    private var state by mutableStateOf(UsageUiState())
    private var access by mutableStateOf(UsageAccessStatus.GRANTED)
    private var goal by mutableStateOf<DailyGoal?>(null)
    private var queries = 0
    private var permissionRequests = 0
    private var realMode by mutableStateOf(true)
    private var nextResult: UsageResult = success()

    private fun success(apps: List<AppUsage> = listOf(AppUsage("test.reader", "Leitor de teste", 4_200_000))) = UsageResult.Success(
        UsageReport(
            UsagePeriod(Instant.parse("2026-11-26T03:00:00Z"), Instant.parse("2026-11-26T15:00:00Z")),
            Instant.parse("2026-11-26T15:00:00Z"),
            UsageSource.ANDROID_USAGE_STATS,
            apps,
        ),
    )

    private fun runQuery() {
        queries++
        state = state.copy(result = nextResult, loading = false)
    }

    private fun launch(welcomeCompleted: Boolean = true) {
        compose.setContent {
            MyApplicationTheme {
                Scaffold { padding ->
                    FluiaApp(
                        remember { ChatViewModel() },
                        {},
                        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                        usageState = state,
                        accessStatus = access,
                        onManageAccess = { permissionRequests++ },
                        onQueryUsage = { runQuery() },
                        onClearUsage = { state = UsageUiState(preset = state.preset) },
                        onSelectPeriod = {
                            state = state.copy(preset = it, result = state.cache[it])
                            runQuery()
                        },
                        onBootstrapUsage = { if (access == UsageAccessStatus.GRANTED && state.result == null) runQuery() },
                        onRefreshUsageNow = { runQuery() },
                        dailyGoal = goal,
                        onSaveDailyGoal = { goal = it },
                        initialPage = "main",
                        realMode = realMode,
                        welcomeCompleted = welcomeCompleted,
                        sessionEntered = true,
                    )
                }
            }
        }
        // O perfil inicial antecede a tela principal; estes testes exercitam a navegação após pular.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Depois").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Depois").performClick()
        compose.waitForIdle()
    }

    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test fun autoBootstrapAndNoDuplicateBottomInset() {
        launch()
        compose.onNodeWithText("Dados de demonstração").assertDoesNotExist()
        compose.onNodeWithText("Você está na demonstração").assertDoesNotExist()
        compose.onNodeWithTag("demo-indicator").assertDoesNotExist()
        assertTrue(queries >= 1)
        compose.onAllNodesWithText("1 h 10 min 0 s").onFirst().assertExists()
        compose.onNodeWithText("Instagram").assertDoesNotExist()
        compose.onNodeWithText("Consultar uso").assertDoesNotExist()
        val navBounds = compose.onNodeWithTag("app-navigation").getUnclippedBoundsInRoot()
        assertTrue(navBounds.bottom - navBounds.top <= 88.dp)
        val content = compose.onNodeWithTag("fluia-content").fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("app-navigation").fetchSemanticsNode().boundsInRoot
        assertEquals(content.bottom, bar.bottom, 1f)
        compose.runOnIdle { realMode = false }
        compose.onNodeWithTag("demo-indicator").assertIsDisplayed()
        compose.onNodeWithText("3 h 20 min").assertExists()
        compose.runOnIdle { realMode = true }
        compose.onNodeWithText("Consultar uso").assertDoesNotExist()
    }

    @Test fun deniedRevokedEmptyAndFailureNeverShowExampleData() {
        access = UsageAccessStatus.DENIED
        launch()
        compose.onNodeWithText("Consultar uso").assertDoesNotExist()
        click("Permitir acesso ao uso")
        assertEquals(1, permissionRequests)
        compose.runOnIdle { access = UsageAccessStatus.GRANTED }
        compose.waitForIdle()
        nextResult = success(emptyList())
        compose.runOnIdle { runQuery() }
        compose.onNodeWithText("Nenhum registro retornado.", substring = true).assertExists()
        compose.onNodeWithText("0 s").assertDoesNotExist()
        nextResult = UsageResult.Failure("Falha de teste")
        compose.runOnIdle { runQuery() }
        compose.onNodeWithText("Falha de teste").assertExists()
        compose.onNodeWithText("3 h 20 min").assertDoesNotExist()
        nextResult = success()
        compose.runOnIdle { runQuery() }
        compose.runOnIdle { access = UsageAccessStatus.DENIED }
        compose.onNodeWithText("1 h 10 min 0 s").assertDoesNotExist()
    }

    @Test fun personalGoalIndependentOfDemoAndPeriodChangeQueries() {
        launch()
        val before = queries
        compose.onNodeWithText("Metas").performClick()
        compose.onNodeWithText("O que você quer priorizar?").performScrollTo().performTextReplacement("Descansar melhor")
        compose.onNodeWithText("Salvar meta diária").performScrollTo().performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("Descansar melhor", goal?.objective) }
        compose.runOnIdle { realMode = false }
        compose.onNodeWithText("Metas").performClick()
        compose.onNodeWithText("O que você quer priorizar?").assertExists()
        compose.runOnIdle { realMode = true }
        compose.onNodeWithText("Hábitos").performClick()
        compose.onNodeWithText("Hoje").assertExists()
        compose.onNodeWithText("24h").assertExists()
        compose.onNodeWithText("72h").assertExists()
        click("Últimos 7 dias")
        assertTrue(queries > before)
        compose.runOnIdle { assertEquals(UsagePeriodPreset.LAST_7_DAYS, state.preset) }
        compose.onNodeWithText("Início").performClick()
        compose.runOnIdle { assertEquals(UsagePeriodPreset.TODAY, state.preset) }
    }
}
