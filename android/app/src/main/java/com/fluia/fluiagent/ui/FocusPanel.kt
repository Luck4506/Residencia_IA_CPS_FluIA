package com.fluia.fluiagent.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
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
 * Um único formulário de Metas: objetivo + tempo + limite + apps.
 * Antes havia meta diária e sessão de foco lado a lado (redundante).
 * Agora grava DailyGoal e FocusConfig juntos.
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
    var minutes by remember(dailyGoal?.minutes, state.config.durationMinutes) {
        mutableStateOf((dailyGoal?.minutes ?: state.config.durationMinutes).toFloat().coerceIn(30f, 240f))
    }
    var limit by remember(state.config.distractionLimitMinutes) {
        mutableStateOf(state.config.distractionLimitMinutes.toString())
    }
    var packages by remember(state.config.allowedPackages) {
        mutableStateOf(state.config.allowedPackages)
    }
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

    fun save(arm: Boolean, dailyActive: Boolean = dailyGoal?.active ?: true) {
        if (locked) return
        val duration = minutes.toInt().coerceIn(30, 240)
        val distraction = limit.toIntOrNull() ?: -1
        val config = try {
            FocusConfig(objective.trim(), duration, distraction, packages)
        } catch (error: IllegalArgumentException) {
            message = error.message
            return
        }
        val daily = try {
            DailyGoal(duration, objective.trim(), dailyActive)
        } catch (error: IllegalArgumentException) {
            message = error.message
            return
        }
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.saveConfig(config, armValidation = arm) }
                onSaveDailyGoal(daily)
                message = if (arm) {
                    "Meta salva e validação ativa."
                } else {
                    "Meta salva. Validação do monitor ainda pausada."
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
        "Um objetivo, um tempo e os apps da sessão. O monitor só valida depois de ativar.",
    )
    if (goalBusy || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    goalError?.let { Notice(it) }
    Panel {
        BadgeLabel(
            when {
                sessionActive -> "Monitor validando agora"
                state.validationArmed && (dailyGoal?.active != false) -> "Meta ativa"
                dailyGoal != null && dailyGoal.active -> "Meta salva · validação pausada"
                dailyGoal != null -> "Meta pausada"
                else -> "Configure sua meta"
            },
        )
        OutlinedTextField(
            objective,
            { objective = it.take(200) },
            enabled = !locked,
            modifier = Modifier.fillMaxWidth(),
            shape = FluiaTextFieldShape,
            colors = fluiaOutlinedFieldColors(),
            label = { Text("Objetivo") },
        )
        Text("Tempo da meta / sessão: ${minutesLabel(minutes.toInt())}")
        Slider(
            value = minutes,
            onValueChange = { minutes = it },
            enabled = !locked,
            valueRange = 30f..240f,
            steps = 41,
        )
        OutlinedTextField(
            limit,
            { limit = it.take(3) },
            enabled = !locked,
            modifier = Modifier.fillMaxWidth(),
            shape = FluiaTextFieldShape,
            colors = fluiaOutlinedFieldColors(),
            label = { Text("Limite fora do foco (minutos)") },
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
            ) { Text("Encerrar monitor") }
        } else {
            if (!usageGranted) {
                TextButton(
                    onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                            .onFailure { message = "Abra as configurações do Android e autorize o acesso ao uso do FluIA." }
                    },
                ) { Text("Autorizar acesso ao uso") }
            }
            Button(
                onClick = { save(arm = true) },
                enabled = !locked && objective.isNotBlank() && packages.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Salvar e ativar") }
            TextButton(
                onClick = { save(arm = false) },
                enabled = !locked && objective.isNotBlank() && packages.isNotEmpty(),
            ) { Text("Salvar sem ativar validação") }
            if (dailyGoal != null) {
                TextButton(
                    onClick = {
                        if (dailyGoal.active) {
                            onSaveDailyGoal(dailyGoal.copy(active = false))
                            busy = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { store.setValidationArmed(false) }
                                    message = "Meta pausada. Monitor em espera."
                                    ensureMonitor()
                                } catch (_: Exception) {
                                    message = "Não foi possível pausar."
                                } finally {
                                    busy = false
                                }
                            }
                        } else {
                            save(arm = true, dailyActive = true)
                        }
                    },
                    enabled = !locked,
                ) { Text(if (dailyGoal.active) "Pausar meta" else "Retomar meta") }
                TextButton(
                    onClick = {
                        onDeleteDailyGoal()
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.setValidationArmed(false) }
                                message = "Meta excluída. Validação desarmada."
                                ensureMonitor()
                            } catch (_: Exception) {
                                message = "Meta diária excluída; confira a validação do monitor."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !locked,
                ) { Text("Excluir meta") }
            }
        }
    }
    Notice("O tempo vale como referência diária e duração da sessão de foco (até 4 h). Apps fora da lista contam no limite fora do foco.")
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
                    ) { Text("Encerrar monitor") }
                } else {
                    if (UsageAccessChecker(context).checkAccess() != UsageAccessStatus.GRANTED) {
                        TextButton(
                            onClick = {
                                runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                                    .onFailure { message = "Abra as configurações do Android e autorize o acesso ao uso do FluIA." }
                            },
                        ) { Text("Autorizar acesso ao uso") }
                    }
                    TextButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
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
