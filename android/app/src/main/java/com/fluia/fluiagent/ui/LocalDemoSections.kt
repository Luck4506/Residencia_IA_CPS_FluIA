package com.fluia.fluiagent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.focus.LauncherApp
import com.fluia.fluiagent.focus.loadLauncherApps
import com.fluia.fluiagent.localdemo.LocalDemoViewModel
import com.fluia.fluiagent.usage.UsageAccessStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Composable
internal fun LocalAnalysisSection(
    model: LocalDemoViewModel,
    access: UsageAccessStatus,
    onCheckin: () -> Unit,
    onProfile: () -> Unit,
    onGoals: () -> Unit,
    onPrivacy: () -> Unit,
) {
    val config = model.settings
    Panel {
        Text("Análise local", style = MaterialTheme.typography.titleLarge)
        Text("A análise ocorre no Mac Mini quando você confirmar a consulta ao aplicativo escolhido.")
        TextButton(onClick = onCheckin, enabled = !model.busy) { Text("Check-in diário") }
        when {
            !model.profileComplete -> TextButton(onClick = onProfile, enabled = !model.busy) {
                Text("Concluir perfil inicial")
            }
            !model.connected -> TextButton(onClick = model::refresh, enabled = !model.busy) {
                Text("Conectar ao servidor local")
            }
            !config.analyze -> TextButton(onClick = onPrivacy) { Text("Autorizar análise em Privacidade") }
            config.target == null -> TextButton(onClick = onGoals) { Text("Escolher aplicativo e meta") }
            access != UsageAccessStatus.GRANTED -> Text("Autorize o acesso ao uso nos ajustes do Android.")
            else -> {
                var confirmation by remember { mutableStateOf<Boolean?>(null) }
                if (config.study) {
                    Button(onClick = { confirmation = true }, enabled = !model.busy) { Text("Analisar interrupções no estudo") }
                }
                if (config.limit != null) {
                    TextButton(onClick = { confirmation = false }, enabled = !model.busy) { Text("Analisar meta diária do app") }
                }
                confirmation?.let { study ->
                    AlertDialog(
                        onDismissRequest = { confirmation = null },
                        title = { Text("Enviar a consulta ao Mac Mini?") },
                        text = {
                            Text(if (study) {
                                "Confirme se os últimos 30 minutos foram um período de estudo. O FluIA envia somente o resumo do app escolhido nessa janela."
                            } else {
                                "O FluIA envia somente o resumo de hoje do app escolhido. Os totais do Android podem incluir uso de fora da janela."
                            })
                        },
                        confirmButton = {
                            TextButton(onClick = { confirmation = null; model.analyze(study) }) {
                                Text(if (study) "Confirmar período e analisar" else "Confirmar e analisar")
                            }
                        },
                        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancelar") } },
                    )
                }
            }
        }
        LocalFeedback(model)
        model.signals?.let {
            if (config.pielot) Text("Pielot · ${signalLabel(it.optString("pielot"))}")
            if (config.overload) Text("Sobrecarga · ${signalLabel(it.optString("sobrecarga"))}")
        }
    }
    if (access == UsageAccessStatus.GRANTED) LocalMonitorCard(onGoals)
    if (access == UsageAccessStatus.GRANTED) model.suggestion?.let { suggestion ->
        AgentSuggestionCard(
            suggestion = suggestion,
            onOpenGoals = onGoals,
            onDismiss = model::dismissSuggestion,
            onNotify = {},
            onAskApply = {},
        )
    }
}

