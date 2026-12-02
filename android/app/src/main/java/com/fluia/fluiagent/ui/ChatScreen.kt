package com.fluia.fluiagent.ui

import android.os.SystemClock
import android.os.Build
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.chat.ChatMessage
import com.fluia.fluiagent.chat.ChatViewModel
import com.fluia.fluiagent.chat.DeveloperTapGate

/** Assistente conectado: envio explícito, independente do protótipo demonstrativo. */
@Composable
fun ChatScreen(
    model: ChatViewModel,
    onOpenUsage: () -> Unit,
    modifier: Modifier = Modifier,
    showDemoMark: Boolean = false,
    onWhySuggestion: () -> Unit = {},
    offlineReply: (String) -> ChatMessage = { ChatMessage("assistant", "") },
) {
    val context = LocalContext.current
    var networkDenied by remember { mutableStateOf(false) }
    // Solicita apenas após Enviar. Conceder acesso continua o envio solicitado;
    // recusar preserva o rascunho e não inicia nenhuma chamada de rede.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        networkDenied = !granted
        if (granted) model.send()
    }
    val sendWithPermission = {
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        if (!model.isRemoteEndpoint && Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(permission)
        } else {
            networkDenied = false
            model.send()
        }
    }
    val gate = remember { DeveloperTapGate() }
    val list = rememberLazyListState()
    LaunchedEffect(model.messages.size) {
        if (model.messages.isNotEmpty()) list.animateScrollToItem(model.messages.lastIndex)
    }
    Column(modifier.fillMaxSize().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("FluIA", style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.clickable { if (gate.tap(SystemClock.elapsedRealtime())) onOpenUsage() })
                if (showDemoMark) Box(
                    Modifier.padding(start = 6.dp).size(8.dp)
                        .background(MaterialTheme.colorScheme.secondary, CircleShape)
                        .testTag("demo-indicator"),
                )
            }
            TextButton(onClick = model::clear, enabled = !model.loading) { Text("Limpar chat") }
        }
        Text("Assistente FluIA", style = MaterialTheme.typography.headlineMedium)
        Text("Toque numa sugestão para conversar. Sem o serviço no computador, a resposta fica neste aparelho. O resumo de uso não é enviado automaticamente.",
            style = MaterialTheme.typography.bodySmall)
        FocusPanel(onUseGoal = { if (!model.loading) model.draft = it })
        if (model.isRemoteEndpoint || model.authRequired || model.hasAuthToken) {
            // Rascunho de credencial usa remember simples (nunca rememberSaveable) para não gravar em Bundle.
            var tokenDraft by remember { mutableStateOf("") }
            val remoteHost = remember(model.endpointUrl) { Uri.parse(model.endpointUrl).host ?: "remoto" }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (model.isRemoteEndpoint) {
                        Text("Homologação HTTPS ($remoteHost): mensagens e resumo da sessão saem deste aparelho para o serviço configurado.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (model.hasAuthToken) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Token Bearer ativo apenas em memória.", style = MaterialTheme.typography.labelMedium)
                            TextButton(enabled = !model.loading, onClick = {
                                tokenDraft = ""
                                model.clearAuthToken()
                            }) { Text("Remover token") }
                        }
                    } else {
                        OutlinedTextField(
                            value = tokenDraft,
                            onValueChange = { if (it.length <= 512) tokenDraft = it },
                            enabled = !model.loading,
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Token de homologação (somente em memória)") },
                        )
                        Button(
                            enabled = !model.loading && tokenDraft.isNotBlank(),
                            onClick = {
                                model.setAuthToken(tokenDraft)
                                tokenDraft = ""
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Aplicar token nesta sessão") }
                    }
                }
            }
        }
        Text("Ao enviar, o assistente recebe seu objetivo e o resumo disponível da sessão de foco.",
            style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (model.messages.isEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sugestões", style = MaterialTheme.typography.titleMedium)
                    suggestedPrompts.forEach { prompt ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !model.loading) {
                                model.sendSuggested(prompt, offlineReply(prompt))
                            },
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(prompt, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                        }
                    }
                }
            }
            items(model.messages) { message ->
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                    containerColor = if (message.role == "user") MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (message.role == "user") "Você" else "FluIA", style = MaterialTheme.typography.labelLarge)
                        SelectionContainer { Text(message.content) }
                        if (message.evidence.isNotEmpty()) Text(message.evidence, style = MaterialTheme.typography.bodySmall)
                        if (message.action == "sources") TextButton(onClick = onWhySuggestion) { Text("Por que essa sugestão?") }
                    }
                }
            }
        }
        if (model.loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Consultando o agente…") }
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (networkDenied) {
            Text("Permita o acesso à rede local para conversar com o Ollama no computador. Sua mensagem não foi enviada.",
                color = MaterialTheme.colorScheme.error)
            // Também permite recuperar uma autorização negada permanentemente.
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")))
            }) { Text("Abrir permissões do app") }
        }
        OutlinedTextField(value = model.draft, onValueChange = { if (it.length <= 4000) model.draft = it },
            enabled = !model.loading, modifier = Modifier.fillMaxWidth(), maxLines = 4,
            label = { Text("Sua mensagem") })
        Button(onClick = sendWithPermission, enabled = !model.loading && model.draft.isNotBlank(),
            modifier = Modifier.fillMaxWidth()) { Text("Enviar") }
    }
}
