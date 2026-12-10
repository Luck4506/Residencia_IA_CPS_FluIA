package com.fluia.fluiagent.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fluia.fluiagent.focus.*
import com.fluia.fluiagent.goals.DailyGoal
import com.fluia.fluiagent.goals.GoalMonitorService
import com.fluia.fluiagent.goals.GoalMonitorSettings
import com.fluia.fluiagent.goals.GoalMonitorSettingsStore
import com.fluia.fluiagent.ui.theme.FluiaTextFieldShape
import com.fluia.fluiagent.ui.theme.fluiaOutlinedFieldColors
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Resumo compacto; a edição principal fica em Metas. */
@Composable
fun FocusPanel(onUseGoal: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val store = remember { FocusStore.get(context) }
    val state by store.state.collectAsState()
    var opened by remember { mutableStateOf(false) }
    val session = state.session
    val active = session?.status == "ativo"
    OutlinedCard(modifier = Modifier.fillMaxWidth(), onClick = { opened = true }) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${state.config.objective} · ${when {
                    active -> "validando"
                    state.validationArmed -> "validação armada"
                    else -> "monitor em espera"
                }}",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                if (session == null) {
                    "${state.config.durationMinutes} min · limite fora do foco: ${state.config.distractionLimitMinutes} min"
                } else {
                    "${session.status} · fora do foco: ${duration(session.outsideMs)} · toque para detalhes"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (opened) {
        FocusDialog(
            state = state,
            store = store,
            onDismiss = { opened = false },
            onUseGoal = onUseGoal?.let { prepare ->
                { text ->
                    prepare(text)
                    opened = false
                }
            },
        )
    }
}

/**
 * Meta diária e sessão compartilham objetivo, mas têm durações independentes.
 * Salvar a meta diária não exige configurar nem iniciar uma sessão.
 */
