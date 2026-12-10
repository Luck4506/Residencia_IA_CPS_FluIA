package com.fluia.fluiagent.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.LocalDemoViewModel
import com.fluia.fluiagent.localdemo.LocalScenarios

@Composable
internal fun LocalScenariosPanel(model: LocalDemoViewModel, openPrivacy: () -> Unit) {
    val context = LocalContext.current
    val state by LocalScenarios.state.collectAsState()
    val suggestion by LocalAdvice.scenarioCard.collectAsState()
    var selectedApp by rememberSaveable { mutableStateOf<String?>(null) }
    Heading("Cenários locais", "O FluIA usa seu cadastro e suas autorizações com observações de uso fictícias.")
    Panel {
        when {
            model.busy -> Text("Consultando cadastro…")
            !model.profileComplete -> Text("Conclua o cadastro do FluIA para rodar cenários.")
            !model.connected -> Text("Conecte o servidor local para consultar o cadastro.")
            !model.settings.analyze -> Text("Autorize a análise do uso em Privacidade.")
            !model.settings.automatic -> Text("Autorize o monitor contínuo em Privacidade para testar as janelas periódicas.")
        }
        if (!model.settings.analyze || !model.settings.automatic) {
            TextButton(onClick = openPrivacy) { Text("Abrir Privacidade") }
        }
        val enabled = model.profileComplete && model.connected && model.settings.analyze && !model.busy && !state.running
        listOf(
            Triple("rotina", "Uso corriqueiro", true),
            Triple("madrugada", "Quatro horas de madrugada", true),
            Triple("diurno", "Uso intermitente à tarde", true),
            Triple("foco", "Foco com excesso", false),
            Triple("pos_foco", "Foco já encerrado", false),
            Triple("fim_durante", "Foco termina durante a análise", false),
        ).forEach { (name, label, monitor) ->
            OutlinedButton(
                onClick = { LocalScenarios.run(context, name, selectedApp.takeIf { monitor }) },
                enabled = enabled && (!monitor || model.settings.automatic),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(label) }
        }
        if (state.running && !state.closed) {
            TextButton(onClick = LocalScenarios::endOccurrence) { Text("Encerrar ocorrência agora") }
        }
        TextButton(
            onClick = { LocalScenarios.reset(context, model::refresh) },
            enabled = model.profileComplete && model.connected && !model.busy && !state.running,
        ) { Text("Limpar histórico de cenários") }
    }
    if (state.lines.isNotEmpty()) Panel {
        state.lines.forEach { Text(it) }
    }
    suggestion?.let { approved ->
        Panel {
            Text("Orientação do cenário · telemetria fictícia")
            Text(approved.body)
            TextButton(onClick = { LocalAdvice.dismissScenario(context) }) { Text("Fechar orientação") }
        }
    }
    Panel {
        val selection = selectedApp?.let(::setOf) ?: emptySet()
        AllowedAppsPicker(
            selected = selection,
            onSelectedChange = { next -> selectedApp = (next - selection).firstOrNull() ?: next.firstOrNull() },
            enabled = !state.running,
            title = "App usado na janela fictícia",
            description = "Escolher um app instalado permite demonstrar finalidades que você declarou para ele.",
            suggestDefaults = false,
        )
        if (selectedApp != null) {
            TextButton(onClick = { selectedApp = null }, enabled = !state.running) { Text("Usar app fictício") }
        }
    }
}
