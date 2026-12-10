package com.fluia.fluiagent.ui

import android.Manifest
import android.content.Intent
import android.provider.Settings
import com.fluia.fluiagent.recommendations.configuresNotifications
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.LocalDemoViewModel
import android.os.SystemClock
import androidx.compose.foundation.clickable
import com.fluia.fluiagent.chat.DeveloperTapGate
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fluia.fluiagent.R
import com.fluia.fluiagent.chat.ChatViewModel
import com.fluia.fluiagent.goals.DailyGoal
import com.fluia.fluiagent.profile.LocalProfileRepository
import com.fluia.fluiagent.profile.normalizePreferredName
import com.fluia.fluiagent.usage.*
import androidx.compose.ui.platform.testTag
import com.fluia.fluiagent.ui.theme.FluiaTextFieldShape
import com.fluia.fluiagent.ui.theme.fluiaOutlinedFieldColors
import com.fluia.fluiagent.ui.theme.minTouchHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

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

/** Nome amigável a partir do e-mail (parte local), se houver. */
internal fun displayNameFromEmail(email: String?): String? {
    val local = email?.substringBefore("@")?.trim().orEmpty()
    if (local.isEmpty()) return null
    return local.split('.', '_', '-', ' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { part ->
            part.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
        }
        .takeIf { it.isNotBlank() }
}

/** Prioriza como a pessoa pediu para ser chamada no perfil local; respeita recusa explícita. */
internal fun resolveGreetingName(
    preferredName: String?,
    namePromptAnswered: Boolean = preferredName != null,
    firebaseSignedIn: Boolean = false,
    firebaseEmail: String? = null,
): String? {
    normalizePreferredName(preferredName)?.let { return it }
    if (namePromptAnswered) return null
    return if (firebaseSignedIn) displayNameFromEmail(firebaseEmail) else null
}

