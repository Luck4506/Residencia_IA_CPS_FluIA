package com.fluia.fluiagent.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fluia.fluiagent.localdemo.LocalDemoViewModel

@Composable
internal fun LocalProfileContextSection(model: LocalDemoViewModel, onDone: () -> Unit) {
    Heading("Contexto de uso", "Estas preferências são opcionais e podem ser editadas em Privacidade.")
    Panel {
        if (!model.connected) {
            Text("Conecte o servidor local para salvar estas preferências no Mac.")
            TextButton(onClick = model::refresh, enabled = !model.busy) { Text("Conectar ao servidor local") }
        } else {
            val saved = model.settings
            var bedtime by remember(saved) { mutableStateOf(saved.usualBedtime) }
            var study by remember(saved) { mutableStateOf(saved.declaredStudy) }
            var work by remember(saved) { mutableStateOf(saved.declaredWork) }
            OutlinedTextField(
                bedtime, { bedtime = it.take(5) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Horário habitual de dormir (HH:mm)") },
                singleLine = true,
            )
            Text("Esse horário é uma declaração de rotina e funciona separadamente do horário de silêncio.")
            AllowedAppsPicker(
                study, { if (it.size <= 20) study = it }, !model.busy,
                title = "Apps que você usa para estudo", description = "Marque os apps que você costuma usar para estudar.",
                suggestDefaults = false,
            )
            if (study.isNotEmpty()) TextButton(onClick = { study = emptySet() }) { Text("Limpar apps de estudo") }
            AllowedAppsPicker(
                work, { if (it.size <= 20) work = it }, !model.busy,
                title = "Apps que você usa para trabalho", description = "Marque os apps que você costuma usar para trabalhar.",
                suggestDefaults = false,
            )
            if (work.isNotEmpty()) TextButton(onClick = { work = emptySet() }) { Text("Limpar apps de trabalho") }
            val valid = bedtime.isBlank() || bedtime.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))
            Button(
                onClick = { model.saveSettings(saved.copy(usualBedtime = bedtime, declaredStudy = study, declaredWork = work)) },
                enabled = valid && !model.busy,
            ) { Text("Salvar contexto de uso") }
        }
        LocalFeedback(model)
        TextButton(onClick = onDone, enabled = !model.busy) { Text("Continuar") }
    }
}
