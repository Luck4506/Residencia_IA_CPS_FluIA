package com.fluia.fluiagent

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.fluia.fluiagent.ui.SessionEntryStore
import com.fluia.fluiagent.ui.WelcomeStore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

/** Navega pela demonstração após trocar o modo padrão (dados reais). */
class FluiaDesignTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: TestRule = RuleChain.outerRule(TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                WelcomeStore.complete(context)
                SessionEntryStore.enterAsGuest(context)
                base.evaluate()
            }
        }
    }).around(compose)

    private fun click(text: String, scroll: Boolean = true) {
        val node = compose.onNodeWithText(text)
        if (scroll) node.performScrollTo()
        node.performClick()
        compose.waitForIdle()
    }

    private fun openDeveloperAndUseDemo() {
        repeat(7) {
            compose.onAllNodesWithText("FluIA").onFirst().performClick()
        }
        compose.waitForIdle()
        click("Demonstração", false)
        click("Voltar ao FluIA", false)
    }

    @Test fun demoNavigationGoalAndPrivacy() {
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Depois").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Depois").performClick()
        openDeveloperAndUseDemo()
        compose.onNodeWithTag("demo-indicator").assertIsDisplayed()
        compose.onNodeWithText("Dados de demonstração").assertDoesNotExist()
        compose.onNodeWithText("Você está na demonstração").assertDoesNotExist()
        click("Hábitos", false)
        click("Semana")
        compose.onNodeWithText("3 h 5 min").assertExists()
        click("Metas", false)
        click("Pausar meta diária")
        click("Início", false)
        compose.onNodeWithText("Sua meta está pausada. Ajuste quando fizer sentido.").assertExists()
        click("Metas", false)
        compose.onNodeWithText("O que você quer priorizar?").performScrollTo().performTextReplacement("Descansar")
        click("Salvar meta diária")
        click("Retomar meta diária")
        compose.onNodeWithText("Descansar", substring = true).assertExists()
        compose.onNodeWithText("Assistente").assertDoesNotExist()
        click("Início", false)
        click("Por que essa sugestão?")
        compose.onNodeWithText("4. Sugestão").assertExists()
        compose.onNodeWithText("Nenhuma fonte recuperada. Esta sugestão usa o exemplo da demonstração, não uma consulta ao aparelho.").assertExists()
        click("‹ Voltar", false)
        click("Privacidade", false)
        click("Excluir histórico de conversas")
        compose.onNodeWithText("Excluir histórico de conversas?").assertIsDisplayed()
        click("Cancelar", false)
        // Área técnica só via toques em FluIA; Privacidade usa “Gerenciar acesso às estatísticas”.
        compose.onNodeWithText("Gerenciar autorizações →").assertExists()
        compose.onNodeWithText("Gerenciar consulta do aparelho").assertDoesNotExist()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithText("Privacidade e configurações").assertExists()
        click("‹ Voltar", false)
        click("Metas", false)
        compose.onNodeWithText("Descansar", substring = true).assertExists()
    }
}
