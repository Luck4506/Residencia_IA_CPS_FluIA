package com.fluia.fluiagent

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluia.fluiagent.profile.LocalProfileRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Use somente no AVD descartável pareado à ponte de validação. */
@RunWith(AndroidJUnit4::class)
class ScenarioProfileTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun perfilDoOnboardingChegaAoAnalistaEContinuaSalvo() {
        assumeTrue(BuildConfig.LOCAL_SCENARIOS && BuildConfig.LOCAL_DEMO_PORT == 28767)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val profiles = LocalProfileRepository(context, "guest")
        check(profiles.read() == null) { "Use uma instalação limpa no AVD reservado para teste." }
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        var activity = instrumentation.startActivitySync(intent) as MainActivity

        fun exists(text: String, substring: Boolean = false, timeout: Long = 15_000) {
            compose.waitUntil(timeoutMillis = timeout) {
                compose.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty()
            }
        }

        fun tap(text: String, scroll: Boolean = true) {
            exists(text)
            val node = compose.onNodeWithText(text)
            if (scroll) node.performScrollTo()
            node.performClick()
        }

        fun conferirJanela(hora: String) {
            tap("Cenários")
            tap("Quatro horas de madrugada")
            exists("Trecho contínuo enviado · 00:00–04:00", substring = true, timeout = 90_000)
            compose.onNodeWithText("Horário habitual enviado · $hora").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Sobrecarga · sem_dados").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Check-in no parecer · sem_padrao_elegivel").performScrollTo().assertIsDisplayed()
            exists("Síntese do Analista ·", substring = true)
            compose.onNodeWithText("Síntese do Analista ·", substring = true).performScrollTo().assertIsDisplayed()
            tap("Limpar histórico de cenários")
            exists("Histórico de cenários limpo.")
        }

        fun editarHora(hora: String) {
            tap("‹ Voltar", scroll = false)
            tap("Privacidade", scroll = false)
            tap("Editar horário de dormir e finalidade dos apps")
            exists("Horário habitual de dormir (HH:mm)")
            compose.onNodeWithText("Horário habitual de dormir (HH:mm)")
                .performScrollTo().performTextReplacement(hora)
            tap("Salvar contexto de uso")
            exists("Preferências salvas.")
            tap("Continuar")
            tap("‹ Voltar", scroll = false)
        }

        try {
            exists("Como você gostaria de ser chamado(a)?")
            tap("Prefiro não informar")
            listOf(
                "À noite, antes de dormir",
                "Reduzir o uso à noite",
                "Estudo",
                "Às vezes",
                "Uma sugestão de pausa",
                "Preciso manter apps de estudo ou trabalho acessíveis",
                "Apenas dentro do aplicativo",
            ).forEach { option ->
                tap(option)
                tap("Salvar e continuar")
            }
            tap("Concluir perfil")
            exists("Horário habitual de dormir (HH:mm)")
            compose.onNodeWithText("Horário habitual de dormir (HH:mm)")
                .performScrollTo().performTextReplacement("22:00")
            tap("Salvar contexto de uso")
            exists("Preferências salvas.")
            tap("Continuar")
            val original = requireNotNull(profiles.read())
            tap("Privacidade", scroll = false)
            listOf(
                "Autorizar análise de uso no Mac, inclusive na sessão de foco",
                "Autorizar envio automático de observações do monitor",
                "Consultar a Ação para propor orientação",
                "Guardar check-ins no Mac",
                "Usar padrões do check-in no parecer",
                "Guardar pareceres e desfechos no Mac",
                "Guardar resumos por dia para o Analista",
                "Considerar o sinal experimental Pielot",
                "Considerar o sinal experimental de sobrecarga",
            ).forEach { tap(it) }
            tap("Salvar autorizações")
            exists("Preferências salvas.")
            tap("‹ Voltar", scroll = false)
            tap("Check-in diário")
            exists("Horas de sono")
            compose.onNodeWithText("Horas de sono").performScrollTo().performTextReplacement("5.5")
            tap("Salvar check-in de hoje")
            exists("Check-in de hoje salvo.")
            tap("‹ Voltar", scroll = false)
            conferirJanela("22:00")
            editarHora("08:00")
            conferirJanela("08:00")
            editarHora("")
            conferirJanela("não informado")
            assertEquals(original, profiles.read())

            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            activity = instrumentation.startActivitySync(intent) as MainActivity
            exists("Privacidade")
            tap("Check-in diário")
            exists("5.5")
            assertNotNull(profiles.read())
            assertEquals(original.id, profiles.read()?.id)
            println("FluIA Cenários · 22:00, 08:00 e horário vazio comparados na mesma janela pela interface")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
