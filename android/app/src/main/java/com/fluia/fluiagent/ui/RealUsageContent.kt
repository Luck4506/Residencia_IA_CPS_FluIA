package com.fluia.fluiagent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
    onOpenHabits: () -> Unit = {},
    refreshProgress: Float = 0f,
    onRefreshNow: () -> Unit = onQuery,
    userName: String? = null,
    suggestionSlot: (@Composable () -> Unit)? = null,
) {
    val homeTitle = homeGreeting(userName)
    if (access != UsageAccessStatus.GRANTED || state.result == UsageResult.AccessDenied) {
        Heading(
            if (detailed) "Hábitos" else homeTitle,
            "Autorize o acesso para ver o uso real neste aparelho.",
        )
        Panel {
            Text(
                if (access == UsageAccessStatus.UNAVAILABLE) "Não foi possível verificar o acesso"
                else "Autorize o acesso às estatísticas",
                style = MaterialTheme.typography.titleLarge,
            )
            Text("Nos ajustes do Android, selecione FluIA e permita o acesso ao uso. Isso lê tempos em primeiro plano; não lê mensagens, fotos ou senhas.")
            PrimaryAction("Permitir acesso ao uso", onManageAccess)
            TextButton(onClick = onRefreshAccess) { Text("Verificar autorização novamente") }
            UsageAccessHelp()
        }
        if (settingsError) {
            Text("Abra as configurações do Android e procure Acesso ao uso.", color = MaterialTheme.colorScheme.error)
        }
        return
    }

    if (!detailed && state.preset != UsagePeriodPreset.TODAY) {
        Heading(homeTitle, "Carregando o uso de hoje…")
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Heading(
            title = if (detailed) "Hábitos" else homeTitle,
            subtitle = if (detailed) {
                periodSubtitle(state.preset)
            } else {
                "Veja como está o seu uso hoje em relação à sua meta."
            },
            modifier = Modifier.weight(1f),
        )
        UsageRefreshIcon(
            progress = refreshProgress,
            loading = state.loading,
            onRefresh = onRefreshNow,
        )
    }
    if (detailed) UsagePeriodChoices(state.preset, state.loading, onSelectPeriod)

    if (state.loading && state.result == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Carregando uso…", style = MaterialTheme.typography.bodySmall)
        return
    }
    if (state.loading) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 4.dp))
    }

    when (val result = state.result) {
        null -> Notice("Preparando a primeira consulta deste período…")
        UsageResult.AccessDenied -> Unit
        is UsageResult.Failure -> Notice(result.message)
        is UsageResult.Success -> {
            val report = result.report
            if (report.source != UsageSource.ANDROID_USAGE_STATS) {
                Notice("A origem deste relatório não é o Android. Atualize; exemplos não são exibidos neste modo.")
                return
            }
            if (report.apps.isEmpty()) {
                Notice("Nenhum registro retornado. Isso não comprova uso zero. Utilize algum aplicativo e atualize mais tarde.")
                return
            }

            val total = report.apps.sumOf { it.foregroundTimeMs }
            val totalMinutes = (total / 60_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val sorted = report.apps.sortedByDescending { it.foregroundTimeMs }
            val date = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(state.zone)

            val canCompareGoal = state.preset == UsagePeriodPreset.TODAY &&
                report.requestedPeriod.start.atZone(state.zone).toLocalDate() == LocalDate.now(state.zone)
            if (!detailed) {
                HomeSummaryCard(
                    title = "Uso de hoje",
                    totalMs = total,
                    totalMinutes = totalMinutes,
                    goal = goal,
                    canCompareGoal = canCompareGoal,
                    updatedLabel = date.format(report.collectedAt),
                    periodLabel = "${date.format(report.requestedPeriod.start)} até ${date.format(report.requestedPeriod.end)}",
                    onDefineGoal = onDefineGoal,
                )
                suggestionSlot?.invoke()
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Mais utilizados hoje", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onOpenHabits) { Text("Ver detalhes ›") }
                }
                // Início: um único card com a lista (padrão do design).
                Panel {
                    sorted.take(3).forEachIndexed { index, app ->
                        AppUsageRow(
                            name = app.appName,
                            duration = formatUsageDuration(app.foregroundTimeMs),
                            share = if (total == 0L) 0f else (app.foregroundTimeMs.toDouble() / total).toFloat(),
                            showDivider = index < 2 && sorted.size > 1,
                        )
                    }
                    Text(
                        "Mostrando ${minOf(3, sorted.size)} de ${sorted.size} aplicativos · total ${formatUsageDuration(total)}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                HomeSummaryCard(
                    title = if (state.preset == UsagePeriodPreset.TODAY) "Uso de hoje" else "Total do período",
                    totalMs = total,
                    totalMinutes = totalMinutes,
                    goal = goal,
                    canCompareGoal = canCompareGoal,
                    updatedLabel = date.format(report.collectedAt),
                    periodLabel = "${date.format(report.requestedPeriod.start)} até ${date.format(report.requestedPeriod.end)}",
                    onDefineGoal = onDefineGoal,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Uso por aplicativo", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Toque para detalhar",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Hábitos: um card por app (detalhamento).
                sorted.forEach { app ->
                    var expanded by remember(app.packageName, report.collectedAt) { mutableStateOf(false) }
                    Panel {
                        TextButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            AppAvatar(app.appName)
                            Spacer(Modifier.width(12.dp))
                            Text(app.appName, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(formatUsageDuration(app.foregroundTimeMs))
                            Text("  ›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LinearProgressIndicator(
                            progress = {
                                if (total == 0L) 0f
                                else (app.foregroundTimeMs.toDouble() / total).toFloat().coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.secondaryContainer,
                        )
                        if (expanded) {
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                            Text("Categoria: ${app.category ?: "não informada"}")
                            Text("Entradas em primeiro plano observadas: ${app.observedForegroundEntries ?: "indisponíveis"}")
                            Text(
                                "Entradas observadas não equivalem a uma contagem exata de aberturas.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Panel(tonal = true) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total detalhado", style = MaterialTheme.typography.titleMedium)
                        Text(formatUsageDuration(total), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSummaryCard(
    title: String,
    totalMs: Long,
    totalMinutes: Int,
    goal: DailyGoal?,
    canCompareGoal: Boolean,
    updatedLabel: String,
    periodLabel: String,
    onDefineGoal: () -> Unit,
) {
    Panel {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (goal != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.primary,
                    onClick = onDefineGoal,
                ) {
                    Text(
                        if (goal.active) "Meta diária: ${minutesLabel(goal.minutes)}" else "Meta pausada",
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            } else {
                TextButton(onClick = onDefineGoal) { Text("Definir meta") }
            }
        }
        Text(periodLabel, style = MaterialTheme.typography.bodySmall)
        Text(formatUsageDuration(totalMs), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
        if (goal != null && canCompareGoal) {
            Text(goalComparison(totalMinutes, goal.minutes, goal.active), style = MaterialTheme.typography.bodyMedium)
            val ratio = if (!goal.active || goal.minutes <= 0) 0f
            else (totalMinutes.toFloat() / goal.minutes).coerceAtLeast(0f)
            val within = ratio.coerceIn(0f, 1f)
            val overShare = if (ratio > 1f) ((ratio - 1f) / ratio).coerceIn(0f, 0.4f) else 0f
            val withinShare = if (ratio > 1f) 1f - overShare else within
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .padding(0.dp),
                ) {
                    Surface(
                        Modifier.fillMaxSize(),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {}
                    Row(Modifier.fillMaxSize()) {
                        if (withinShare > 0f) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .weight(withinShare)
                                    .padding(0.dp),
                            ) {
                                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.primary, shape = CircleShape) {}
                            }
                        }
                        if (overShare > 0f) {
                            Box(Modifier.fillMaxHeight().weight(overShare)) {
                                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.secondary) {}
                            }
                        }
                        if (ratio < 1f) {
                            Spacer(Modifier.weight((1f - within).coerceAtLeast(0.001f)))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("0 h", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Meta: ${minutesLabel(goal.minutes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (goal == null) {
            Text("Defina uma meta para comparar com o uso de hoje.", style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "Estimativa por eventos do Android · atualizado: $updatedLabel",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AppUsageRow(name: String, duration: String, share: Float, showDivider: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppAvatar(name)
            Spacer(Modifier.width(12.dp))
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(duration, style = MaterialTheme.typography.bodyLarge)
        }
        LinearProgressIndicator(
            progress = { share.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.secondaryContainer,
        )
        if (showDivider) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun AppAvatar(name: String) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(
            name.take(2).uppercase(),
            Modifier.padding(10.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

private fun periodSubtitle(preset: UsagePeriodPreset) = when (preset) {
    UsagePeriodPreset.TODAY -> "Período: hoje, desde a meia-noite local."
    UsagePeriodPreset.LAST_7_DAYS -> "Período: últimas 168 horas."
    UsagePeriodPreset.LAST_72_HOURS -> "Período: últimas 72 horas."
    UsagePeriodPreset.LAST_24_HOURS -> "Período: últimas 24 horas."
}

/** Os quatro intervalos ficam na tela de hábitos. Trocar um dispara consulta (com cache). */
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
internal fun RealGoalsContent(
    goal: DailyGoal?,
    busy: Boolean,
    error: String?,
    onSave: (DailyGoal) -> Unit,
    onDelete: () -> Unit,
) {
    UnifiedGoalsSection(
        dailyGoal = goal,
        goalBusy = busy,
        goalError = error,
        onSaveDailyGoal = onSave,
        onDeleteDailyGoal = onDelete,
    )
}
