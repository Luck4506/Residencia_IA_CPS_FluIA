package com.fluia.fluiagent

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.fluia.fluiagent.profile.profileQuestions
import com.fluia.fluiagent.ui.ProfileAnswerChoices
import com.fluia.fluiagent.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test

/** Apenas estado sintético: não lê uso, não salva perfil e não chama a rede. */
class ProfileChoicesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun multipleChoicesAndExclusiveOptionHaveAccessibleState() {
        val question = profileQuestions.first { it.id == "essential_use" }
        compose.setContent {
            var selected by remember { mutableStateOf(emptyList<String>()) }
            MyApplicationTheme {
                Column {
                    ProfileAnswerChoices(question, selected, false) { selected = question.toggle(selected, it) }
                }
            }
        }
        compose.onNodeWithText("Estudo").performClick().assertIsOn()
        compose.onNodeWithText("Comunicação e cuidado de outras pessoas").performClick().assertIsOn()
        compose.onNodeWithText("Estudo").assertIsOn()
        compose.onNodeWithText("Não tenho uma atividade específica").performClick().assertIsOn()
        compose.onNodeWithText("Estudo").assertIsOff()
        compose.onNodeWithText("Comunicação e cuidado de outras pessoas").assertIsOff()
    }
}