@Composable
internal fun LocalGoalSection(model: LocalDemoViewModel) {
    Panel {
        Text("Aplicativo e meta para análise", style = MaterialTheme.typography.titleLarge)
        if (!model.profileComplete || !model.connected) {
            Text("Conclua o perfil e conecte o servidor local pela tela Início.")
            return@Panel
        }
        val context = LocalContext.current
        val config = model.settings
        var target by remember(config) { mutableStateOf(config.target) }
        var study by remember(config) { mutableStateOf(config.study) }
        var limit by remember(config) { mutableStateOf(config.limit?.toString().orEmpty()) }
        var choosing by remember { mutableStateOf(false) }
        var apps by remember { mutableStateOf<List<LauncherApp>>(emptyList()) }
        LaunchedEffect(Unit) {
            apps = withContext(Dispatchers.IO) { loadLauncherApps(context).filter { it.packageName != context.packageName } }
        }
        val label = apps.firstOrNull { it.packageName == target }?.label ?: target
        TextButton(onClick = { choosing = true }, enabled = !model.busy) {
            Text(label ?: "Escolher aplicativo")
        }
        LocalOption("Reduzir interrupções no estudo", study, !model.busy) { study = it }
        NumberField(limit, { limit = it.take(4) }, "Limite diário do app em minutos (opcional)")
        val minutes = limit.toIntOrNull()
        val validLimit = limit.isBlank() || (minutes != null && minutes in 0..1440)
        Button(
            onClick = { model.saveSettings(config.copy(target = target, study = study, limit = minutes)) },
            enabled = !model.busy && validLimit && ((target != null) == (study || minutes != null)),
        ) { Text("Salvar meta da análise") }
        LocalFeedback(model)
        if (choosing) {
            AlertDialog(
                onDismissRequest = { choosing = false },
                title = { Text("Aplicativo para análise") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        item {
                            TextButton(onClick = { target = null; study = false; limit = ""; choosing = false }) {
                                Text("Nenhum")
                            }
                        }
                        items(apps, key = { it.packageName }) { app ->
                            TextButton(onClick = { target = app.packageName; choosing = false }) { Text(app.label) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { choosing = false }) { Text("Fechar") } },
            )
        }
    }
}

@Composable
internal fun LocalPrivacySection(model: LocalDemoViewModel) {
    Panel {
        Text("Autorizações da análise local", style = MaterialTheme.typography.titleLarge)
        Text("O Mac guarda as preferências autorizadas. Revogar a guarda dos check-ins ou do histórico apaga os respectivos registros.")
        if (!model.profileComplete || !model.connected) {
            Text("Conclua o perfil e conecte o servidor local pela tela Início.")
            return@Panel
        }
        val saved = model.settings
        var config by remember(saved) { mutableStateOf(saved) }
        val enabled = !model.busy
        LocalOption("Autorizar análise de uso no Mac, inclusive na sessão de foco", config.analyze, enabled) { config = config.copy(analyze = it) }
        LocalOption(
            "Autorizar envio automático de observações do monitor", config.automatic, enabled && config.analyze,
        ) { config = config.copy(automatic = it) }
        LocalOption("Consultar a Ação para propor orientação", config.action, enabled && config.analyze) {
            config = config.copy(action = it)
        }
        LocalOption("Guardar check-ins no Mac", config.checkins, enabled) { config = config.copy(checkins = it) }
        LocalOption("Usar padrões do check-in no parecer", config.personalize, enabled && config.checkins) {
            config = config.copy(personalize = it)
        }
        LocalOption(
            "Compartilhar com a Ação o padrão agregado do check-in",
            config.shareCheckins, enabled && config.checkins && config.personalize && config.action && config.analyze,
        ) { config = config.copy(shareCheckins = it) }
        LocalOption("Guardar pareceres e desfechos no Mac", config.history, enabled) {
            config = config.copy(history = it)
        }
        LocalOption("Guardar resumos por dia para o Analista", config.measuredHistory, enabled && config.history) {
            config = config.copy(measuredHistory = it)
        }
        LocalOption(
            "Compartilhar padrões de uso observados com a Ação",
            config.shareHistory, enabled && config.history && config.action && config.analyze,
        ) { config = config.copy(shareHistory = it) }
        Text("Pielot usa somente dias completos de uso verificado no aparelho. Dias sem cobertura ficam em branco, inclusive quando o Android já descartou os eventos.")
        LocalOption("Considerar o sinal experimental Pielot", config.pielot, enabled && config.analyze) {
            config = config.copy(pielot = it)
        }
        Text("A rede de sobrecarga prevê um rótulo experimental quando há 11 medidas válidas. O parecer continua com dados parciais.")
        LocalOption("Considerar o sinal experimental de sobrecarga", config.overload, enabled && config.analyze) {
            config = config.copy(overload = it)
        }
        LocalOption("Prefiro reduzir o uso gradualmente", config.gradual, enabled) {
            config = config.copy(gradual = it)
        }
        var interval by remember(saved) { mutableStateOf(saved.monitorInterval.toString()) }
        NumberField(interval, { interval = it.take(2) }, "Enviar resumos a cada 5–60 min")
        val minutes = interval.toIntOrNull()
        Text("Horário de silêncio diário (opcional)", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(config.quietStart, { config = config.copy(quietStart = it.take(5), quietZone = null) },
                modifier = Modifier.weight(1f), label = { Text("Início HH:mm") }, singleLine = true)
            OutlinedTextField(config.quietEnd, { config = config.copy(quietEnd = it.take(5), quietZone = null) },
                modifier = Modifier.weight(1f), label = { Text("Fim HH:mm") }, singleLine = true)
        }
        val time = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
        val validQuiet = (config.quietStart.isEmpty() && config.quietEnd.isEmpty()) ||
            (time.matches(config.quietStart) && time.matches(config.quietEnd) && config.quietStart != config.quietEnd)
        Button(
            onClick = { model.saveSettings(config.copy(monitorInterval = minutes ?: saved.monitorInterval)) },
            enabled = enabled && validQuiet && minutes != null && minutes in 5..60,
        ) {
            Text("Salvar autorizações")
        }
        LocalFeedback(model)
    }
}

@Composable
internal fun LocalCheckinSection(model: LocalDemoViewModel, onPrivacy: () -> Unit) {
    val today = LocalDate.now()
    Heading("Check-in diário", today.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")))
    if (!model.settings.checkins) {
        Text("Autorize a guarda de check-ins em Privacidade para registrar respostas opcionais.")
        TextButton(onClick = onPrivacy) { Text("Abrir Privacidade") }
        LocalFeedback(model)
        return
    }
    val todayRecord = (0 until model.checkins.length()).mapNotNull { model.checkins.optJSONObject(it) }
        .firstOrNull { it.optString("registrado_em").startsWith(today.toString()) }?.optJSONObject("respostas")
    fun answer(field: String) = todayRecord?.opt(field)?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
    var sleep by remember(todayRecord?.toString()) { mutableStateOf(answer("sono_horas")) }
    var mood by remember(todayRecord?.toString()) { mutableStateOf(answer("humor")) }
    var stress by remember(todayRecord?.toString()) { mutableStateOf(answer("estresse")) }
    Panel {
        Text("Preencha o que quiser. Salvar novamente atualiza o registro de hoje.")
        NumberField(sleep, { sleep = it.take(5) }, "Horas de sono", decimal = true)
        NumberField(mood, { mood = it.take(1) }, "Humor de 1 a 5")
        NumberField(stress, { stress = it.take(1) }, "Estresse de 1 a 5")
        val hours = sleep.replace(',', '.').toDoubleOrNull()
        val moodLevel = mood.toIntOrNull()
        val stressLevel = stress.toIntOrNull()
        val valid = (sleep.isBlank() || (hours != null && hours in 0.0..24.0)) &&
            (mood.isBlank() || (moodLevel != null && moodLevel in 1..5)) && (stress.isBlank() || (stressLevel != null && stressLevel in 1..5))
        Button(
            enabled = !model.busy && valid && listOf(sleep, mood, stress).any { it.isNotBlank() },
            onClick = {
                model.saveCheckin(JSONObject().apply {
                    hours?.let { put("sono_horas", it) }
                    moodLevel?.let { put("humor", it) }
                    stressLevel?.let { put("estresse", it) }
                })
            },
        ) { Text("Salvar check-in de hoje") }
        LocalFeedback(model)
    }
    model.pattern?.takeIf { it.has("inicio") }?.let { pattern ->
        Panel {
            Text("Últimos sete dias", style = MaterialTheme.typography.titleMedium)
            Text("Sono abaixo de 7 h · ${pattern.optInt("ocorrencias")} de ${pattern.optInt("dias_validos")} dias com resposta")
            val stressPattern = pattern.optJSONObject("estresse") ?: JSONObject()
            Text("Estresse em 4 ou 5 · ${stressPattern.optInt("ocorrencias")} de ${stressPattern.optInt("dias_validos")} dias com resposta")
        }
    }
}

@Composable
internal fun LocalHistorySection(model: LocalDemoViewModel) {
    if (model.settings.measuredHistory) Panel {
        Text("Uso observado por dia", style = MaterialTheme.typography.titleLarge)
        Text("Estimativas das janelas recebidas. A cobertura é desconhecida.")
        if (model.measurements.length() == 0) Text("Ainda não chegaram resumos do monitor.")
        for (index in 0 until model.measurements.length()) {
            val item = model.measurements.getJSONObject(index)
            val date = LocalDate.parse(item.getString("dia")).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            val count = item.getInt("janelas")
            val minutes = item.getDouble("minutos_estimados").toInt()
            val duration = if (minutes == 0) "menos de 1 min" else "$minutes min"
            Text("$date · $count janela(s) · $duration nos apps resumidos")
        }
    }
    Panel {
        Text("Histórico das análises locais", style = MaterialTheme.typography.titleLarge)
        when {
            !model.settings.history -> Text("Autorize o histórico em Privacidade para guardar os desfechos das análises.")
            model.history.length() == 0 -> Text("Ainda não há análises registradas.")
            else -> (0 until model.history.length()).forEach { index ->
                val item = model.history.getJSONObject(index)
                val time = OffsetDateTime.parse(item.getString("data")).atZoneSameInstant(java.time.ZoneId.systemDefault())
                val label = when (item.optString("tipo")) {
                    "interrupcoes_estudo" -> "Estudo"
                    "resumo_uso_janela" -> "Monitor contínuo"
                    else -> "Meta diária"
                }
                val outcome = when (item.optString("revisao")) {
                    "aceita" -> "Orientação aprovada"
                    "recusada" -> "Orientação recusada"
                    else -> when (item.optString("encaminhamento")) {
                        "falha_na_sintese" -> "Falha ao concluir o parecer"
                        "parecer_sem_indicacao_para_acao" -> "Parecer sem indicação de intervenção"
                        "bloqueado_por_limitacao_do_usuario" -> "Horário de silêncio"
                        else -> if (item.optString("encaminhamento") == "null") "Análise interrompida"
                            else "Sem intervenção"
                    }
                }
                Text("${time.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))} · $label · $outcome")
                if (item.optString("revisao") == "aceita") Text("Adesão não verificada.", style = MaterialTheme.typography.bodySmall)
            }
        }
        TextButton(onClick = model::refresh, enabled = !model.busy) { Text("Atualizar histórico") }
        LocalFeedback(model)
    }
    if (model.scenarioHistory.length() > 0) Panel {
        Text("Histórico de cenários", style = MaterialTheme.typography.titleLarge)
        Text("Estas rodadas usaram observações fictícias.")
        for (index in 0 until model.scenarioHistory.length()) {
            val item = model.scenarioHistory.getJSONObject(index)
            val time = OffsetDateTime.parse(item.getString("data")).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
            val label = if (item.optString("tipo") == "monitor_foco") "Foco" else "Monitor"
            val result = item.optString("revisao").takeUnless { it.isBlank() || it == "null" }
                ?: item.optString("parecer").takeUnless { it.isBlank() || it == "null" } ?: "interrompida"
            Text("$time · $label · $result")
        }
    }
}

@Composable
private fun LocalOption(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.weight(1f))
    }
}

@Composable
internal fun NumberField(value: String, change: (String) -> Unit, label: String, decimal: Boolean = false) {
    OutlinedTextField(
        value = value, onValueChange = change, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun LocalFeedback(model: LocalDemoViewModel) {
    if (model.busy) Text("Processando no Mac Mini…")
    model.status?.let { Text(it) }
    model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

private fun signalLabel(status: String) = when (status) {
    "sem_dados" -> "dados insuficientes"
    "nao_autorizada" -> "desativado"
    "indisponivel" -> "indisponível"
    else -> "consultado pelo Analista"
}
