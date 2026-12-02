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
    Column(modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("FluIA", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.clickable { if (gate.tap(SystemClock.elapsedRealtime())) onOpenUsage() })
                if (showDemoMark) Box(
                    Modifier.padding(start = 6.dp).size(8.dp)
                        .background(MaterialTheme.colorScheme.secondary, CircleShape)
                        .testTag("demo-indicator"),
                )
            }
            TextButton(onClick = model::clear, enabled = !model.loading) { Text("Limpar") }
        }

        FocusPanel(onUseGoal = { if (!model.loading) model.draft = it })
        Spacer(Modifier.height(8.dp))
        AuthAccessPanel(model)
        Spacer(Modifier.height(8.dp))

        // Área principal: mensagens/sugestões com scroll; auth não compete por altura.
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (model.messages.isEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sugestões", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Toque para conversar. Sem serviço, a resposta fica no aparelho.",
                        style = MaterialTheme.typography.bodySmall,
                    )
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
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (message.role == "user") MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (message.role == "user") "Você" else "FluIA", style = MaterialTheme.typography.labelLarge)
                        SelectionContainer { Text(message.content) }
                        if (message.evidence.isNotEmpty()) {
                            Text(message.evidence, style = MaterialTheme.typography.bodySmall)
                        }
                        if (message.action == "sources") {
                            TextButton(onClick = onWhySuggestion) { Text("Por que essa sugestão?") }
                        }
                    }
                }
            }
        }

        if (model.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            Text("Consultando o agente…", style = MaterialTheme.typography.bodySmall)
        }
        model.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (networkDenied) {
            Text(
                "Permita o acesso à rede local para conversar com o Ollama no computador. Sua mensagem não foi enviada.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            }) { Text("Abrir permissões do app") }
        }
        OutlinedTextField(
            value = model.draft,
            onValueChange = { if (it.length <= 4000) model.draft = it },
            enabled = !model.loading && !model.authBusy,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            maxLines = 4,
            label = { Text("Sua mensagem") },
        )
        Button(
            onClick = sendWithPermission,
            enabled = !model.loading && !model.authBusy && model.draft.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) { Text("Enviar") }
    }
}

@Composable
private fun AuthAccessPanel(model: ChatViewModel) {
    if (!(model.isRemoteEndpoint || model.authRequired || model.hasAuthToken || model.firebaseAvailable)) return

    var expanded by remember(model.firebaseSignedIn, model.hasAuthToken, model.authRequired) {
        mutableStateOf(model.authRequired && !model.firebaseSignedIn && !model.hasAuthToken)
    }
    var showAdvancedToken by remember { mutableStateOf(false) }
    var tokenDraft by remember { mutableStateOf("") }
    var emailDraft by remember { mutableStateOf("") }
    var passwordDraft by remember { mutableStateOf("") }
    val remoteHost = remember(model.endpointUrl) { Uri.parse(model.endpointUrl).host ?: "remoto" }
    val status = when {
        model.firebaseSignedIn -> "Conta: ${model.firebaseEmail ?: "conectada"}"
        model.hasAuthToken -> "Token de homologação ativo"
        model.isRemoteEndpoint -> "Acesso HTTPS · $remoteHost"
        else -> "Acesso ao serviço"
    }

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(status, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(if (expanded) "Ocultar" else "Entrar / token", style = MaterialTheme.typography.labelMedium)
            }
            if (!expanded) return@Column

            Spacer(Modifier.height(8.dp))
            if (model.isRemoteEndpoint) {
                Text(
                    "Mensagens e resumo da sessão saem deste aparelho. Conversas não são gravadas no servidor.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
            }

            if (model.firebaseAvailable) {
                if (model.firebaseSignedIn) {
                    TextButton(
                        enabled = !model.loading && !model.authBusy,
                        onClick = model::signOut,
                    ) { Text("Sair da conta") }
                } else {
                    OutlinedTextField(
                        value = emailDraft,
                        onValueChange = { if (it.length <= 200) emailDraft = it },
                        enabled = !model.loading && !model.authBusy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("E-mail do time") },
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = passwordDraft,
                        onValueChange = { if (it.length <= 200) passwordDraft = it },
                        enabled = !model.loading && !model.authBusy,
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Senha") },
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        enabled = !model.loading && !model.authBusy &&
                            emailDraft.isNotBlank() && passwordDraft.isNotBlank(),
                        onClick = {
                            model.signIn(emailDraft, passwordDraft)
                            passwordDraft = ""
                            expanded = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (model.authBusy) "Entrando…" else "Entrar com Firebase") }
                }
            }

            if (!model.firebaseSignedIn) {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = { showAdvancedToken = !showAdvancedToken }) {
                    Text(if (showAdvancedToken) "Ocultar token compartilhado" else "Usar token compartilhado")
                }
                if (showAdvancedToken) {
                    if (model.hasAuthToken) {
                        TextButton(
                            enabled = !model.loading && !model.authBusy,
                            onClick = {
                                tokenDraft = ""
                                model.clearAuthToken()
                            },
                        ) { Text("Remover token") }
                    } else {
                        OutlinedTextField(
                            value = tokenDraft,
                            onValueChange = { if (it.length <= 512) tokenDraft = it },
                            enabled = !model.loading && !model.authBusy,
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Token (só em memória)") },
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            enabled = !model.loading && !model.authBusy && tokenDraft.isNotBlank(),
                            onClick = {
                                model.setAuthToken(tokenDraft)
                                tokenDraft = ""
                                expanded = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Aplicar token nesta sessão") }
                    }
                }
            }
        }
    }
}
