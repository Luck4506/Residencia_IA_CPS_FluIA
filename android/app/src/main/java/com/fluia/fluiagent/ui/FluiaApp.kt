package com.fluia.fluiagent.ui

import android.Manifest
import android.os.SystemClock
import androidx.compose.foundation.clickable
import com.fluia.fluiagent.chat.DeveloperTapGate
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fluia.fluiagent.chat.ChatViewModel
import com.fluia.fluiagent.goals.DailyGoal
import com.fluia.fluiagent.usage.*
import androidx.compose.ui.platform.testTag

/** Protótipo local: nenhum dos dados demonstrativos passa pelos repositórios reais. */
internal val demoApps = listOf("Instagram" to 55, "WhatsApp" to 45, "YouTube" to 40,
    "Chrome" to 30, "Outros aplicativos" to 30)
internal val demoWeek = listOf(160, 190, 170, 210, 180, 185, 200)
internal fun minutesLabel(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}
internal fun goalComparison(total: Int, goal: Int, active: Boolean): String = when {
    !active -> "Sua meta está pausada. Ajuste quando fizer sentido."
    total > goal -> "${minutesLabel(total - goal)} acima da meta que você definiu."
    total == goal -> "Seu uso está no tempo que você definiu."
    else -> "${minutesLabel(goal - total)} abaixo da meta que você definiu."
}

