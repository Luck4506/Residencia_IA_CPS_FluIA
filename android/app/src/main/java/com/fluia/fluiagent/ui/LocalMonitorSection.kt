package com.fluia.fluiagent.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.localdemo.LocalDemoViewModel
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.monitor.LocalMonitor
import com.fluia.fluiagent.usage.UsageAccessStatus

@Composable
internal fun LocalMonitorControls(model: LocalDemoViewModel, access: UsageAccessStatus, openUsage: () -> Unit) {
    val context = LocalContext.current
    val state by LocalMonitor.state.collectAsState()
    var notificationsAllowed by remember { mutableStateOf(LocalMonitor.notificationsAllowed(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = LocalMonitor.notificationsAllowed(context)
    }
    Panel {
        Text("Monitor contínuo local", style = MaterialTheme.typography.titleLarge)
        Text(if (BuildConfig.LOCAL_MONITOR_CHECK) {
            "Teste isolado. Janelas de 30 segundos com respostas fictícias no Mac."
        } else {
            "O monitor lê localmente a cada ~15 segundos e envia resumos com uso observado a cada ${model.settings.monitorInterval} min."
        })
        Text("Ao iniciar, você autoriza a leitura local periódica e o envio de um resumo elegível ao Mac. O horário do relógio não informa sua rotina nem se você estava tentando dormir.")
        Text(state.message)
        state.signals.forEach { Text(it) }
        if (state.arm != null) {
            Button(onClick = { LocalMonitor.stop(context) }) { Text("Desligar monitor") }
        } else if (access != UsageAccessStatus.GRANTED) {
            Button(onClick = openUsage) { Text("Autorizar acesso ao uso") }
        } else if (!model.settings.analyze || !model.settings.automatic) {
            Text("Salve a autorização de análise e de envio automático nesta tela para iniciar.")
        } else if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed) {
            Button(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                Text("Autorizar notificações do monitor")
            }
        } else {
            Button(onClick = model::startMonitor, enabled = !model.busy && model.connected && model.profileComplete) {
                Text("Iniciar monitor contínuo")
            }
        }
    }
}

@Composable
internal fun LocalMonitorCard(openGoals: () -> Unit) {
    val context = LocalContext.current
    val suggestion by LocalAdvice.card.collectAsState()
    suggestion?.let { card ->
        AgentSuggestionCard(
            suggestion = card, onOpenGoals = openGoals, onDismiss = { LocalAdvice.dismissAndroidAdvice(context) },
            onNotify = {}, onAskApply = {},
        )
    }
}
