package com.fluia.fluiagent.ui

import android.os.Build
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.chat.ChatMessage
import com.fluia.fluiagent.chat.ChatViewModel
import com.fluia.fluiagent.ui.theme.minTouchHeight
import com.fluia.fluiagent.ui.theme.minTouchTarget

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
    // Mantidos na assinatura por compatibilidade com FluiaApp; o cabeçalho/área técnica saíram desta tela.
    @Suppress("UNUSED_PARAMETER")
    val unusedOpenUsage = onOpenUsage
    @Suppress("UNUSED_PARAMETER")
    val unusedDemoMark = showDemoMark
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
    val list = rememberLazyListState()
    LaunchedEffect(model.messages.size) {
        if (model.messages.isNotEmpty()) list.animateScrollToItem(model.messages.lastIndex)
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        disabledTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        cursorColor = MaterialTheme.colorScheme.primary,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        focusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(
        modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Assistente", style = MaterialTheme.typography.titleMedium)
            TextButton(
                onClick = model::clear,
                enabled = !model.loading,
                modifier = Modifier.minTouchTarget(),
            ) { Text("Limpar") }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (model.messages.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Toque numa sugestão ou digite abaixo. Sem serviço, a resposta fica no aparelho.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        suggestedPrompts.forEach { prompt ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minTouchHeight()
                                    .clickable(enabled = !model.loading) {
                                        model.sendSuggested(prompt, offlineReply(prompt))
                                    },
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Text(
                                    prompt,
                                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    }
                }
            }
            items(model.messages) { message ->
                val userBubble = message.role == "user"
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (userBubble) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = if (userBubble) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (userBubble) "Você" else "FluIA", style = MaterialTheme.typography.labelLarge)
                        SelectionContainer { Text(message.content, style = MaterialTheme.typography.bodyLarge) }
                        if (message.evidence.isNotEmpty()) {
                            Text(
                                message.evidence,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (userBubble) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (message.action == "sources") {
                            TextButton(
                                onClick = onWhySuggestion,
                                modifier = Modifier.minTouchHeight(),
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = if (userBubble) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.primary,
                                ),
                            ) { Text("Por que essa sugestão?") }
                        }
                    }
                }
            }
        }

        Surface(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            color = Color.Transparent,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (model.loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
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
                    TextButton(
                        onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        },
                    ) { Text("Abrir permissões do app") }
                }
                OutlinedTextField(
                    value = model.draft,
                    onValueChange = { if (it.length <= 4000) model.draft = it },
                    enabled = !model.loading && !model.authBusy,
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 4,
                    label = { Text("Sua mensagem") },
                    colors = fieldColors,
                )
                Button(
                    onClick = sendWithPermission,
                    enabled = !model.loading && !model.authBusy && model.draft.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().minTouchHeight(),
                ) { Text("Enviar") }
            }
        }
    }
}

/**
 * Login Firebase + token compartilhado (área técnica / privacidade).
 * O chat não embute mais este painel para reduzir poluição visual.
 */
@Composable
internal fun AuthAccessPanel(model: ChatViewModel, showSharedToken: Boolean = true) {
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
                Modifier
                    .fillMaxWidth()
                    .minTouchHeight()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(status, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(
                    if (expanded) "Ocultar" else "Conta / token",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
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
                        modifier = Modifier.fillMaxWidth().minTouchHeight(),
                    ) { Text(if (model.authBusy) "Entrando…" else "Entrar com Firebase") }
                }
            }

            if (showSharedToken && !model.firebaseSignedIn) {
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
                            modifier = Modifier.fillMaxWidth().minTouchHeight(),
                        ) { Text("Aplicar token nesta sessão") }
                    }
                }
            }
        }
    }
}