/** Ex.: "Olá Maria, boa tarde!" ou "Olá, boa noite!". */
internal fun homeGreeting(displayName: String?, hour: Int = LocalTime.now().hour): String {
    val period = when (hour) {
        in 5..11 -> "bom dia!"
        in 12..17 -> "boa tarde!"
        else -> "boa noite!"
    }
    val name = displayName?.trim()?.takeIf { it.isNotEmpty() }
    return if (name != null) "Olá $name, $period" else "Olá, $period"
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
    refreshProgress: Float = 0f,
    onRefreshUsageNow: () -> Unit = onQueryUsage,
    onBootstrapUsage: () -> Unit = {},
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
    requestedSuggestionId: String? = null,
    requestedSuggestionScope: String? = null,
    onSuggestionOpened: () -> Unit = {},
    sessionEntered: Boolean = true,
    isGuestSession: Boolean = false,
    onEnterAsGuest: () -> Unit = {},
    onEnterWithAccount: () -> Unit = {},
    onReturnToLogin: () -> Unit = {},
    askLocalNetwork: Boolean = false,
    recommendations: com.fluia.fluiagent.recommendations.RecommendationsViewModel? = null,
    localDemo: LocalDemoViewModel? = null,
) {
    // Estado do protótipo restaurável em rotação, sem armazenar perfil pessoal em disco.
    val entryPage = if (!sessionEntered) "login" else if (initialPage == "main") "profile" else initialPage
    var page by rememberSaveable { mutableStateOf(entryPage) }
    var editProfile by rememberSaveable { mutableStateOf(false) }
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
    LaunchedEffect(page) {
        if (page == "main" || page == "profile_context" || page == "scenarios") localDemo?.refresh()
    }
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
    // Início sempre representa o dia local, mesmo após escolher 24h em Hábitos.
    LaunchedEffect(tab, realMode, usageState.preset, usageState.loading) {
        if (realMode && tab == 0 && !usageState.loading && usageState.preset != UsagePeriodPreset.TODAY) {
            onSelectPeriod(UsagePeriodPreset.TODAY)
        }
    }

    LaunchedEffect(chatVisible) {
        if (!chatVisible) {
            if (tab == 3) tab = 0
            if (page == "live") page = "main"
        }
    }
    val titles = if (chatVisible) listOf("Início", "Hábitos", "Metas", "Assistente")
        else listOf("Início", "Hábitos", "Metas")
    val needsLocalNetwork = askLocalNetwork && Build.VERSION.SDK_INT >= 37
    fun permissionGranted(name: String) = ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
    fun finishWelcome() {
        onWelcomeCompleted()
        welcomeStep = "done"
        editProfile = false
        page = "profile"
    }
    var permissionRefresh by remember { mutableIntStateOf(0) }
    val notificationsAllowed = remember(permissionRefresh, resumeTick) {
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionRefresh++
        onRefreshAccess()
    }
    val networkPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionRefresh++
        onRefreshAccess()
    }
    LaunchedEffect(resumeTick) {
        if (awaitingUsageReturn && resumeTick > 0) {
            awaitingUsageReturn = false
            onRefreshAccess()
        }
    }
    LaunchedEffect(settingsError) {
        if (settingsError && awaitingUsageReturn) awaitingUsageReturn = false
    }
    LaunchedEffect(realMode, accessStatus, welcomeCompleted, page) {
        if (realMode && welcomeCompleted && page == "main" && accessStatus == UsageAccessStatus.GRANTED) {
            onBootstrapUsage()
        }
    }
    LaunchedEffect(sessionEntered) {
        if (!sessionEntered && page != "login") page = "login"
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
        editProfile = false
        page = if (welcomeCompleted) "profile" else "welcome"
    }
    val profileScope = if (model.firebaseSignedIn) model.firebaseUid?.let { "account:$it" } else "guest"
    var preferredName by remember(profileScope) { mutableStateOf<String?>(null) }
    var namePromptAnswered by remember(profileScope) { mutableStateOf(false) }
    LaunchedEffect(profileScope) {
        if (profileScope != null) {
            recommendations?.bindScope(profileScope)
            val savedProfile = withContext(Dispatchers.IO) {
                runCatching { LocalProfileRepository(context, profileScope).read() }.getOrNull()
            }
            preferredName = savedProfile?.preferredName
            namePromptAnswered = savedProfile?.namePromptAnswered == true
        } else {
            preferredName = null
            namePromptAnswered = false
        }
    }
    val greetingName = resolveGreetingName(
        preferredName = preferredName,
        namePromptAnswered = namePromptAnswered,
        firebaseSignedIn = model.firebaseSignedIn,
        firebaseEmail = model.firebaseEmail,
    )
    // O link carrega apenas IDs. O conteúdo é lido do armazenamento da conta atual.
    val localCard by LocalAdvice.card.collectAsState()
    val scenarioCard by LocalAdvice.scenarioCard.collectAsState()
    val requestedLocal = when {
        localDemo == null -> null
        BuildConfig.LOCAL_SCENARIOS && requestedSuggestionScope == LocalAdvice.SCENARIO_SCOPE -> scenarioCard
        requestedSuggestionScope == LocalAdvice.SCOPE && accessStatus == UsageAccessStatus.GRANTED -> localCard
        else -> null
    }?.takeIf { it.id == requestedSuggestionId }
    val requestedSuggestion = requestedLocal ?: recommendations?.suggestions?.firstOrNull {
        it.id == requestedSuggestionId && requestedSuggestionScope == profileScope && model.firebaseSignedIn
    }
    if (requestedSuggestion != null) {
        AlertDialog(
            onDismissRequest = onSuggestionOpened,
            title = { Text(requestedSuggestion.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (requestedSuggestionScope == LocalAdvice.SCENARIO_SCOPE) Text("Telemetria fictícia")
                    Text(requestedSuggestion.body)
                    if (requestedSuggestion.motivo.isNotBlank()) Text(requestedSuggestion.motivo)
                    if (requestedSuggestion.chunkIds.isNotEmpty())
                        Text("Fontes citadas: ${requestedSuggestion.chunkIds.joinToString()}")
                }
            },
            confirmButton = {
                val scenarioCard = requestedSuggestionScope == LocalAdvice.SCENARIO_SCOPE
                TextButton(onClick = {
                    page = if (scenarioCard) "scenarios" else "main"
                    tab = 0
                    onSuggestionOpened()
                }) { Text(if (scenarioCard) "Ver cenário" else "Ver sugestões no início") }
            },
            dismissButton = { TextButton(onClick = onSuggestionOpened) { Text("Fechar") } },
        )
    }
    val introPages = setOf("welcome", "objectives", "transparency", "permission")
    fun back() {
        when (page) {
            "welcome" -> {
                if (localDemo == null) {
                    onReturnToLogin()
                    page = "login"
                } else page = "profile"
            }
            "objectives" -> page = "welcome"
            "transparency" -> page = "objectives"
            "permission" -> page = permissionReturn
            "profile_context" -> page = if (editProfile) "privacy" else "main"
            "login" -> Unit
            else -> page = "main"
        }
    }
    BackHandler(page != "login" && (localDemo == null || page != "welcome") && (page != "main" || tab != 0)) {
        if (page == "main") tab = 0 else back()
    }
    LaunchedEffect(sessionEntered, model.firebaseSignedIn) {
        if (!sessionEntered && model.firebaseSignedIn) {
            onEnterWithAccount()
            afterLogin()
        }
    }
    if (page == "profile" && sessionEntered) {
        // Sem UID de uma conta autenticada, nunca cair no perfil do convidado.
        val profileScope = if (model.firebaseSignedIn) model.firebaseUid?.let { "account:$it" } else "guest"
        if (profileScope == null) {
            Column(modifier.padding(24.dp)) {
                Text("Não foi possível identificar a conta para abrir seu perfil.")
                TextButton(onClick = { onReturnToLogin(); page = "login" }) { Text("Voltar ao login") }
            }
        } else key(profileScope) {
            ProfileOnboardingScreen(
                scope = profileScope,
                skipCompleted = !editProfile,
                accessStatus = accessStatus,
                onProfileChanged = { updated ->
                    preferredName = updated?.preferredName
                    namePromptAnswered = updated?.namePromptAnswered == true
                },
                onDone = { page = "main" },
                beforeDelete = localDemo?.let { demo -> { id -> demo.deleteProfile(id) } },
                collectOnboardingUsage = localDemo == null,
                onFinished = localDemo?.let { { page = "profile_context" } },
                modifier = modifier,
            )
        }
        return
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
        // Login já traz a marca no centro; o topo fica só nas demais telas.
        if (page != "login") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                when {
                    page == "welcome" && localDemo != null -> Spacer(Modifier.width(48.dp))
                    page in introPages -> SoftBackButton(onClick = { back() })
                    page == "main" -> FluiaWordmark(
                        showDemoMark = !realMode,
                        onOpenDeveloper = onOpenUsage,
                    )
                    else -> TextButton(onClick = { back() }) { Text("‹ Voltar") }
                }
                when {
                    page == "main" -> TextButton(onClick = { page = "privacy" }) { Text("Privacidade") }
                    page in introPages -> FluiaAppMark()
                    page == "live" -> BadgeLabel("Conectado")
                    // Sem rótulo "Protótipo" no topo (detalhe da sugestão, privacidade, etc.).
                }
            }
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
        } else if (page == "login") {
            LoginScreen(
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
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
            )
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(contentScroll).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                when (page) {
                    "welcome" -> {
                        PermissionsSetupScreen(
                            accessStatus = accessStatus,
                            settingsError = settingsError,
                            notificationsGranted = notificationsAllowed,
                            showLocalNetwork = needsLocalNetwork,
                            localNetworkGranted = !needsLocalNetwork ||
                                permissionGranted("android.permission.ACCESS_LOCAL_NETWORK"),
                            welcomeCompleted = welcomeCompleted,
                            remoteAnalysisConsent = recommendations?.consentGranted == true,
                            signedIn = model.firebaseSignedIn,
                            localDemo = localDemo != null,
                            onRemoteAnalysisConsentChange = { recommendations?.setConsent(it) },
                            onOpenUsageSettings = {
                                awaitingUsageReturn = true
                                onManageAccess()
                            },
                            onRefreshAccess = onRefreshAccess,
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= 33) {
                                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onRequestLocalNetwork = {
                                networkPermission.launch("android.permission.ACCESS_LOCAL_NETWORK")
                            },
                            onContinue = { finishWelcome() },
                            onBackToMain = { page = "main" },
                        )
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
                        if ("Definir meu próprio objetivo" in selected) {
                            OutlinedTextField(
                                objective,
                                { objective = it.take(200) },
                                label = { Text("Seu objetivo pessoal") },
                                modifier = Modifier.fillMaxWidth(),
                                shape = FluiaTextFieldShape,
                                colors = fluiaOutlinedFieldColors(),
                            )
                        }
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
                        PermissionsSetupScreen(
                            accessStatus = accessStatus,
                            settingsError = settingsError,
                            notificationsGranted = notificationsAllowed,
                            showLocalNetwork = needsLocalNetwork,
                            localNetworkGranted = !needsLocalNetwork ||
                                permissionGranted("android.permission.ACCESS_LOCAL_NETWORK"),
                            welcomeCompleted = true,
                            compact = true,
                            remoteAnalysisConsent = recommendations?.consentGranted == true,
                            signedIn = model.firebaseSignedIn,
                            localDemo = localDemo != null,
                            onRemoteAnalysisConsentChange = { recommendations?.setConsent(it) },
                            onOpenUsageSettings = onManageAccess,
                            onRefreshAccess = onRefreshAccess,
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= 33) {
                                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onRequestLocalNetwork = {
                                networkPermission.launch("android.permission.ACCESS_LOCAL_NETWORK")
                            },
                            onContinue = { page = permissionReturn },
                            onBackToMain = { page = permissionReturn },
                        )
                    }
                    "main" -> {
                        if (realMode) {
                            when (tab) {
                                0, 1 -> {
                                    RealUsageContent(
                                        usageState, accessStatus, settingsError, tab == 1, dailyGoal,
                                        onManageAccess, onRefreshAccess, onQueryUsage, onSelectPeriod,
                                        onDefineGoal = { tab = 2 },
                                        onOpenHabits = { tab = 1 },
                                        refreshProgress = refreshProgress,
                                        onRefreshNow = onRefreshUsageNow,
                                        userName = greetingName,
                                        suggestionSlot = if (tab == 0 && localDemo == null) {
                                            {
                                                RecommendationsSection(
                                                    recommendations = recommendations,
                                                    profileScope = profileScope,
                                                    signedIn = model.firebaseSignedIn,
                                                    localSuggestion = suggestion.takeUnless { dismissed },
                                                    onWhyLocal = { page = "sources" },
                                                    onTalk = if (chatVisible) ({ tab = 3 }) else null,
                                                    onOpenGoals = { tab = 2 },
                                                    onDismissLocal = { dismissed = true },
                                                    onSaveDailyGoal = onSaveDailyGoal,
                                                )
                                            }
                                        } else null,
                                    )
                                    if (BuildConfig.LOCAL_SCENARIOS && localDemo != null && tab == 0) {
                                        TextButton(onClick = { page = "scenarios" }) { Text("Cenários") }
                                    }
                                    if (localDemo != null && tab == 0) LocalAnalysisSection(
                                        localDemo, accessStatus,
                                        onCheckin = { page = "checkin" },
                                        onProfile = { editProfile = false; page = "profile" },
                                        onGoals = { tab = 2 },
                                        onPrivacy = { page = "privacy" },
                                    )
                                    if (localDemo != null && tab == 1) LocalHistorySection(localDemo)
                                }
                                2 -> {
                                    if (localDemo != null) LocalGoalSection(localDemo)
                                    RealGoalsContent(dailyGoal, goalBusy, goalError, onSaveDailyGoal,
                                        onDelete = { confirmClearGoal = true })
                                }
                            }
                        } else when (tab) {
                            0 -> {
                                Heading(
                                    homeGreeting(greetingName),
                                    "Veja como está o seu uso hoje em relação à sua meta.",
                                )
                                Panel {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "Uso de hoje",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        BadgeLabel(if (active) "Meta diária: ${minutesLabel(goal)}" else "Meta pausada")
                                    }
                                    Text(
                                        minutesLabel(demoApps.sumOf { it.second }),
                                        style = MaterialTheme.typography.displayMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(goalComparison(200, goal, active), style = MaterialTheme.typography.bodyMedium)
                                    val ratio = if (!active || goal <= 0) 0f else (200f / goal).coerceAtLeast(0f)
                                    val within = ratio.coerceIn(0f, 1f)
                                    val overShare = if (ratio > 1f) ((ratio - 1f) / ratio).coerceIn(0f, 0.4f) else 0f
                                    val withinShare = if (ratio > 1f) 1f - overShare else within
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(Modifier.fillMaxWidth().height(10.dp)) {
                                            Surface(
                                                Modifier.fillMaxSize(),
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surfaceContainer,
                                            ) {}
                                            Row(Modifier.fillMaxSize()) {
                                                if (withinShare > 0f) {
                                                    Box(Modifier.fillMaxHeight().weight(withinShare)) {
                                                        Surface(
                                                            Modifier.fillMaxSize(),
                                                            color = MaterialTheme.colorScheme.primary,
                                                            shape = CircleShape,
                                                        ) {}
                                                    }
                                                }
                                                if (overShare > 0f) {
                                                    Box(Modifier.fillMaxHeight().weight(overShare)) {
                                                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.secondary) {}
                                                    }
                                                }
                                                if (ratio < 1f) {
                                                    Spacer(Modifier.weight((1f - within).coerceAtLeast(0.001f)))
                                                }
                                            }
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("0 h", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                "Meta: ${minutesLabel(goal)}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                                RecommendationsSection(
                                    recommendations = recommendations,
                                    profileScope = profileScope,
                                    signedIn = model.firebaseSignedIn,
                                    localSuggestion = suggestion.takeUnless { dismissed },
                                    onWhyLocal = { page = "sources" },
                                    onTalk = if (chatVisible) ({ tab = 3 }) else null,
                                    onOpenGoals = { tab = 2 },
                                    onDismissLocal = { dismissed = true },
                                    onSaveDailyGoal = onSaveDailyGoal,
                                )
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("Mais utilizados hoje", style = MaterialTheme.typography.titleLarge)
                                    TextButton(onClick = { tab = 1 }) { Text("Ver detalhes ›") }
                                }
                                // Início: um card com a lista (padrão do design); detalhe fica em Hábitos.
                                val homeApps = demoApps.take(3)
                                val homeTotal = demoApps.sumOf { it.second }
                                Panel {
                                    homeApps.forEachIndexed { index, app ->
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Surface(
                                                    shape = MaterialTheme.shapes.medium,
                                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                                ) {
                                                    Text(
                                                        app.first.take(2).uppercase(),
                                                        Modifier.padding(10.dp),
                                                        style = MaterialTheme.typography.labelMedium,
                                                    )
                                                }
                                                Spacer(Modifier.width(12.dp))
                                                Text(app.first, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                                Text("${app.second} min", style = MaterialTheme.typography.bodyLarge)
                                            }
                                            LinearProgressIndicator(
                                                progress = { (app.second.toFloat() / homeTotal).coerceIn(0f, 1f) },
                                                modifier = Modifier.fillMaxWidth().height(6.dp),
                                                color = MaterialTheme.colorScheme.primary,
                                                trackColor = MaterialTheme.colorScheme.secondaryContainer,
                                            )
                                            if (index < homeApps.lastIndex) {
                                                HorizontalDivider(
                                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        "Mostrando os ${homeApps.size} aplicativos principais de um total de ${minutesLabel(homeTotal)} hoje.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            1 -> HabitsScreen(goalMinutes = goal, goalActive = active)
                            2 -> UnifiedGoalsSection(
                                dailyGoal = runCatching {
                                    DailyGoal(goal.coerceIn(30, 480), objective, active)
                                }.getOrNull(),
                                goalBusy = false,
                                goalError = null,
                                onSaveDailyGoal = { saved ->
                                    goal = saved.minutes
                                    objective = saved.objective
                                    active = saved.active
                                },
                                onDeleteDailyGoal = {
                                    goal = 180
                                    objective = "Ter mais foco para estudar"
                                    active = true
                                },
                            )
                        }
                    }
                    "scenarios" -> if (BuildConfig.LOCAL_SCENARIOS && localDemo != null) {
                        LocalScenariosPanel(localDemo) { page = "privacy" }
                    }
                    "profile_context" -> {
                        if (localDemo != null) LocalProfileContextSection(localDemo, onDone = ::back)
                    }
                    "checkin" -> {
                        if (localDemo != null) LocalCheckinSection(localDemo, onPrivacy = { page = "privacy" })
                    }
                    "sources" -> {
                        Heading("Por que essa sugestão?", "Os passos que sustentam essa ideia.")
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
                        Panel {
                            Text("Perfil inicial", style = MaterialTheme.typography.titleMedium)
                            Text(if (localDemo != null) "O Mac recebe apenas as escolhas do questionário usadas na análise autorizada."
                                else "Respostas salvas somente neste aparelho, separadas por conta ou convidado.")
                            TextButton(enabled = localDemo?.busy != true, onClick = {
                                editProfile = true
                                page = if (welcomeCompleted) "profile" else "welcome"
                            }) { Text("Revisar ou excluir meu perfil") }
                            if (localDemo != null) TextButton(onClick = {
                                editProfile = true
                                page = "profile_context"
                            }) { Text("Editar horário de dormir e finalidade dos apps") }
                        }
                        if (model.firebaseSignedIn) {
                            Panel {
                                Text("Conta conectada", style = MaterialTheme.typography.titleMedium)
                                Text(model.firebaseEmail ?: "Conta do time")
                                TextButton(
                                    onClick = {
                                        model.signOut()
                                        onReturnToLogin()
                                        page = "login"
                                    },
                                    enabled = !model.loading && !model.authBusy,
                                ) { Text("Sair da conta") }
                            }
                        } else if (isGuestSession && localDemo == null) {
                            Panel {
                                Text("Sessão sem login", style = MaterialTheme.typography.titleMedium)
                                Text("Para entrar com a conta do time depois, use o botão abaixo.")
                                PrimaryAction("Ir para o login") {
                                    onReturnToLogin()
                                    page = "login"
                                }
                            }
                        }
                        model.error?.let { Text(it) }
                        if (localDemo != null) {
                            LocalPrivacySection(localDemo)
                            LocalMonitorControls(localDemo, accessStatus, onManageAccess)
                        }
                        if (localDemo == null) Notice(if (realMode) "Modo Dados do aparelho. As leituras são locais e o app atualiza o uso sozinho neste aparelho. Elas não são anexadas automaticamente ao chat."
                            else "Modo Demonstração. Os exemplos fictícios não alteram seus dados nem sua meta pessoal.")
                        Panel {
                            Text("Permissões e preferências", style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = { permissionReturn = page; page = "permission" }) { Text("Gerenciar autorizações →") }
                            Text("Lembretes da meta diária: indisponíveis neste protótipo. Nenhum lembrete diário é agendado.")
                        }
                        Panel {
                            Text("Processamento dos dados", style = MaterialTheme.typography.titleLarge)
                            if (localDemo != null) {
                                Text("O relatório do app escolhido segue para o Mac por conexão local quando você confirma a análise. O histórico guarda o desfecho, se autorizado.")
                                Text("As consultas de Início e Hábitos permanecem no aparelho.")
                            } else {
                                Text("As metas de demonstração duram nesta sessão do aplicativo. Sua meta pessoal fica no armazenamento privado do aparelho, fora do backup. As consultas de uso ficam apenas em memória. O chat conectado envia mensagens e contexto da sessão de foco ao endpoint configurado no build (emulador local ou HTTPS de homologação). Em HTTPS, o token Bearer fica só em memória e nunca no APK. Seu histórico de chat fica em memória no aplicativo.")
                                Text("O monitor sobe ao abrir o app em espera. A validação de distração só começa depois que você define objetivo, tempo e apps em Metas.")
                            }
                        }
                        Panel {
                            Text("Seus dados", style = MaterialTheme.typography.titleLarge)
                            if (localDemo == null) TextButton(onClick = { confirmDelete = true }, enabled = !model.loading) { Text("Excluir histórico de conversas", color = MaterialTheme.colorScheme.error) }
                            TextButton(onClick = { confirmClearUsage = true }) { Text("Limpar dados de uso consultados") }
                            TextButton(onClick = { confirmClearGoal = true }, enabled = !goalBusy && dailyGoal != null) { Text("Excluir meta pessoal") }
                            Text("Status do monitor (detalhes técnicos). Ajuste a validação em Metas.", style = MaterialTheme.typography.bodySmall)
                            FocusPanel()
                            Text("Os dados fictícios do resumo não são um histórico coletado. O relatório real de foco pode ser apagado no painel da sessão após encerrar o monitor.", style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "O FluIA não realiza diagnósticos; sugere possibilidades de melhoria no bem-estar digital.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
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
private fun HabitsScreen(goalMinutes: Int, goalActive: Boolean) {
    var weekly by rememberSaveable { mutableStateOf(false) }
    Heading("Hábitos", if (weekly) "Últimos 7 dias fictícios, incluindo hoje." else "Hoje, de 00h até 21h. Exemplo simulado.")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(!weekly, { weekly = false }, label = { Text("Dia") })
        FilterChip(weekly, { weekly = true }, label = { Text("Semana") })
    }
    // Mesmo estilo do card "Uso de hoje" da inicial.
    val demoTotal = if (weekly) demoWeek.sum() / demoWeek.size else 200
    Panel {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (weekly) "Média diária na semana" else "Uso de hoje",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BadgeLabel(if (goalActive) "Meta diária: ${minutesLabel(goalMinutes)}" else "Meta pausada")
        }
        Text(
            minutesLabel(demoTotal),
            style = MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (!weekly) {
            Text(goalComparison(demoTotal, goalMinutes, goalActive), style = MaterialTheme.typography.bodyMedium)
            val ratio = if (!goalActive || goalMinutes <= 0) 0f else (demoTotal.toFloat() / goalMinutes).coerceAtLeast(0f)
            val within = ratio.coerceIn(0f, 1f)
            val overShare = if (ratio > 1f) ((ratio - 1f) / ratio).coerceIn(0f, 0.4f) else 0f
            val withinShare = if (ratio > 1f) 1f - overShare else within
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.fillMaxWidth().height(10.dp)) {
                    Surface(
                        Modifier.fillMaxSize(),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {}
                    Row(Modifier.fillMaxSize()) {
                        if (withinShare > 0f) {
                            Box(Modifier.fillMaxHeight().weight(withinShare)) {
                                Surface(
                                    Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = CircleShape,
                                ) {}
                            }
                        }
                        if (overShare > 0f) {
                            Box(Modifier.fillMaxHeight().weight(overShare)) {
                                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.secondary) {}
                            }
                        }
                        if (ratio < 1f) {
                            Spacer(Modifier.weight((1f - within).coerceAtLeast(0.001f)))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("0 h", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Meta: ${minutesLabel(goalMinutes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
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
    if (!weekly) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Uso por aplicativo", style = MaterialTheme.typography.titleLarge)
            Text(
                "Toque para detalhar",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Hábitos: um card por app (detalhamento), diferente do Início.
        var detail by remember { mutableStateOf<Pair<String, Int>?>(null) }
        val total = demoApps.sumOf { it.second }
        demoApps.forEach { app ->
            Panel {
                TextButton(
                    onClick = { detail = app },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(app.first.take(2).uppercase(), Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(app.first, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text("${app.second} min")
                    Text("  ›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Panel(tonal = true) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Total detalhado", style = MaterialTheme.typography.titleMedium)
                Text(minutesLabel(total), style = MaterialTheme.typography.titleMedium)
            }
        }
        detail?.let { app ->
            AlertDialog(
                onDismissRequest = { detail = null },
                title = { Text(app.first) },
                text = {
                    Text("${app.second} min neste dia fictício. Não há histórico real de aberturas ou horários neste exemplo.")
                },
                confirmButton = { TextButton(onClick = { detail = null }) { Text("Fechar") } },
            )
        }
    } else {
        Text("Total da semana: ${minutesLabel(demoWeek.sum())}. Valores ilustrativos, sem consulta ao aparelho.")
    }
}

@Composable
private fun LoginScreen(
    model: ChatViewModel,
    isGuestSession: Boolean,
    onGuest: () -> Unit,
    onSignedIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var loginExpanded by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    val scroll = rememberScrollState()
    DisposableEffect(Unit) {
        val previous = view.importantForAutofill
        if (Build.VERSION.SDK_INT >= 26) {
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= 26) view.importantForAutofill = previous
        }
    }
    LaunchedEffect(model.firebaseSignedIn) {
        if (model.firebaseSignedIn) onSignedIn()
    }
    // Ao expandir, o bloco cresce e o logo sobe; enquanto cabe, fica centralizado.
    BoxWithConstraints(modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(scroll)
                .imePadding()
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(88.dp),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("❋", style = MaterialTheme.typography.displaySmall)
                    }
                }
                Text("FluIA", style = MaterialTheme.typography.displayMedium)
                Text(
                    "Mais clareza sobre seus hábitos digitais, no seu ritmo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Spacer(Modifier.height(4.dp))
                if (!model.firebaseAvailable) {
                    Text(
                        "Login com conta indisponível neste build.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    AnimatedVisibility(
                        visible = loginExpanded,
                        enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                email,
                                { email = it.take(200) },
                                enabled = !model.authBusy,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = FluiaTextFieldShape,
                                colors = fluiaOutlinedFieldColors(),
                                placeholder = { Text("seuemail@exemplo.com") },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next,
                                    autoCorrectEnabled = false,
                                ),
                            )
                            OutlinedTextField(
                                password,
                                { password = it.take(200) },
                                enabled = !model.authBusy,
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = FluiaTextFieldShape,
                                colors = fluiaOutlinedFieldColors(),
                                placeholder = { Text("Digite sua senha") },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done,
                                    autoCorrectEnabled = false,
                                ),
                            )
                            // Backlog: recuperação de senha ainda sem fluxo.
                            TextButton(
                                onClick = {},
                                enabled = !model.authBusy,
                                modifier = Modifier.align(Alignment.End),
                            ) {
                                Text("Esqueci minha senha", style = MaterialTheme.typography.labelLarge)
                            }
                            model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    Button(
                        onClick = {
                            if (!loginExpanded) {
                                loginExpanded = true
                            } else {
                                model.signIn(email, password)
                                password = ""
                            }
                        },
                        enabled = !model.authBusy && (!loginExpanded || (email.isNotBlank() && password.isNotBlank())),
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(
                            when {
                                model.authBusy -> "Entrando…"
                                loginExpanded -> "Entrar"
                                else -> "Login"
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Button(
                    onClick = onGuest,
                    enabled = !model.authBusy,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                ) { Text("Continuar sem login", style = MaterialTheme.typography.labelLarge) }
                // Backlog: criação de conta ainda sem fluxo.
                TextButton(onClick = {}, enabled = !model.authBusy) {
                    Text(
                        "Criar conta",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PermissionsSetupScreen(
    accessStatus: UsageAccessStatus,
    settingsError: Boolean,
    notificationsGranted: Boolean,
    showLocalNetwork: Boolean,
    localNetworkGranted: Boolean,
    welcomeCompleted: Boolean,
    remoteAnalysisConsent: Boolean = false,
    signedIn: Boolean = false,
    localDemo: Boolean = false,
    onRemoteAnalysisConsentChange: (Boolean) -> Unit = {},
    onOpenUsageSettings: () -> Unit,
    onRefreshAccess: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestLocalNetwork: () -> Unit,
    onContinue: () -> Unit,
    onBackToMain: () -> Unit,
    compact: Boolean = false,
) {
    if (!compact) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.primary,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(64.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_admin_panel_settings),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Text("Autorizar acessos do FluIA", style = MaterialTheme.typography.headlineLarge)
        Text(
            "O acesso ao uso dos aplicativos é necessário para o app funcionar com dados reais.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        Heading("Autorizações", "Estado atual das permissões usadas pelo FluIA.")
    }
    PermissionStatusCard(
        title = "Estatísticas de uso",
        granted = accessStatus == UsageAccessStatus.GRANTED,
        statusLabel = when (accessStatus) {
            UsageAccessStatus.GRANTED -> "Concedida"
            UsageAccessStatus.DENIED -> "Não concedida"
            UsageAccessStatus.UNAVAILABLE -> "Indisponível"
        },
        description = "Lê o tempo em primeiro plano por aplicativo, sem mensagens, fotos ou senhas. Necessária para Início, Hábitos e o monitor de foco.",
        actionLabel = "Abrir ajustes do Android",
        onAction = onOpenUsageSettings,
    )
    if (accessStatus != UsageAccessStatus.GRANTED) UsageAccessHelp()
    run {
        PermissionStatusCard(
            title = "Notificações",
            granted = notificationsGranted,
            statusLabel = if (notificationsGranted) "Concedida" else "Não concedida",
            description = "Mantém o monitor visível e avisa quando o limite fora do foco é ultrapassado.",
            actionLabel = if (!notificationsGranted && Build.VERSION.SDK_INT >= 33) "Permitir notificações" else null,
            onAction = onRequestNotifications,
        )
    }
    val permissionContext = LocalContext.current
    var settingsMessage by remember { mutableStateOf<String?>(null) }
    TextButton(onClick = {
        if (!openPermissionSettings(permissionContext, notificationSettingsIntents(permissionContext.packageName))) {
            settingsMessage = "Abra Configurações → Apps → FluIA → Notificações."
        }
    }, modifier = Modifier.minTouchHeight()) { Text("Abrir ajustes de notificações") }
    if (!notificationsGranted) {
        Text("Se o pedido não aparecer ou já tiver sido negado, autorize pelos ajustes de notificações. Você também pode continuar sem avisos.",
            style = MaterialTheme.typography.bodySmall)
    }
    settingsMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (showLocalNetwork) {
        PermissionStatusCard(
            title = "Rede local",
            granted = localNetworkGranted,
            statusLabel = if (localNetworkGranted) "Concedida" else "Não concedida",
            description = "Só para desenvolvimento: conversar com o Ollama no computador. Ativada pela área técnica.",
            actionLabel = if (localNetworkGranted) null else "Permitir rede local",
            onAction = onRequestLocalNetwork,
        )
    }
    if (!localDemo) PermissionStatusCard(
        title = "Análise remota",
        granted = remoteAnalysisConsent && signedIn,
        statusLabel = when {
            !signedIn -> "Conta necessária"
            remoteAnalysisConsent -> "Concedida"
            else -> "Não concedida"
        },
        description = if (signedIn) {
            "Envia o perfil e resumos de uso ao servidor para gerar sugestões. Durante uma sessão, o monitor também pode pedir análise em segundo plano e avisar quando a sugestão estiver pronta, conforme suas preferências."
        } else {
            "Disponível após entrar com conta. No modo convidado o perfil e o uso ficam só neste aparelho."
        },
        actionLabel = when {
            !signedIn -> null
            remoteAnalysisConsent -> "Revogar análise remota"
            else -> "Autorizar análise remota"
        },
        onAction = { onRemoteAnalysisConsentChange(!remoteAnalysisConsent) },
    )
    // Uso exige sair do app; o botão só faz sentido enquanto ele ainda não foi concedido.
    if (accessStatus != UsageAccessStatus.GRANTED) {
        TextButton(onClick = onRefreshAccess, modifier = Modifier.minTouchHeight()) {
            Text("Verificar permissões novamente")
        }
    }
    if (settingsError) {
        Text(
            "Não foi possível abrir os ajustes. Procure Acesso ao uso nas configurações do Android.",
            color = MaterialTheme.colorScheme.error,
        )
    }
    // Cada autorização tem sua própria ação. Nunca abrir ajustes e um diálogo runtime juntos.
    if (welcomeCompleted) {
        PrimaryAction(if (compact) "Voltar" else "Voltar ao FluIA", onBackToMain)
    } else {
        Text("Você pode continuar com os acessos escolhidos. Sem acesso ao uso, não haverá estatísticas reais nem monitoramento de foco.",
            style = MaterialTheme.typography.bodySmall)
        PrimaryAction("Continuar", onContinue)
    }

}

@Composable
private fun PermissionStatusCard(
    title: String,
    granted: Boolean,
    statusLabel: String,
    description: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Panel {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Surface(
                shape = CircleShape,
                color = if (granted) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (granted) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    statusLabel,
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Text(description, style = MaterialTheme.typography.bodyMedium)
        if (actionLabel != null) {
            Button(
                onClick = onAction,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) { Text(actionLabel, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
internal fun Heading(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

/** Voltar em círculo com sobretom suave do fundo (telas de introdução). */
@Composable
private fun SoftBackButton(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(48.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val color = LocalContentColor.current
            Canvas(Modifier.size(22.dp)) {
                val u = size.minDimension / 24f
                drawPath(
                    Path().apply {
                        moveTo(15f * u, 6f * u)
                        lineTo(9f * u, 12f * u)
                        lineTo(15f * u, 18f * u)
                    },
                    color = color,
                    style = Stroke(width = 2.2f * u),
                )
            }
        }
    }
}

/** Marca ❋ usada no topo direito das telas de introdução. */
@Composable
private fun FluiaAppMark() {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Text("❋", Modifier.padding(10.dp), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun FluiaWordmark(showDemoMark: Boolean, onOpenDeveloper: () -> Unit) {
    val gate = remember { DeveloperTapGate() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FluiaAppMark()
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

/** Atalho só quando a sugestão aponta para um ajuste configurável já existente no app. */
private fun suggestionAction(suggestion: FluiaSuggestion, openGoals: () -> Unit): (() -> Unit)? =
    when (suggestion.actionTarget) {
        SuggestionActionTarget.GOALS -> openGoals
        SuggestionActionTarget.NOTIFICATION_SETTINGS, null -> null
    }

@Composable
private fun RecommendationsSection(
    recommendations: com.fluia.fluiagent.recommendations.RecommendationsViewModel?,
    profileScope: String?,
    signedIn: Boolean,
    localSuggestion: FluiaSuggestion?,
    onWhyLocal: () -> Unit,
    onTalk: (() -> Unit)?,
    onOpenGoals: () -> Unit,
    onDismissLocal: () -> Unit,
    onSaveDailyGoal: (com.fluia.fluiagent.goals.DailyGoal) -> Unit,
) {
    if (recommendations != null && profileScope != null) {
        LaunchedEffect(profileScope, signedIn, recommendations.consentGranted, recommendations.busy) {
            recommendations.bindScope(profileScope)
            recommendations.maybeAutoRequestInitial(profileScope, signedIn)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sugestão", style = MaterialTheme.typography.titleMedium)
            if (!signedIn) {
                Text(
                    "Sugestões remotas exigem login com conta. No modo convidado o perfil e o uso ficam só neste aparelho.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!recommendations.consentGranted) {
                Text(
                    "Autorize a análise remota em Permissões para receber uma sugestão com base no seu perfil e uso.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = { recommendations.requestInitialIfPossible(profileScope, signedIn) },
                enabled = !recommendations.busy && recommendations.cooldownSeconds == 0 && signedIn && recommendations.consentGranted,
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(when {
                    recommendations.busy -> "Buscando…"
                    recommendations.cooldownSeconds > 0 -> "Pedir sugestão (${recommendations.cooldownSeconds}s)"
                    else -> "Pedir sugestão"
                })
            }
            recommendations.statusMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            recommendations.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            recommendations.suggestions.filter { !it.dismissed }.forEach { remote ->
                AgentSuggestionCard(
                    suggestion = remote,
                    onOpenGoals = onOpenGoals,
                    onDismiss = { recommendations.dismiss(remote.id) },
                    onNotify = { recommendations.runProposedTool(remote) },
                    onAskApply = { recommendations.beginApply(remote) },
                )
            }
            recommendations.pendingApply?.let { pending ->
                AlertDialog(
                    onDismissRequest = { recommendations.cancelApply() },
                    title = { Text("Aplicar sugestão?") },
                    text = {
                        val cfg = pending.applyConfig
                        Text(
                            "Salvar meta diária de ${cfg?.minutes ?: "?"} min" +
                                (cfg?.objective?.let { " — $it" } ?: "") +
                                "? Só grava neste aparelho após você confirmar.",
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { recommendations.confirmApply(onSaveDailyGoal) }) {
                            Text("Confirmar e salvar")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { recommendations.cancelApply() }) { Text("Cancelar") }
                    },
                )
            }
        }
    }
    localSuggestion?.let {
        SuggestionCard(
            it,
            onWhy = onWhyLocal,
            onTalk = onTalk,
            onAction = suggestionAction(it, onOpenGoals),
            onDismiss = onDismissLocal,
        )
    }
}

@Composable
internal fun AgentSuggestionCard(
    suggestion: com.fluia.fluiagent.recommendations.RemoteSuggestion,
    onOpenGoals: () -> Unit,
    onDismiss: () -> Unit,
    onNotify: () -> Unit,
    onAskApply: () -> Unit,
) {
    val context = LocalContext.current
    var showNotificationGuide by remember(suggestion.id) { mutableStateOf(false) }
    var settingsError by remember(suggestion.id) { mutableStateOf<String?>(null) }
    val configuresNotifications = suggestion.configuresNotifications()
    if (showNotificationGuide) {
        AlertDialog(
            onDismissRequest = { showNotificationGuide = false },
            title = { Text("Reduzir interrupções") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("1. Escolha quais apps e contatos precisam continuar chamando sua atenção.")
                    Text("2. Nos ajustes do Android, procure Notificações, escolha um app e revise seus alertas ou categorias. Silencie apenas o que não for essencial.")
                    Text("3. Para períodos de foco, procure Modos, Foco ou Não perturbe e revise as exceções. Os nomes variam conforme o aparelho.")
                    Text("O FluIA não muda as notificações de outros apps automaticamente. Você pode começar definindo sua meta aqui.")
                    settingsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Column {
                    TextButton(onClick = {
                        // O atalho não existe em todas as versões/fabricantes: tenta os ajustes gerais.
                        val action = if (Build.VERSION.SDK_INT >= 33) Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS
                            else Settings.ACTION_SETTINGS
                        val opened = runCatching { context.startActivity(Intent(action)) }.isSuccess ||
                            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }.isSuccess
                        if (!opened) settingsError = "Abra os Ajustes do aparelho e procure Notificações."
                    }) { Text("Abrir ajustes do Android") }
                    TextButton(onClick = { showNotificationGuide = false; onOpenGoals() }) {
                        Text("Definir meta no FluIA")
                    }
                }
            },
            dismissButton = { TextButton(onClick = { showNotificationGuide = false }) { Text("Voltar") } },
        )
    }
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sugestão", style = MaterialTheme.typography.titleMedium)
            Text(suggestion.title, style = MaterialTheme.typography.titleSmall)
            Text(suggestion.body, style = MaterialTheme.typography.bodyLarge)
            if (suggestion.motivo.isNotBlank()) {
                Text(suggestion.motivo, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (suggestion.chunkIds.isNotEmpty()) {
                Text(
                    "Fontes citadas: ${suggestion.chunkIds.joinToString()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (configuresNotifications) {
                    Button(onClick = { showNotificationGuide = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Configurar notificações")
                    }
                }
                if (!configuresNotifications && suggestion.actionTarget == SuggestionActionTarget.GOALS) {
                    Button(onClick = onOpenGoals, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Abrir metas")
                    }
                }
                if (suggestion.applyConfig?.type == "daily_goal") {
                    Button(onClick = onAskApply, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Aplicar meta")
                    }
                }
                if (!configuresNotifications && suggestion.proposedTool?.name == "enviar_notificacao") {
                    Button(onClick = onNotify, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Simular aviso")
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Dispensar")
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(
    suggestion: FluiaSuggestion,
    onWhy: () -> Unit,
    onTalk: (() -> Unit)?,
    onAction: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    // Mock Início: surface-container-low + borda, não o lilás secondaryContainer.
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    LightbulbGlyph(MaterialTheme.colorScheme.secondary)
                    Text("Sugestão opcional", style = MaterialTheme.typography.titleMedium)
                }
                TextButton(
                    onClick = onWhy,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    Text(
                        "Por que essa sugestão?",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textDecoration = TextDecoration.Underline,
                    )
                }
            }
            Text(suggestion.text, style = MaterialTheme.typography.bodyLarge)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onAction != null && !suggestion.actionLabel.isNullOrBlank()) {
                    Button(
                        onClick = onAction,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(suggestion.actionLabel, style = MaterialTheme.typography.labelLarge)
                    }
                } else if (onTalk != null) {
                    Button(
                        onClick = onTalk,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        ChatBubbleGlyph(LocalContentColor.current)
                        Spacer(Modifier.width(8.dp))
                        Text("Conversar sobre isso", style = MaterialTheme.typography.labelLarge)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Agora não", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun LightbulbGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val u = size.minDimension / 24f
        val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round)
        drawPath(
            Path().apply {
                moveTo(12f * u, 3f * u)
                cubicTo(8.2f * u, 3f * u, 5.5f * u, 6.2f * u, 5.5f * u, 10f * u)
                cubicTo(5.5f * u, 12.8f * u, 7.2f * u, 15.1f * u, 9.2f * u, 16.4f * u)
                lineTo(9.2f * u, 18.5f * u)
                lineTo(14.8f * u, 18.5f * u)
                lineTo(14.8f * u, 16.4f * u)
                cubicTo(16.8f * u, 15.1f * u, 18.5f * u, 12.8f * u, 18.5f * u, 10f * u)
                cubicTo(18.5f * u, 6.2f * u, 15.8f * u, 3f * u, 12f * u, 3f * u)
                close()
            },
            color = color,
            style = stroke,
        )
        drawLine(color, Offset(9.5f * u, 21f * u), Offset(14.5f * u, 21f * u), 1.8f * u, StrokeCap.Round)
        drawLine(color, Offset(10.5f * u, 19.2f * u), Offset(10.5f * u, 21f * u), 1.8f * u, StrokeCap.Round)
        drawLine(color, Offset(13.5f * u, 19.2f * u), Offset(13.5f * u, 21f * u), 1.8f * u, StrokeCap.Round)
    }
}

@Composable
private fun ChatBubbleGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(18.dp)) {
        val u = size.minDimension / 24f
        val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(3f * u, 4f * u),
            size = Size(18f * u, 12f * u),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * u, 3f * u),
            style = stroke,
        )
        drawPath(
            Path().apply {
                moveTo(7f * u, 16f * u)
                lineTo(5f * u, 20f * u)
                lineTo(11f * u, 16f * u)
            },
            color = color,
            style = stroke,
        )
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
