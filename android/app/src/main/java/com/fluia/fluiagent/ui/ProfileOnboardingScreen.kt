package com.fluia.fluiagent.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.profile.LocalOnboardingUsageRepository
import com.fluia.fluiagent.profile.LocalProfileRepository
import com.fluia.fluiagent.profile.OnboardingUsageCollector
import com.fluia.fluiagent.profile.OnboardingUsageSnapshot
import com.fluia.fluiagent.profile.OnboardingUsageStatus
import com.fluia.fluiagent.profile.UserProfile
import com.fluia.fluiagent.profile.profileQuestions
import com.fluia.fluiagent.usage.AndroidUsageRepository
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Questionário local, uma pergunta por vez. A coleta de uso roda em paralelo
 * quando o acesso já foi concedido; não chama LLM nem altera metas/monitor.
 */
@Composable
fun ProfileOnboardingScreen(
    scope: String,
    skipCompleted: Boolean = true,
    accessStatus: UsageAccessStatus = UsageAccessStatus.DENIED,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    beforeDelete: (suspend (String) -> Unit)? = null,
    collectOnboardingUsage: Boolean = true,
    onFinished: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val repository = remember(scope) { LocalProfileRepository(context, scope) }
    val usageStore = remember(scope) { LocalOnboardingUsageRepository(context, scope) }
    val collector = remember(scope) {
        OnboardingUsageCollector(
            usageRepository = AndroidUsageRepository(context),
            checkAccess = UsageAccessChecker(context)::checkAccess,
            store = usageStore,
        )
    }
    val coroutine = rememberCoroutineScope()
    val questionScroll = rememberScrollState()
    var profile by remember { mutableStateOf<UserProfile?>(null) }
    var usageSnapshot by remember { mutableStateOf<OnboardingUsageSnapshot?>(null) }
    var cursor by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var collectingUsage by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(scope, reload) {
        busy = true
        error = null
        try {
            val saved = withContext(Dispatchers.IO) { repository.read() }
            usageSnapshot = withContext(Dispatchers.IO) { usageStore.read() }
            if (saved?.completed == true && skipCompleted) {
                onDone()
                return@LaunchedEffect
            }
            profile = saved ?: UserProfile()
            cursor = profileQuestions.indexOfFirst { it.id !in (profile?.answers ?: emptyMap()) }
                .takeIf { it >= 0 } ?: profileQuestions.size
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "Não foi possível carregar o perfil local."
            profile = null
        } finally {
            busy = false
        }
    }

    // Coleta uma vez por escopo enquanto o usuário responde; não bloqueia o questionário.
    LaunchedEffect(scope, accessStatus, profile?.id) {
        if (profile == null || !collectOnboardingUsage) return@LaunchedEffect
        collectingUsage = true
        try {
            usageSnapshot = withContext(Dispatchers.IO) { collector.collectIfNeeded() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            usageSnapshot = OnboardingUsageSnapshot(
                status = OnboardingUsageStatus.FAILED,
                zoneId = java.time.ZoneId.systemDefault().id,
                message = "Não foi possível coletar o uso agora.",
            )
        } finally {
            collectingUsage = false
        }
    }

    fun save(next: UserProfile, finish: Boolean = false) {
        if (busy || (finish && collectingUsage)) return
        busy = true
        error = null
        coroutine.launch {
            try {
                withContext(Dispatchers.IO) { repository.save(next) }
                profile = next
                if (finish) (onFinished ?: onDone)() else if (cursor < profileQuestions.size) cursor++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Não foi possível salvar. Tente novamente."
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(cursor, busy) {
        if (!busy) {
            withFrameNanos { }
            questionScroll.animateScrollTo(questionScroll.maxValue)
        }
    }
    BackHandler {
        if (!busy) { if (cursor > 0) cursor-- else onDone() }
    }
    val currentProfile = profile
    if (busy && currentProfile == null && error == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (currentProfile == null) {
        Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(error ?: "Perfil indisponível.")
            TextButton(onClick = { reload++ }) { Text("Tentar novamente") }
            TextButton(onClick = onDone) { Text("Voltar ao aplicativo") }
        }
        return
    }
    Column(modifier.fillMaxSize().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (cursor > 0) cursor-- else onDone() }, enabled = !busy) { Text("‹ Voltar") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDone, enabled = !busy) { Text("Depois") }
        }
        Text("${cursor.coerceAtMost(profileQuestions.size)} de ${profileQuestions.size}", Modifier.padding(horizontal = 24.dp),
            style = MaterialTheme.typography.labelLarge)
        LinearProgressIndicator(
            progress = { cursor.toFloat() / profileQuestions.size.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        )
        if (collectOnboardingUsage) UsageCollectionBanner(usageSnapshot, collectingUsage)
        Column(
            Modifier.weight(1f).verticalScroll(questionScroll).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ProfileBubble("Olá! Vou fazer 7 perguntas rápidas para entender sua rotina. Não há resposta certa ou errada, e você pode mudar tudo depois.")
            profileQuestions.take(cursor).forEachIndexed { index, question ->
                ProfileBubble(question.title)
                currentProfile.answers[question.id]?.let { answerId ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = { cursor = index }, enabled = !busy, shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.padding(start = 48.dp)) {
                            Text(question.options.first { it.id == answerId }.label + " · Alterar", Modifier.padding(vertical = 8.dp))
                        }
                    }
                }
            }
            if (cursor < profileQuestions.size) {
                val question = profileQuestions[cursor]
                ProfileBubble(question.title)
                question.options.forEach { option ->
                    FilledTonalButton(
                        onClick = { save(currentProfile.answer(question.id, option.id)) },
                        enabled = !busy,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.padding(start = 48.dp).heightIn(min = 48.dp),
                    ) { Text(option.label, Modifier.padding(vertical = 6.dp)) }
                }
            } else {
                ProfileBubble(if (collectOnboardingUsage) completionMessage(usageSnapshot, collectingUsage)
                    else "Suas respostas ficam no aparelho. Você pode autorizar a análise local em Privacidade.")
                Button(
                    onClick = { save(currentProfile.finish(), finish = true) },
                    enabled = !busy && !collectingUsage,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
                ) { Text(if (collectingUsage) "Aguardando coleta…" else "Concluir perfil") }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            if (profile == null) TextButton(onClick = { reload++ }, enabled = !busy) { Text("Tentar novamente") }
        }
        Text(
            "Escolha uma opção. Você pode alterar as respostas depois.",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { confirmDelete = true }, enabled = !busy) { Text("Excluir minhas respostas") }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmDelete = false },
            title = { Text("Excluir estas respostas?") },
            text = {
                Text(if (beforeDelete == null) "Apaga as respostas salvas neste aparelho. Esta ação não pode ser desfeita."
                    else "Apaga o perfil, os check-ins e o histórico desta instalação. Se você usou a análise, mantenha o servidor local conectado.")
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        coroutine.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    currentProfile?.let { beforeDelete?.invoke(it.id) }
                                    repository.delete()
                                }
                                profile = UserProfile()
                                cursor = 0
                                error = null
                                confirmDelete = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = "Não foi possível excluir. Tente novamente."
                                confirmDelete = false
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text("Excluir") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { confirmDelete = false }) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun UsageCollectionBanner(snapshot: OnboardingUsageSnapshot?, collecting: Boolean) {
    val text = when {
        collecting || snapshot?.status == OnboardingUsageStatus.COLLECTING ->
            "Coletando o uso autorizado em paralelo (hoje + 7 dias anteriores)."
        snapshot?.status == OnboardingUsageStatus.READY ->
            "Resumo de uso pronto neste aparelho para a análise futura."
        snapshot?.status == OnboardingUsageStatus.ACCESS_DENIED ->
            "Sem acesso ao uso: o perfil segue; a análise com histórico fica indisponível."
        snapshot?.status == OnboardingUsageStatus.UNAVAILABLE ->
            "Uso indisponível neste momento. O perfil pode ser concluído mesmo assim."
        snapshot?.status == OnboardingUsageStatus.FAILED ->
            snapshot.message ?: "Falha ao coletar uso. Você pode concluir o perfil e tentar depois."
        else -> null
    } ?: return
    Text(
        text,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun completionMessage(snapshot: OnboardingUsageSnapshot?, collecting: Boolean): String {
    val usageNote = when {
        collecting || snapshot?.status == OnboardingUsageStatus.COLLECTING ->
            "A coleta de uso ainda pode estar em andamento e ficará salva localmente."
        snapshot?.status == OnboardingUsageStatus.READY ->
            "Há um resumo de uso local pronto; a análise pelos agentes será conectada em seguida."
        snapshot?.status == OnboardingUsageStatus.ACCESS_DENIED ->
            "Sem acesso ao uso, a análise com histórico ficará indisponível até você autorizar."
        else ->
            "Se o uso não estiver disponível, a análise com histórico poderá ficar pendente."
    }
    return "Pronto! Confira suas respostas acima. Este perfil fica apenas neste aparelho. $usageNote"
}

@Composable
private fun ProfileBubble(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                Text("F", color = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.weight(1f),
        ) {
            Text(text, Modifier.padding(18.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
