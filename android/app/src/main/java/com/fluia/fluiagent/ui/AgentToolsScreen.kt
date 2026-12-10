package com.fluia.fluiagent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fluia.fluiagent.tools.ToolsViewModel
import com.fluia.fluiagent.ui.theme.FluiaTextFieldShape
import com.fluia.fluiagent.ui.theme.fluiaOutlinedFieldColors
import org.json.JSONObject

/** Laboratório manual: os botões não dependem de sessão, limite ou decisão de IA. */
@Composable
fun AgentToolsScreen(model: ToolsViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by model.state.collectAsState()
    var message by remember { mutableStateOf("Teste manual do FluIA: hora de uma pausa.") }
    var priority by remember { mutableStateOf("media") }
    var app by remember { mutableStateOf("com.android.chrome") }
    var category by remember { mutableStateOf("todas") }
    var days by remember { mutableStateOf("7") }
    var pending by remember { mutableStateOf<JSONObject?>(null) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val params = pending
        pending = null
        if (granted && params != null) model.execute("enviar_notificacao", params)
        else permissionMessage = "Permissão recusada; nenhuma notificação enviada."
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Ferramentas do agente", style = MaterialTheme.typography.titleLarge)
        Text("Execução real e manual, sem gatilhos de IA. Histórico requer acesso ao uso; notificação requer autorização.")
        OutlinedTextField(
            message,
            { message = it.take(1000) },
            label = { Text("Mensagem da notificação") },
            modifier = Modifier.fillMaxWidth(),
            shape = FluiaTextFieldShape,
            colors = fluiaOutlinedFieldColors(),
        )
        Row { listOf("baixa", "media", "alta").forEach { value ->
            TextButton(onClick = { priority = value }) { Text(if (priority == value) "✓ $value" else value) }
        } }
        OutlinedTextField(
            app,
            { app = it.take(200) },
            label = { Text("Aplicativo / pacote (para histórico)") },
            modifier = Modifier.fillMaxWidth(),
            shape = FluiaTextFieldShape,
            colors = fluiaOutlinedFieldColors(),
        )
        Button(enabled = !state.busy && pending == null, onClick = {
            permissionMessage = null
            val params = JSONObject().put("mensagem", message).put("prioridade", priority)
            if (app.isNotBlank()) params.put("aplicativo", app)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                pending = params
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else model.execute("enviar_notificacao", params)
        }) { Text("Enviar notificação agora") }
        permissionMessage?.let { Text(it) }
        TextButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("Configurações de notificações") }
        HorizontalDivider()
        Text("Tarefas: objetivo de estudo salvo; sem agenda externa neste MVP.")
        Row { listOf("todas", "estudo", "trabalho", "saude").forEach { value ->
            TextButton(onClick = { category = value }, contentPadding = PaddingValues(4.dp)) {
                Text(if (category == value) "✓ $value" else value)
            }
        } }
        Button(enabled = !state.busy, onClick = {
            model.execute("consultar_tarefas", JSONObject().put("categoria", category))
        }) { Text("Consultar tarefas agora") }
        HorizontalDivider()
        OutlinedTextField(
            days,
            { days = it.take(2) },
            label = { Text("Dias completos anteriores a hoje (1–30)") },
            shape = FluiaTextFieldShape,
            colors = fluiaOutlinedFieldColors(),
        )
        Button(enabled = !state.busy, onClick = {
            model.execute("consultar_historico", JSONObject().put("aplicativo", app).put("dias", days.toIntOrNull() ?: 0))
        }) { Text("Consultar histórico agora") }
        TextButton(onClick = {
            if (!openPermissionSettings(context, usageSettingsIntents())) {
                permissionMessage = "Abra as configurações do Android e autorize o acesso ao uso do FluIA."
            }
        }) { Text("Autorizar acesso ao uso") }
        HorizontalDivider()
        Text("Ponte externa de desenvolvimento", style = MaterialTheme.typography.titleMedium)
        Text("Ao ativar, um cliente no seu computador com o token pode executar as três ferramentas, inclusive ler histórico. Usa ADB, não a rede Wi-Fi. Desative ao terminar; não há envio ou gatilho automático.")
        Button(enabled = !state.busy, onClick = model::toggleBridge) {
            Text(if (state.bridgeToken == null) "Ativar ponte para agente externo" else "Desativar ponte externa")
        }
        state.bridgeToken?.let { token ->
            Text("No computador: adb forward tcp:8766 tcp:8766")
            SelectionContainer { Text("Token desta ativação:\n$token") }
        }
        if (state.busy) CircularProgressIndicator()
        if (state.result.isNotEmpty()) SelectionContainer { Text(state.result) }
    }
}