@Composable
fun UnifiedGoalsSection(
    dailyGoal: DailyGoal?,
    goalBusy: Boolean,
    goalError: String?,
    onSaveDailyGoal: (DailyGoal) -> Unit,
    onDeleteDailyGoal: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember { FocusStore.get(context) }
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val sessionActive = state.session?.status == "ativo"

    var objective by remember(dailyGoal?.objective, state.config.objective) {
        mutableStateOf(dailyGoal?.objective ?: state.config.objective)
    }
    var dailyMinutes by remember(dailyGoal?.minutes) {
        mutableStateOf((dailyGoal?.minutes ?: 180).toFloat())
    }
    var minutes by remember(state.config.durationMinutes) {
        mutableStateOf(state.config.durationMinutes.toFloat().coerceIn(5f, 240f))
    }
    var limit by remember(state.config.distractionLimitMinutes) {
        mutableStateOf(state.config.distractionLimitMinutes.toString())
    }
    var packages by remember(state.config.allowedPackages) {
        mutableStateOf(state.config.allowedPackages)
    }
    var routine by remember { mutableStateOf(GoalMonitorSettingsStore.read(context)) }
    var bedtimeText by remember { mutableStateOf(routine.bedtime) }
    var graceText by remember { mutableStateOf(routine.graceMinutes.toString()) }
    var routineMessage by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val locked = sessionActive || busy || goalBusy
    val usageGranted = UsageAccessChecker(context).checkAccess() == UsageAccessStatus.GRANTED

    fun ensureMonitor() {
        FocusMonitorBootstrap.ensureChannels(context)
        FocusMonitorBootstrap.requestValidation(context)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            ensureMonitor()
            message = "Monitor atualizado."
        } else {
            message = "Notificações recusadas. O monitor em espera precisa delas para ficar visível."
        }
    }

    fun persistRoutine(value: GoalMonitorSettings) {
        try {
            GoalMonitorSettingsStore.save(context, value)
            routine = value
            GoalMonitorService.refresh(context)
            routineMessage = if (value.enabled) "Monitor de metas ativado." else "Configuração de rotina salva."
        } catch (_: Exception) {
            routineMessage = "Não foi possível salvar o monitor de metas."
        }
    }
    val routinePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) persistRoutine(routine.copy(enabled = true))
        else routineMessage = "Autorize notificações para ativar os avisos de metas."
    }

    fun save(arm: Boolean) {
        if (locked) return
        val duration = minutes.toInt().coerceIn(5, 240)
        val distraction = limit.toIntOrNull() ?: -1
        val config = try {
            FocusConfig(objective.trim(), duration, distraction, packages)
        } catch (error: IllegalArgumentException) {
            message = error.message
            return
        }
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.saveConfig(config, armValidation = arm) }
                message = if (arm) {
                    "Configuração salva. Início da sessão solicitado."
                } else {
                    "Configuração salva. Sessão não iniciada."
                }
                if (arm) {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED
                    ) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        ensureMonitor()
                    }
                }
            } catch (_: Exception) {
                message = "Não foi possível salvar. Encerre a sessão ativa ou confira o armazenamento."
            } finally {
                busy = false
            }
        }
    }

    Heading(
        "Metas e foco",
        "Escolha uma referência para o dia e, se quiser, inicie uma sessão de foco.",
    )
    if (goalBusy || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    goalError?.let { Notice(it) }
    Panel {
        BadgeLabel(
            when {
                sessionActive -> "Sessão de foco em andamento"
                state.validationArmed -> "Início da sessão solicitado"
                dailyGoal != null && dailyGoal.active -> "Meta diária salva · sessão parada"
                dailyGoal != null -> "Meta pausada"
                else -> "Configure sua meta"
            },
        )
        Text("1. Sua meta diária", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            objective,
            { objective = it.take(200) },
            enabled = !locked,
            modifier = Modifier.fillMaxWidth(),
            shape = FluiaTextFieldShape,
            colors = fluiaOutlinedFieldColors(),
            label = { Text("O que você quer priorizar?") },
            placeholder = { Text("Ex.: estudar para uma prova") },
        )
        Text("Referência de uso por dia: ${minutesLabel(dailyMinutes.toInt())}")
        Slider(value = dailyMinutes, onValueChange = { dailyMinutes = it }, enabled = !locked,
            valueRange = 30f..480f, steps = 89)
        Text("Comparada com o uso total de hoje. Não bloqueia aplicativos.", style = MaterialTheme.typography.bodySmall)
        Button(
            onClick = {
                onSaveDailyGoal(DailyGoal(dailyMinutes.toInt(), objective.trim(), dailyGoal?.active ?: true))
            },
            enabled = !locked && objective.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Salvar meta diária") }
        if (dailyGoal != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onSaveDailyGoal(dailyGoal.copy(active = !dailyGoal.active)) }, enabled = !locked) {
                    Text(if (dailyGoal.active) "Pausar meta diária" else "Retomar meta diária")
                }
                TextButton(onClick = onDeleteDailyGoal, enabled = !locked) { Text("Excluir meta diária") }
            }
        }
        HorizontalDivider()
        Text("2. Horário de descanso (opcional)", style = MaterialTheme.typography.titleMedium)
        Text("Inspirado no cenário de madrugada: escolha a hora em que pretende encerrar o uso. Um aviso pode aparecer se houver uso observado nas 8 horas seguintes.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            bedtimeText, { bedtimeText = it.take(5) }, enabled = !goalBusy,
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Horário planejado (HH:mm)") },
            placeholder = { Text("22:00") },
            supportingText = { Text("Deixe em branco para acompanhar só a meta diária.") },
        )
        OutlinedTextField(
            graceText, { graceText = it.filter(Char::isDigit).take(2) }, enabled = !goalBusy,
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Avisar após quantos minutos de uso?") },
        )
        val validTime = bedtimeText.isBlank() || bedtimeText.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))
        val validGrace = graceText.toIntOrNull() in 1..60
        Button(
            onClick = { persistRoutine(routine.copy(bedtime = bedtimeText, graceMinutes = graceText.toInt())) },
            enabled = !goalBusy && validTime && validGrace,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Salvar horário de descanso") }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Avisos automáticos das metas", modifier = Modifier.weight(1f))
            Switch(checked = routine.enabled, onCheckedChange = { enabled ->
                if (!enabled) persistRoutine(routine.copy(enabled = false))
                else if (!usageGranted) routineMessage = "Autorize o acesso ao uso antes de ativar o monitor."
                else if (dailyGoal?.active != true && routine.bedtime.isBlank())
                    routineMessage = "Salve uma meta diária ou um horário de descanso antes de ativar."
                else if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                    routinePermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else persistRoutine(routine.copy(enabled = true))
            })
        }
        routineMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text("O monitor usa dados locais e não envia esse aviso ao servidor. O Android pode atrasar verificações em repouso; o aviso não indica se você dormiu.",
            style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("3. Sessão de foco (opcional)", style = MaterialTheme.typography.titleMedium)
        Text("Acompanhe um período de estudo ou trabalho. O FluIA avisa ao ultrapassar o tempo fora dos apps escolhidos; todos os apps continuam acessíveis.",
            style = MaterialTheme.typography.bodySmall)
        Text("Duração da sessão: ${minutesLabel(minutes.toInt())}")
        Slider(
            value = minutes,
            onValueChange = { minutes = it },
            enabled = !locked,
            valueRange = 5f..240f,
            steps = 46,
        )
        OutlinedTextField(
            limit,
            { limit = it.take(3) },
            enabled = !locked,
            modifier = Modifier.fillMaxWidth(),
            shape = FluiaTextFieldShape,
            colors = fluiaOutlinedFieldColors(),
            label = { Text("Avisar após quantos minutos em outros apps?") },
            supportingText = { Text("Tempo acumulado na sessão: de 0 a ${minutes.toInt()} minutos.") },
        )
        AllowedAppsPicker(
            selected = packages,
            onSelectedChange = { packages = it },
            enabled = !locked,
        )
        message?.let { Text(it) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (sessionActive) {
            Button(
                onClick = {
                    // startService (não foreground): o serviço já está em FG; só entrega o STOP.
                    context.applicationContext.startService(
                        Intent(context.applicationContext, FocusMonitorService::class.java)
                            .setAction(FocusMonitorService.STOP),
                    )
                    message = "Encerrando e salvando a última leitura…"
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Encerrar sessão") }
        } else {
            if (!usageGranted) {
                TextButton(
                    onClick = {
                        if (!openPermissionSettings(context, usageSettingsIntents())) {
                            message = "Abra as configurações do Android e autorize o acesso ao uso do FluIA."
                        }
                    },
                ) { Text("Autorizar acesso ao uso") }
                UsageAccessHelp()
            }
            Button(
                onClick = { save(arm = true) },
                enabled = !locked && usageGranted && objective.isNotBlank() && packages.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Salvar e iniciar sessão") }
            TextButton(
                onClick = { save(arm = false) },
                enabled = !locked && objective.isNotBlank() && packages.isNotEmpty(),
            ) { Text("Salvar configuração sem iniciar") }
        }
    }
    Notice("A meta diária e a sessão têm tempos independentes. Nenhum aplicativo é bloqueado pelo FluIA.")
}

@Composable
private fun FocusDialog(
    state: FocusState,
    store: FocusStore,
    onDismiss: () -> Unit,
    onUseGoal: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val active = state.session?.status == "ativo"
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }

    fun startSavedSession() {
        try {
            check(UsageAccessChecker(context).checkAccess() == UsageAccessStatus.GRANTED) {
                "Autorize o acesso ao uso e depois ative a validação em Metas."
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            check(
                NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                    manager.getNotificationChannel("focus_monitor")?.importance != NotificationManager.IMPORTANCE_NONE &&
                    manager.getNotificationChannel(FocusMonitorService.ALERT_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE,
            ) {
                "Ative as notificações do FluIA para manter o monitor e os avisos visíveis."
            }
            store.saveConfig(state.config, armValidation = true)
            FocusMonitorBootstrap.requestValidation(context)
            message = "Validação solicitada…"
        } catch (error: Exception) {
            message = error.message ?: "Não foi possível iniciar a sessão."
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startSavedSession() else message = "Notificações recusadas. A sessão não foi iniciada."
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Monitor de foco") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("A edição de objetivo, tempo e apps fica em Metas. Aqui você vê o status e ações técnicas.")
                Text("Objetivo: ${state.config.objective}")
                Text("${state.config.durationMinutes} min · limite ${state.config.distractionLimitMinutes} min")
                Text("Apps: ${state.config.allowedPackages.joinToString()}")
                Text(if (state.validationArmed) "Validação armada" else "Monitor em espera (sem validar distração)")
                state.session?.let { session ->
                    Text("Estado: ${session.status}\n${session.message}")
                    val time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
                    Text("Início: ${time.format(Instant.ofEpochMilli(session.startMs))} · fim previsto: ${time.format(Instant.ofEpochMilli(session.endMs))}")
                    Text("Última leitura: ${time.format(Instant.ofEpochMilli(session.updatedMs))}\nFora do foco: ${duration(session.outsideMs)} / ${session.config.distractionLimitMinutes} min")
                    if (session.alerted) {
                        Text("O limite escolhido foi ultrapassado nesta sessão.", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { details = !details }) {
                        Text(if (details) "Ocultar uso" else "Ver uso da sessão")
                    }
                    if (details) {
                        if (session.usageMs.isEmpty()) {
                            Text("Sem intervalos de uso observados. Isso não comprova ausência de uso.")
                        }
                        session.usageMs.entries.sortedByDescending { it.value }.forEach { (pkg, ms) ->
                            Text("$pkg | ${duration(ms)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                message?.let { Text(it) }
                if (active) {
                    Button(
                        onClick = {
                            context.applicationContext.startService(
                                Intent(context.applicationContext, FocusMonitorService::class.java)
                                    .setAction(FocusMonitorService.STOP),
                            )
                            message = "Encerrando e salvando a última leitura…"
                        },
                    ) { Text("Encerrar sessão") }
                } else {
                    if (UsageAccessChecker(context).checkAccess() != UsageAccessStatus.GRANTED) {
                        TextButton(
                            onClick = {
                                if (!openPermissionSettings(context, usageSettingsIntents())) {
                                    message = "Abra as configurações do Android e autorize o acesso ao uso do FluIA."
                                }
                            },
                        ) { Text("Autorizar acesso ao uso") }
                        UsageAccessHelp()
                    }
                    TextButton(
                        onClick = {
                            if (!openPermissionSettings(context, notificationSettingsIntents(context.packageName))) {
                                message = "Abra Configurações → Apps → FluIA → Notificações."
                            }
                        },
                    ) { Text("Permissões de notificação") }
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED
                            ) {
                                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                busy = true
                                try {
                                    startSavedSession()
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy,
                    ) { Text("Armar validação agora") }
                    if (state.session != null) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { store.deleteUsage() } }
                                        .onFailure { message = "Não foi possível apagar o uso." }
                                }
                            },
                        ) { Text("Apagar último uso") }
                    }
                }
                if (onUseGoal != null) {
                    TextButton(
                        onClick = {
                            val config = state.config
                            onUseGoal(
                                "Meu objetivo salvo é ${config.objective}. Planejei ${config.durationMinutes} minutos, " +
                                    "com limite de ${config.distractionLimitMinutes} minutos fora dos apps permitidos: " +
                                    config.allowedPackages.joinToString() + ". Ajude-me a planejar o estudo. " +
                                    "Esta mensagem não contém estatísticas nem autoriza você a alterar o monitor.",
                            )
                        },
                    ) { Text("Preparar objetivo salvo no chat") }
                }
                Text(
                    "Os JSONs ficam privados no aparelho, fora de backup. Uma nova sessão substitui o uso anterior.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Fechar") } },
    )
}

private fun duration(ms: Long): String = "${ms / 60_000} min ${(ms / 1000) % 60} s"
