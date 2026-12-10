package com.fluia.fluiagent.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.profile.LocalOnboardingUsageRepository
import com.fluia.fluiagent.profile.LocalProfileRepository
import com.fluia.fluiagent.profile.MAX_PREFERRED_NAME_LENGTH
import com.fluia.fluiagent.profile.NAME_QUESTION_TITLE
import com.fluia.fluiagent.profile.OnboardingUsageCollector
import com.fluia.fluiagent.profile.OnboardingUsageSnapshot
import com.fluia.fluiagent.profile.OnboardingUsageStatus
import com.fluia.fluiagent.profile.UserProfile
import com.fluia.fluiagent.profile.initialProfileCursor
import com.fluia.fluiagent.profile.normalizePreferredName
import com.fluia.fluiagent.profile.profileQuestions
import com.fluia.fluiagent.profile.totalProfileSteps
import com.fluia.fluiagent.ui.theme.FluiaTextFieldShape
import com.fluia.fluiagent.ui.theme.fluiaOutlinedFieldColors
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
    onProfileChanged: (UserProfile?) -> Unit = {},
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
            onProfileChanged(saved)
            if (saved?.completed == true && skipCompleted) {
                onDone()
                return@LaunchedEffect
            }
            val loaded = saved ?: UserProfile()
            profile = loaded
            cursor = initialProfileCursor(loaded)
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

    fun nextIncompleteCursor(updated: UserProfile, fromCursor: Int): Int {
        if (!updated.namePromptAnswered) return 0
        for (idx in profileQuestions.indices) {
            val step = idx + 1
            if (step > fromCursor && profileQuestions[idx].id !in updated.answers) return step
        }
        val anyMissing = profileQuestions.indexOfFirst { it.id !in updated.answers }
        return if (anyMissing >= 0) anyMissing + 1 else totalProfileSteps
    }

    fun save(next: UserProfile, finish: Boolean = false) {
        if (busy || (finish && collectingUsage)) return
        busy = true
        error = null
        coroutine.launch {
            try {
                withContext(Dispatchers.IO) { repository.save(next) }
                profile = next
                onProfileChanged(next)
                if (finish) (onFinished ?: onDone)() else if (cursor < totalProfileSteps) {
                    cursor = nextIncompleteCursor(next, cursor)
                }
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
            questionScroll.scrollTo(0)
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
        Text("${(cursor + 1).coerceAtMost(totalProfileSteps)} de $totalProfileSteps", Modifier.padding(horizontal = 24.dp),
            style = MaterialTheme.typography.labelLarge)
        LinearProgressIndicator(
            progress = { cursor.toFloat() / totalProfileSteps.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        )
        if (collectOnboardingUsage && cursor == totalProfileSteps) UsageCollectionBanner(usageSnapshot, collectingUsage)
        Column(
            Modifier.weight(1f).verticalScroll(questionScroll).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (cursor == 0) {
                ProfileBubble("Olá! Vou fazer $totalProfileSteps perguntas rápidas para personalizar o FluIA e entender sua rotina. Não há resposta certa ou errada, e você pode mudar tudo depois.")
                ProfileBubble(NAME_QUESTION_TITLE)
                var nameDraft by rememberSaveable(scope, currentProfile.id, currentProfile.preferredName) {
                    mutableStateOf(currentProfile.preferredName.orEmpty())
                }
                ProfileNameStep(
                    value = nameDraft,
                    busy = busy,
                    onValueChange = { nameDraft = it.take(MAX_PREFERRED_NAME_LENGTH) },
                    onSaveName = { save(currentProfile.withPreferredName(nameDraft)) },
                    onSkipName = { save(currentProfile.withPreferredName(null)) },
                )
            } else if (cursor < totalProfileSteps) {
                val question = profileQuestions[cursor - 1]
                ProfileBubble(question.title)
                var selected by rememberSaveable(scope, currentProfile.id, cursor) {
                    mutableStateOf(ArrayList(currentProfile.answers[question.id].orEmpty()))
                }
                Text(if (question.multiple) "Selecione uma ou mais opções." else "Selecione uma opção.",
                    style = MaterialTheme.typography.bodySmall)
                ProfileAnswerChoices(question, selected, busy) { option ->
                    selected = ArrayList(question.toggle(selected, option))
                }
                Button(
                    onClick = { save(currentProfile.answer(question.id, selected)) },
                    enabled = !busy && selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Salvar e continuar") }
            } else {
                ProfileBubble(NAME_QUESTION_TITLE)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = { cursor = 0 },
                        enabled = !busy,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.padding(start = 48.dp),
                    ) {
                        val nameSummary = currentProfile.preferredName ?: "Prefiro não informar"
                        Text("$nameSummary · Alterar", Modifier.padding(vertical = 8.dp))
                    }
                }
                profileQuestions.forEachIndexed { index, question ->
                    ProfileBubble(question.title)
                    currentProfile.answers[question.id]?.let { answerId ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(onClick = { cursor = index + 1 }, enabled = !busy, shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.padding(start = 48.dp)) {
                                Text(answerId.joinToString(" • ") { id -> question.options.first { it.id == id }.label } + " · Alterar", Modifier.padding(vertical = 8.dp))
                            }
                        }
                    }
                }
                ProfileBubble(if (collectOnboardingUsage) completionMessage(usageSnapshot, collectingUsage, currentProfile.preferredName)
                    else "Suas respostas ficam no aparelho. Você pode autorizar a análise local em Privacidade.")
                Button(
                    onClick = { save(currentProfile.finish(), finish = true) },
                    enabled = !busy && !collectingUsage && currentProfile.answers.size == profileQuestions.size,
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
            "As respostas são salvas ao continuar. Você pode alterá-las depois.",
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
                                onProfileChanged(null)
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

private fun completionMessage(
    snapshot: OnboardingUsageSnapshot?,
    collecting: Boolean,
    preferredName: String? = null,
): String {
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
    val greeting = if (preferredName != null) "Pronto, $preferredName!" else "Pronto!"
    return "$greeting Confira suas respostas acima. Este perfil fica apenas neste aparelho. $usageNote"
}

@Composable
internal fun ProfileNameStep(
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit,
    onSaveName: () -> Unit,
    onSkipName: () -> Unit,
) {
    val canSave = !busy && normalizePreferredName(value) != null
    Text(
        "Esse nome fica apenas neste aparelho e será usado na saudação da tela inicial.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = !busy,
        singleLine = true,
        label = { Text("Nome ou apelido (opcional)") },
        placeholder = { Text("Ex.: Ana, Niko…") },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { if (canSave) onSaveName() }),
        shape = FluiaTextFieldShape,
        colors = fluiaOutlinedFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = onSaveName,
        enabled = canSave,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text("Salvar e continuar") }
    TextButton(
        onClick = onSkipName,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text("Prefiro não informar") }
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

/** Sem IO: permite verificar a seleção e a semântica de acessibilidade isoladamente. */
@Composable
internal fun ProfileAnswerChoices(
    question: com.fluia.fluiagent.profile.ProfileQuestion,
    selected: List<String>,
    busy: Boolean,
    onToggle: (String) -> Unit,
) {
    question.options.forEach { option ->
        val checked = option.id in selected
        Surface(shape = RoundedCornerShape(16.dp),
            color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = checked, enabled = !busy,
                        role = if (question.multiple) Role.Checkbox else Role.RadioButton,
                        onValueChange = { onToggle(option.id) })
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (question.multiple) Checkbox(checked, onCheckedChange = null)
                else RadioButton(checked, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(option.label)
            }
        }
    }
}
