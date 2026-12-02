package com.fluia.fluiagent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.goals.DailyGoal
import com.fluia.fluiagent.usage.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Não confunde permissão, lista vazia, falha e ausência de consulta com uso zero. */
@Composable
internal fun RealUsageContent(
    state: UsageUiState,
    access: UsageAccessStatus,
    settingsError: Boolean,
    detailed: Boolean,
    goal: DailyGoal?,
    onManageAccess: () -> Unit,
    onRefreshAccess: () -> Unit,
    onQuery: () -> Unit,
    onSelectPeriod: (UsagePeriodPreset) -> Unit,
    onDefineGoal: () -> Unit,
) {
    Heading(if (detailed) "Seus hábitos" else "Seu uso no aparelho",
        "Consulte as estatísticas do Android. Nenhum dado desta tela é enviado ao assistente.")
    if (detailed) UsagePeriodChoices(state.preset, state.loading, onSelectPeriod)
    if (access != UsageAccessStatus.GRANTED || state.result == UsageResult.AccessDenied) {
        Panel {
            Text(if (access == UsageAccessStatus.UNAVAILABLE) "Não foi possível verificar o acesso" else "Autorize o acesso às estatísticas", style = MaterialTheme.typography.titleLarge)
            Text("Nos ajustes do Android, selecione FluIA e permita o acesso ao uso. Isso permite ler aplicativos utilizados e suas durações; não lê mensagens, fotos ou senhas.")
            PrimaryAction("Permitir acesso ao uso", onManageAccess)
            TextButton(onClick = onRefreshAccess) { Text("Verificar autorização novamente") }
        }
        if (settingsError) Text("Abra as configurações do Android e procure Acesso ao uso.", color = MaterialTheme.colorScheme.error)
        return
    }
    Text(if (state.preset == UsagePeriodPreset.TODAY) "Período: hoje, desde a meia-noite local."
        else "Período: ${when (state.preset) { UsagePeriodPreset.LAST_7_DAYS -> "últimas 168 horas"; UsagePeriodPreset.LAST_72_HOURS -> "últimas 72 horas"; else -> "últimas 24 horas" }}.",
        style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onQuery, enabled = !state.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (state.loading) "Consultando…" else if (state.result != null) "Atualizar uso" else "Consultar uso")
    }
    if (state.loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    when (val result = state.result) {
        null -> Notice("Ainda não há consulta neste período. Toque em Consultar uso para carregar os dados reais do aparelho.")
        UsageResult.AccessDenied -> Unit // Tratado antes de qualquer relatório.
        is UsageResult.Failure -> Notice(result.message)
        is UsageResult.Success -> {
            val report = result.report
            if (report.source != UsageSource.ANDROID_USAGE_STATS) {
                Notice("A origem deste relatório não é o Android. Consulte novamente; exemplos não são exibidos neste modo.")
                return
            }
            val date = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(state.zone)
            Text("Fonte: estatísticas do Android\nSolicitado: ${date.format(report.requestedPeriod.start)} – ${date.format(report.requestedPeriod.end)}\nConsultado em: ${date.format(report.collectedAt)}", style = MaterialTheme.typography.bodySmall)
            if (report.apps.isEmpty()) {
                Notice("Nenhum registro retornado. Isso não comprova uso zero. Utilize algum aplicativo e consulte novamente mais tarde.")
                return
            }
            val total = report.apps.sumOf { it.foregroundTimeMs }
            Panel {
                Text("Tempo em primeiro plano somado", style = MaterialTheme.typography.titleMedium)
                Text(formatUsageDuration(total), style = MaterialTheme.typography.headlineLarge)
                Text("O Android pode incluir intervalos maiores que os solicitados e demorar a atualizar os valores. A soma por aplicativo não é uma medição exata do tempo de tela.", style = MaterialTheme.typography.bodySmall)
                if (!detailed) {
                    if (goal == null) {
                        Text("Você ainda não definiu sua meta pessoal.")
                        TextButton(onClick = onDefineGoal) { Text("Definir minha meta") }
                    } else if (state.preset == UsagePeriodPreset.TODAY &&
                        report.requestedPeriod.start.atZone(state.zone).toLocalDate() == LocalDate.now(state.zone)) {
                        Text("Meta diária: ${minutesLabel(goal.minutes)}", style = MaterialTheme.typography.titleMedium)
                        Text("Comparação aproximada: " + goalComparison((total / 60_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), goal.minutes, goal.active))
                    } else Text("Atualize a consulta de hoje para comparar com sua meta diária.")
                }
            }
            Text(if (detailed) "Aplicativos no período" else "Mais utilizados", style = MaterialTheme.typography.titleLarge)
            val sorted = report.apps.sortedByDescending { it.foregroundTimeMs }
            val visible = if (detailed) sorted else sorted.take(3)
            Text("Mostrando ${visible.size} de ${sorted.size} aplicativos retornados.", style = MaterialTheme.typography.bodySmall)
            visible.forEach { app ->
                var expanded by remember(app.packageName, report.collectedAt) { mutableStateOf(false) }
                Panel {
                    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                        Text(app.appName, Modifier.weight(1f))
                        Text(formatUsageDuration(app.foregroundTimeMs))
                    }
                    LinearProgressIndicator(progress = { if (total == 0L) 0f else (app.foregroundTimeMs.toDouble() / total).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    if (expanded) {
                        Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                        Text("Categoria: ${app.category ?: "não informada"}")
                        Text("Entradas em primeiro plano observadas: ${app.observedForegroundEntries ?: "indisponíveis"}")
                        Text("Entradas observadas não equivalem a uma contagem exata de aberturas.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/** Os quatro intervalos ficam na tela de hábitos. Trocar um não inicia a consulta. */
@Composable
private fun UsagePeriodChoices(
    selected: UsagePeriodPreset,
    loading: Boolean,
    onSelect: (UsagePeriodPreset) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UsagePeriodPreset.entries.forEach { preset ->
            FilterChip(
                selected = selected == preset,
                onClick = { onSelect(preset) },
                enabled = !loading,
                label = { Text(periodChipLabel(preset)) },
            )
        }
    }
}

private fun periodChipLabel(preset: UsagePeriodPreset) = when (preset) {
    UsagePeriodPreset.TODAY -> "Hoje"
    UsagePeriodPreset.LAST_24_HOURS -> "24h"
    UsagePeriodPreset.LAST_72_HOURS -> "72h"
    UsagePeriodPreset.LAST_7_DAYS -> "Últimos 7 dias"
}

@Composable
internal fun RealGoalsContent(goal: DailyGoal?, busy: Boolean, error: String?, onSave: (DailyGoal) -> Unit, onDelete: () -> Unit) {
    // Um formulário só: meta diária + sessão de foco (antes havia dois blocos redundantes).
    UnifiedGoalsSection(
        dailyGoal = goal,
        goalBusy = busy,
        goalError = error,
        onSaveDailyGoal = onSave,
        onDeleteDailyGoal = onDelete,
    )
}