@Composable
fun FluiaApp(
    model: ChatViewModel,
    onOpenUsage: () -> Unit,
    modifier: Modifier = Modifier,
    usageState: UsageUiState = UsageUiState(),
    accessStatus: UsageAccessStatus = UsageAccessStatus.UNAVAILABLE,
    settingsError: Boolean = false,
    onManageAccess: () -> Unit = {},
    onRefreshAccess: () -> Unit = {},
    onQueryUsage: () -> Unit = {},
    onSelectPeriod: (UsagePeriodPreset) -> Unit = {},
    onClearUsage: () -> Unit = {},
    dailyGoal: DailyGoal? = null,
    goalBusy: Boolean = false,
    goalError: String? = null,
    onSaveDailyGoal: (DailyGoal) -> Unit = {},
    onDeleteDailyGoal: () -> Unit = {},
    initialPage: String = "welcome",
    realMode: Boolean = false,
    welcomeCompleted: Boolean = false,
    onWelcomeCompleted: () -> Unit = {},
    resumeTick: Int = 0,
    sessionEntered: Boolean = true,
    isGuestSession: Boolean = false,
    onEnterAsGuest: () -> Unit = {},
    onEnterWithAccount: () -> Unit = {},
) {
    // Estado do protótipo restaurável em rotação, sem armazenar perfil pessoal em disco.
    var page by rememberSaveable { mutableStateOf(if (sessionEntered) initialPage else "login") }
    var appliedMode by rememberSaveable { mutableStateOf(realMode) }
    var confirmClearUsage by rememberSaveable { mutableStateOf(false) }
    var confirmClearGoal by rememberSaveable { mutableStateOf(false) }
    var permissionReturn by rememberSaveable { mutableStateOf("main") }
    var tab by rememberSaveable { mutableStateOf(0) }
    var goal by rememberSaveable { mutableStateOf(180) }
    var objective by rememberSaveable { mutableStateOf("Ter mais foco para estudar") }
    var active by rememberSaveable { mutableStateOf(true) }
    var dismissed by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var welcomeStep by rememberSaveable { mutableStateOf("intro") }
    var awaitingUsageReturn by rememberSaveable { mutableStateOf(false) }
    val contentScroll = rememberScrollState()
    val context = LocalContext.current
    LaunchedEffect(page, tab, realMode) { contentScroll.scrollTo(0) }
    // A troca de modo nasce na tela secreta. Aqui só descartamos a consulta anterior.
    LaunchedEffect(realMode) {
        if (appliedMode != realMode) {
            appliedMode = realMode
            onClearUsage()
            onSelectPeriod(UsagePeriodPreset.TODAY)
            page = "main"
            tab = 0
        }
    }
    val chatVisible = model.showDeveloperChat
    LaunchedEffect(chatVisible) {
        if (!chatVisible) {
            if (tab == 3) tab = 0
            if (page == "live") page = "main"
        }
    }
    val titles = if (chatVisible) listOf("Início", "Hábitos", "Metas", "Assistente")
        else listOf("Início", "Hábitos", "Metas")
    val needsLocalNetwork = Build.VERSION.SDK_INT >= 37
    fun permissionGranted(name: String) = ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
    fun finishWelcome() {
        onWelcomeCompleted()
        welcomeStep = "done"
        page = "main"
    }
    val welcomeAction = remember { mutableStateOf<() -> Unit>({}) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        welcomeStep = "notifications"
        welcomeAction.value()
    }
    val networkPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        finishWelcome()
    }
    fun advanceWelcome() {
        if (page != "welcome" || welcomeCompleted) return
        val usageStillNeeded = accessStatus != UsageAccessStatus.GRANTED && welcomeStep == "intro"
        val notificationsNeeded = Build.VERSION.SDK_INT >= 33 && !permissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        when {
            usageStillNeeded -> {
                welcomeStep = "usage"
                awaitingUsageReturn = true
                onManageAccess()
            }
            welcomeStep == "intro" || welcomeStep == "usage" -> {
                if (notificationsNeeded) {
                    welcomeStep = "notifications"
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else if (needsLocalNetwork && !permissionGranted("android.permission.ACCESS_LOCAL_NETWORK")) {
                    welcomeStep = "network"
                    networkPermission.launch("android.permission.ACCESS_LOCAL_NETWORK")
                } else finishWelcome()
            }
            welcomeStep == "notifications" -> {
                if (needsLocalNetwork && !permissionGranted("android.permission.ACCESS_LOCAL_NETWORK")) {
                    welcomeStep = "network"
                    networkPermission.launch("android.permission.ACCESS_LOCAL_NETWORK")
                } else finishWelcome()
            }
            else -> finishWelcome()
        }
    }
    welcomeAction.value = { advanceWelcome() }
    LaunchedEffect(resumeTick) {
        if (awaitingUsageReturn && resumeTick > 0) {
            awaitingUsageReturn = false
            onRefreshAccess()
            advanceWelcome()
        }
    }
    LaunchedEffect(settingsError) {
        if (settingsError && awaitingUsageReturn) {
            awaitingUsageReturn = false
            advanceWelcome()
        }
    }
    val suggestion = remember(realMode, goal, active, objective, dailyGoal, usageState.result) {
        if (!realMode) buildSuggestion(200, goal, active, objective,
            demoApps.take(3).joinToString(", ") { "${it.first} ${it.second} min" }, illustrative = true)
        else {
            val result = usageState.result
            if (result is UsageResult.Success && result.report.source == UsageSource.ANDROID_USAGE_STATS && result.report.apps.isNotEmpty()) {
                val total = (result.report.apps.sumOf { it.foregroundTimeMs } / 60_000L).toInt()
                val top = result.report.apps.sortedByDescending { it.foregroundTimeMs }.take(3)
                    .joinToString(", ") { "${it.appName} ${it.foregroundTimeMs / 60_000L} min" }
                buildSuggestion(total, dailyGoal?.minutes, dailyGoal?.active ?: true, dailyGoal?.objective, top, illustrative = false)
            } else null
        }
    }
    fun afterLogin() {
        page = if (welcomeCompleted) "main" else "welcome"
    }
    fun back() {
        page = when (page) {
            "objectives" -> "welcome"
            "transparency" -> "welcome"
            "permission" -> permissionReturn
            "login" -> "login"
            else -> "main"
        }
    }
    BackHandler(page != "welcome" && page != "login" && (page != "main" || tab != 0)) {
        if (page == "main") tab = 0 else back()
    }
    LaunchedEffect(sessionEntered, model.firebaseSignedIn) {
        if (!sessionEntered && model.firebaseSignedIn) {
            onEnterWithAccount()
            afterLogin()
        }
    }
    // Sem a barra do app, o conteúdo reserva o inset inferior. Com ela, a
    // própria NavigationBar inclui esse inset e encosta nos botões do Android.
    val bottomInset = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom)
    Column(
        modifier.fillMaxSize()
            .then(if (page == "main") Modifier else Modifier.windowInsetsPadding(bottomInset))
            .testTag("fluia-content"),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            if (page !in listOf("main", "welcome", "login")) TextButton(onClick = { back() }) { Text("‹ Voltar") }
            else FluiaWordmark(showDemoMark = !realMode, onOpenDeveloper = onOpenUsage)
            if (page == "main") TextButton(onClick = { page = "privacy" }) { Text("Privacidade") }
            else if (page != "login") BadgeLabel(if (page == "live") "Conectado" else "Protótipo")
        }
        if (chatVisible && (page == "live" || (page == "main" && tab == 3))) {
            val consulted = (usageState.result as? UsageResult.Success)
                ?.takeIf { it.report.source == UsageSource.ANDROID_USAGE_STATS && it.report.apps.isNotEmpty() }
            val consultedMinutes = consulted?.report?.apps?.sumOf { it.foregroundTimeMs }?.div(60_000L)?.toInt()
            val usageLabel = if (!realMode) minutesLabel(200) else consultedMinutes?.let { minutesLabel(it) }
            val comparison = when {
                !realMode -> goalComparison(200, goal, active)
                consultedMinutes != null && dailyGoal != null -> goalComparison(consultedMinutes, dailyGoal.minutes, dailyGoal.active)
                else -> "Ainda não há consulta para comparar com sua meta."
            }
            ChatScreen(model, onOpenUsage, Modifier.weight(1f), showDemoMark = !realMode,
                onWhySuggestion = { page = "sources" },
                offlineReply = { prompt ->
                    offlineCommandReply(
                        prompt, usageLabel, comparison,
                        if (realMode) dailyGoal?.objective ?: "Sem objetivo definido" else objective,
                        suggestion?.text ?: "Se fizer sentido, reserve um intervalo sem celular no próximo período de estudo.",
                        illustrative = !realMode,
                    )
                })
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(contentScroll).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                when (page) {
                    "login" -> LoginScreen(
                        model = model,
                        isGuestSession = isGuestSession,
                        onGuest = {
                            onEnterAsGuest()
                            afterLogin()
                        },
                        onSignedIn = {
                            onEnterWithAccount()
                            afterLogin()
                        },
                    )
                    "welcome" -> {
                        Text("Mais clareza sobre seus hábitos digitais.", style = MaterialTheme.typography.displayMedium)
                        Text("O FluIA ajuda a ver como você usa o celular, comparar com metas que você escolhe e refletir sobre mudanças pequenas.")
                        Notice("Vamos pedir algumas autorizações, nesta ordem. Você pode recusar qualquer uma e continuar. O monitor sobe em espera; a validação de foco só começa depois que você define a sessão em Metas. Consultas de uso continuam manuais.")
                        Text(buildString {
                            append("1. Uso dos aplicativos — o tempo em primeiro plano, sem mensagens, fotos ou senhas.\n")
                            append("2. Notificações — para avisos que você escolher receber.")
                            if (needsLocalNetwork) append("\n3. Rede local — para o assistente conversar com o computador.")
                        })
                        if (welcomeCompleted) PrimaryAction("Voltar ao FluIA") { page = "main" }
                        else {
                            Text(when (welcomeStep) {
                                "usage" -> "Abra o FluIA em Acesso ao uso e permita a leitura. Ao voltar, seguimos para a próxima."
                                "notifications" -> "Agora, as notificações."
                                "network" -> "Por último, a rede local."
                                else -> "Toque em Continuar para começar pelos pedidos."
                            }, style = MaterialTheme.typography.bodySmall)
                            if (welcomeStep == "intro") PrimaryAction("Continuar") { advanceWelcome() }
                        }
                    }
                    "objectives" -> {
                        BadgeLabel("Etapa 1 de 2")
                        Heading("O que você gostaria de cuidar na sua rotina?", "Você pode escolher uma ou mais opções e alterá-las depois.")
                        var selected by rememberSaveable { mutableStateOf(listOf<String>()) }
                        listOf("Ter mais foco para estudar", "Usar o celular com mais intenção", "Reservar tempo para descansar", "Entender meus hábitos", "Definir meu próprio objetivo").forEach { option ->
                            FilterChip(selected = option in selected, onClick = {
                                selected = if (option in selected) selected - option else selected + option
                            }, label = { Text(option, Modifier.padding(vertical = 10.dp)) }, modifier = Modifier.fillMaxWidth())
                        }
                        if ("Definir meu próprio objetivo" in selected) OutlinedTextField(objective, { objective = it.take(200) }, label = { Text("Seu objetivo pessoal") }, modifier = Modifier.fillMaxWidth())
                        PrimaryAction("Continuar") {
                            if ("Definir meu próprio objetivo" !in selected && selected.isNotEmpty()) objective = selected.joinToString("; ")
                            page = "transparency"
                        }
                        TextButton(onClick = { page = "transparency" }) { Text("Pular por enquanto") }
                    }
                    "transparency" -> {
                        BadgeLabel("Etapa 2 de 2")
                        Heading("Como os dados funcionam no FluIA", "Entenda o que você está explorando.")
                        Panel {
                            Text("Tempo de uso dos aplicativos")
                            Text("Distribuição do uso ao longo do período")
                            Text("Comparações com metas escolhidas por você")
                        }
                        Panel {
                            Text("Sua privacidade em primeiro lugar", style = MaterialTheme.typography.titleMedium)
                            Text("Esta demonstração não lê mensagens, fotos, senhas ou estatísticas do aparelho.")
                        }
                        Notice("Nesta demonstração, os dados são fictícios. Nenhuma consulta ao uso será iniciada.")
                        PrimaryAction("Continuar com dados de exemplo") { page = "main" }
                        TextButton(onClick = { permissionReturn = page; page = "permission" }) { Text("Sobre o acesso às estatísticas") }
                    }
                    "permission" -> {
                        Heading("Acesso às estatísticas de uso", "O Android permite consultar o tempo em primeiro plano por aplicativo.")
                        Notice("Autorizar não inicia uma leitura. Em Dados do aparelho, toque em Consultar uso. Essa consulta fica no aparelho, em memória, e não é enviada ao assistente.")
                        Text(when (accessStatus) {
                            UsageAccessStatus.GRANTED -> "Acesso autorizado"
                            UsageAccessStatus.DENIED -> "Acesso ainda não autorizado"
                            UsageAccessStatus.UNAVAILABLE -> "Não foi possível verificar o acesso"
                        })
                        PrimaryAction("Gerenciar acesso no Android", onManageAccess)
                        TextButton(onClick = onRefreshAccess) { Text("Verificar autorização novamente") }
                        if (settingsError) Text("Não foi possível abrir os ajustes. Procure Acesso ao uso nas configurações do Android.")
                        TextButton(onClick = { page = permissionReturn }) { Text("Voltar") }
                    }
                    "main" -> {
                        if (realMode) {
                            when (tab) {
                                0, 1 -> {
                                    RealUsageContent(
                                        usageState, accessStatus, settingsError, tab == 1, dailyGoal,
                                        onManageAccess, onRefreshAccess, onQueryUsage, onSelectPeriod,
                                        onDefineGoal = { tab = 2 },
                                    )
                                    if (tab == 0) suggestion?.let { if (!dismissed) SuggestionCard(it, onWhy = { page = "sources" }, onTalk = if (chatVisible) ({ tab = 3 }) else null, onDismiss = { dismissed = true }) }
                                }
                                2 -> RealGoalsContent(dailyGoal, goalBusy, goalError, onSaveDailyGoal,
                                    onDelete = { confirmClearGoal = true })
                            }
                        } else when (tab) {
                            0 -> {
                                Heading("Olá, que bom ter você aqui", "Veja como está o uso de hoje em relação à sua meta.")
                                Panel {
                                    Text("Uso de hoje", style = MaterialTheme.typography.titleMedium)
                                    Text(minutesLabel(demoApps.sumOf { it.second }), style = MaterialTheme.typography.displayLarge)
                                    Text(if (active) "Meta diária: ${minutesLabel(goal)}" else "Meta pausada", style = MaterialTheme.typography.labelLarge)
                                    LinearProgressIndicator(progress = { (200f / goal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp))
                                    Text(goalComparison(200, goal, active), style = MaterialTheme.typography.bodyMedium)
                                }
                                suggestion?.let { if (!dismissed) SuggestionCard(it, onWhy = { page = "sources" }, onTalk = if (chatVisible) ({ tab = 3 }) else null, onDismiss = { dismissed = true }) }
                                Heading("Mais utilizados hoje", "Os 3 aplicativos principais de um total de 3 h 20 min.")
                                AppRows(demoApps.take(3))
                                TextButton(onClick = { tab = 1 }) { Text("Ver detalhes dos hábitos →") }
                            }
                            1 -> HabitsScreen()
                            2 -> GoalsScreen(
                                goal,
                                objective,
                                active,
                                onSave = { minutes, text ->
                                    goal = minutes
                                    objective = text
                                    active = true
                                },
                                onPause = { active = !active },
                            )
                        }
                    }
                    "sources" -> {
                        Heading("Por que essa sugestão?", "A observação e a sugestão são coisas diferentes.")
                        val current = suggestion
                        if (current == null) Notice("Ainda não há sugestão. Consulte o uso de hoje para comparar com a sua meta.")
                        else {
                            Panel { Text("1. Dados usados na observação", style = MaterialTheme.typography.titleMedium); Text(current.observation) }
                            Panel { Text("2. Relação com sua meta", style = MaterialTheme.typography.titleMedium); Text(current.relation) }
                            Panel { Text("3. Informação obtida em fonte", style = MaterialTheme.typography.titleMedium); Text(current.sourceNote) }
                            Panel(tonal = true) {
                                Text("4. Sugestão", style = MaterialTheme.typography.titleMedium)
                                Text(current.text)
                                Text("É uma possibilidade opcional, não um diagnóstico.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    "privacy" -> {
                        Heading("Privacidade e configurações", "Você decide como explorar o FluIA.")
                        if (isGuestSession && !model.firebaseSignedIn) {
                            Notice("Você está usando o FluIA sem login. Conta e token avançado ficam em Privacidade ou na área técnica.")
                        }
                        AuthAccessPanel(model, showSharedToken = true)
                        model.error?.let { Text(it) }
                        Notice(if (realMode) "Modo Dados do aparelho. As leituras são locais e manuais. Não são anexadas automaticamente ao chat."
                            else "Modo Demonstração. Os exemplos fictícios não alteram seus dados nem sua meta pessoal.")
                        Panel {
                            Text("Permissões e preferências", style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = { permissionReturn = page; page = "permission" }) { Text("Gerenciar acesso às estatísticas →") }
                            Text("Lembretes da meta diária: indisponíveis neste protótipo. Nenhum lembrete diário é agendado.")
                        }
                        Panel {
                            Text("Processamento dos dados", style = MaterialTheme.typography.titleLarge)
                            Text("As metas de demonstração duram nesta sessão do aplicativo. Sua meta pessoal fica no armazenamento privado do aparelho, fora do backup. As consultas de uso ficam apenas em memória. O chat conectado envia mensagens e contexto da sessão de foco ao endpoint configurado no build (emulador local ou HTTPS de homologação). Em HTTPS, o token Bearer fica só em memória e nunca no APK. Seu histórico de chat fica em memória no aplicativo.")
                            Text("O monitor sobe ao abrir o app em espera. A validação de distração só começa depois que você define objetivo, tempo e apps em Metas.")
                        }
                        Panel {
                            Text("Seus dados", style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = { confirmDelete = true }, enabled = !model.loading) { Text("Excluir histórico de conversas", color = MaterialTheme.colorScheme.error) }
                            TextButton(onClick = { confirmClearUsage = true }) { Text("Limpar dados de uso consultados") }
                            TextButton(onClick = { confirmClearGoal = true }, enabled = !goalBusy && dailyGoal != null) { Text("Excluir meta pessoal") }
                            TextButton(onClick = { onOpenUsage() }) { Text("Gerenciar consulta do aparelho") }
                            Text("Status do monitor (detalhes técnicos). Ajuste a validação em Metas.", style = MaterialTheme.typography.bodySmall)
                            FocusPanel()
                            Text("Os dados fictícios do resumo não são um histórico coletado. O relatório real de foco pode ser apagado no painel da sessão após encerrar o monitor.", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Protótipo Alpha 1. Não realiza diagnósticos, mas sim, tenta classificar possibilidades de melhorias pessoais para bem estar digital.", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { page = "welcome" }) { Text("Rever apresentação") }
                    }
                }
            }
        }
        // Inclui o inset inferior uma vez. Se o pai já o consumiu, a altura não cresce de novo.
        if (page == "main") NavigationBar(
            modifier = Modifier.testTag("app-navigation"),
            windowInsets = NavigationBarDefaults.windowInsets,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        ) {
            titles.forEachIndexed { index, title ->
                NavigationBarItem(selected = tab == index, onClick = {
                    if (realMode && index == 0 && usageState.preset != UsagePeriodPreset.TODAY) {
                        onClearUsage()
                        onSelectPeriod(UsagePeriodPreset.TODAY)
                    }
                    tab = index
                },
                    icon = { NavigationGlyph(index) }, label = { Text(title) })
            }
        }
    }
    if (confirmClearUsage) AlertDialog(onDismissRequest = { confirmClearUsage = false },
        title = { Text("Limpar dados consultados?") },
        text = { Text("Remove a consulta da memória do FluIA e cancela uma leitura em andamento. Não apaga o histórico do Android nem o relatório de foco.") },
        confirmButton = { TextButton(onClick = { onClearUsage(); confirmClearUsage = false }) { Text("Limpar consulta") } },
        dismissButton = { TextButton(onClick = { confirmClearUsage = false }) { Text("Cancelar") } })
    if (confirmClearGoal) AlertDialog(onDismissRequest = { confirmClearGoal = false },
        title = { Text("Excluir meta pessoal?") },
        text = { Text("Apaga a meta diária salva neste aparelho. A meta da demonstração e a sessão de foco permanecem separadas.") },
        confirmButton = { TextButton(enabled = !goalBusy, onClick = { onDeleteDailyGoal(); confirmClearGoal = false }) { Text("Excluir meta") } },
        dismissButton = { TextButton(onClick = { confirmClearGoal = false }) { Text("Cancelar") } })
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("Excluir histórico de conversas?") },
        text = { Text("As mensagens em memória do chat conectado e a conversa ilustrativa serão removidas. Isso não apaga registros do servidor nem o relatório de foco.") },
        confirmButton = { TextButton(enabled = !model.loading, onClick = { model.clear(); confirmDelete = false }) { Text("Excluir histórico") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } })
}

@Composable
private fun HabitsScreen() {
    var weekly by rememberSaveable { mutableStateOf(false) }
    Heading("Hábitos", if (weekly) "Últimos 7 dias fictícios, incluindo hoje." else "Hoje, de 00h até 21h. Exemplo simulado.")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(!weekly, { weekly = false }, label = { Text("Dia") })
        FilterChip(weekly, { weekly = true }, label = { Text("Semana") })
    }
    Panel {
        Text(if (weekly) "Média diária na semana" else "Total do dia", style = MaterialTheme.typography.titleMedium)
        Text(minutesLabel(if (weekly) demoWeek.sum() / demoWeek.size else 200), style = MaterialTheme.typography.displayMedium)
        val values = if (weekly) demoWeek else listOf(35, 65, 80, 20)
        val labels = if (weekly) listOf("S", "T", "Q", "Q", "S", "S", "Hoje") else listOf("Manhã", "Tarde", "Noite", "Madr.")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            values.forEachIndexed { i, value ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${value}m", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.width(20.dp).height((100f * value / values.max()).dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    Spacer(Modifier.height(8.dp))
                    Text(labels[i], style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    if (!weekly) { Heading("Uso por aplicativo", "Toque para ver o detalhe."); AppRows(demoApps) }
    else Text("Total da semana: ${minutesLabel(demoWeek.sum())}. Valores ilustrativos, sem consulta ao aparelho.")
}

@Composable
private fun LoginScreen(
    model: ChatViewModel,
    isGuestSession: Boolean,
    onGuest: () -> Unit,
    onSignedIn: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(model.firebaseSignedIn) {
        if (model.firebaseSignedIn) onSignedIn()
    }
    Heading("Entrar no FluIA", "Use a conta do time ou continue sem login por enquanto.")
    Panel {
        Text("Conta do time", style = MaterialTheme.typography.titleLarge)
        if (!model.firebaseAvailable) {
            Text(
                "Firebase Auth não está disponível neste build. Você pode continuar sem login.",
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            OutlinedTextField(
                email,
                { email = it.take(200) },
                enabled = !model.authBusy,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("E-mail") },
            )
            OutlinedTextField(
                password,
                { password = it.take(200) },
                enabled = !model.authBusy,
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Senha") },
            )
            Button(
                onClick = {
                    model.signIn(email, password)
                    password = ""
                },
                enabled = !model.authBusy && email.isNotBlank() && password.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(if (model.authBusy) "Entrando…" else "Entrar", style = MaterialTheme.typography.labelLarge) }
        }
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    Panel(tonal = true) {
        Text("Usar sem login", style = MaterialTheme.typography.titleLarge)
        Text(
            "Opção temporária para explorar o app. Recursos autenticados do assistente pedem conta depois.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(
            onClick = onGuest,
            enabled = !model.authBusy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Continuar sem login", style = MaterialTheme.typography.labelLarge) }
        if (isGuestSession) {
            Text("Você já estava em modo sem login neste aparelho.", style = MaterialTheme.typography.bodySmall)
        }
    }
    Text(
        "Token compartilhado de homologação continua só na área técnica (sete toques em FluIA).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun GoalsScreen(goal: Int, objective: String, active: Boolean, onSave: (Int, String) -> Unit, onPause: () -> Unit) {
    var edit by rememberSaveable { mutableStateOf(false) }
    var minutes by rememberSaveable(goal) { mutableStateOf(goal.toFloat()) }
    var text by rememberSaveable(objective) { mutableStateOf(objective) }
    Heading("Metas", "Uma meta deve servir à sua rotina. Você pode ajustá-la quando precisar.")
    Panel {
        BadgeLabel(if (active) "Meta ativa · todos os dias" else "Meta pausada")
        Text("Usar o celular por até ${minutesLabel(goal)} por dia.", style = MaterialTheme.typography.headlineMedium)
        Text("Objetivo: $objective")
        PrimaryAction("Ajustar meta") { edit = true }
        TextButton(onClick = onPause) { Text(if (active) "Pausar meta" else "Retomar meta") }
    }
    if (edit) Panel {
        Text("Editar meta diária", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(text, { text = it.take(200) }, label = { Text("Objetivo pessoal") }, modifier = Modifier.fillMaxWidth())
        Text("Tempo desejado: ${minutesLabel(minutes.toInt())}")
        Slider(minutes, { minutes = it }, valueRange = 30f..480f, steps = 29)
        Text("Aplica-se a todos os dias nesta demonstração. Lembretes não são agendados.", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { onSave(minutes.toInt(), text.trim()); edit = false }, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Salvar meta") }
        TextButton(onClick = { minutes = goal.toFloat(); text = objective; edit = false }) { Text("Cancelar") }
    }
    FocusGoalsSection()
    Notice("Meta diária da demonstração e sessão de foco ficam neste aparelho. O monitor valida só depois de ativar a sessão de foco.")
}

@Composable
private fun AppRows(apps: List<Pair<String, Int>>) {
    var detail by remember { mutableStateOf<Pair<String, Int>?>(null) }
    Panel {
        apps.forEach { app ->
            TextButton(onClick = { detail = app }, contentPadding = PaddingValues(vertical = 8.dp), modifier = Modifier.fillMaxWidth()) {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text(app.first.take(2).uppercase(), Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(12.dp))
                Text(app.first, Modifier.weight(1f))
                Text("${app.second} min  ›")
            }
        }
    }
    detail?.let { app -> AlertDialog(onDismissRequest = { detail = null }, title = { Text(app.first) },
        text = { Text("${app.second} min neste dia fictício. Não há histórico real de aberturas ou horários neste exemplo.") },
        confirmButton = { TextButton(onClick = { detail = null }) { Text("Fechar") } }) }
}

@Composable
internal fun Heading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.headlineLarge)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun BadgeLabel(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        // Chip informativo: padding garante altura legível; não é alvo de toque isolado.
        Text(
            text,
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
internal fun Panel(tonal: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = if (tonal) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = if (tonal) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun Notice(text: String) { Panel(tonal = true) { Text(text, style = MaterialTheme.typography.bodyMedium) } }

@Composable
internal fun PrimaryAction(label: String, action: () -> Unit) {
    Button(
        onClick = action,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(label, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun FluiaWordmark(showDemoMark: Boolean, onOpenDeveloper: () -> Unit) {
    val gate = remember { DeveloperTapGate() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primary) {
            Text("❋", Modifier.padding(10.dp), style = MaterialTheme.typography.titleLarge)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("FluIA", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.clickable {
                    if (gate.tap(SystemClock.elapsedRealtime())) onOpenDeveloper()
                })
            if (showDemoMark) Box(
                Modifier.padding(start = 6.dp).size(8.dp)
                    .background(MaterialTheme.colorScheme.secondary, CircleShape)
                    .testTag("demo-indicator"),
            )
        }
    }
}

@Composable
private fun SuggestionCard(suggestion: FluiaSuggestion, onWhy: () -> Unit, onTalk: (() -> Unit)?, onDismiss: () -> Unit) {
    Panel(tonal = true) {
        Text("Sugestão", style = MaterialTheme.typography.titleLarge)
        Text(suggestion.text)
        TextButton(onClick = onWhy) { Text("Por que essa sugestão?") }
        if (onTalk != null) PrimaryAction("Conversar sobre isso", onTalk)
        TextButton(onClick = onDismiss) { Text("Agora não") }
    }
}

/** Ícones vetoriais locais, sem fontes de ícones remotas ou dependências extras. */
@Composable
private fun NavigationGlyph(index: Int) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24
        val stroke = Stroke(1.8f * u)
        when (index) {
            0 -> drawPath(Path().apply { moveTo(3*u, 11*u); lineTo(12*u, 3*u); lineTo(21*u, 11*u); moveTo(6*u, 9*u); lineTo(6*u, 21*u); lineTo(18*u,21*u); lineTo(18*u,9*u) }, color, style = stroke)
            1 -> listOf(10f, 17f, 13f).forEachIndexed { i, h -> drawRoundRect(color, Offset((4+i*6)*u,(22-h)*u), Size(3*u,h*u)) }
            2 -> drawPath(Path().apply { moveTo(5*u,22*u); lineTo(5*u,3*u); lineTo(20*u,3*u); lineTo(17*u,8*u); lineTo(20*u,13*u); lineTo(5*u,13*u) }, color, style = stroke)
            3 -> drawPath(Path().apply { moveTo(3*u,3*u); lineTo(21*u,3*u); lineTo(21*u,17*u); lineTo(9*u,17*u); lineTo(3*u,22*u); close() }, color, style = stroke)
        }
    }
}
