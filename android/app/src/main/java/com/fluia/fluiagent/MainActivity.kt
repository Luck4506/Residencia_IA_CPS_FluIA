package com.fluia.fluiagent

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.widget.Toast
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import com.fluia.fluiagent.chat.ChatViewModel
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.localdemo.LocalDemoViewModel
import com.fluia.fluiagent.localdemo.monitor.LocalMonitor
import com.fluia.fluiagent.focus.FocusMonitorBootstrap
import com.fluia.fluiagent.focus.FocusStore
import com.fluia.fluiagent.focus.focusChatContext
import com.fluia.fluiagent.ui.FluiaApp
import com.fluia.fluiagent.ui.AgentToolsScreen
import com.fluia.fluiagent.tools.ToolsViewModel
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import com.fluia.fluiagent.goals.DailyGoalViewModel
import com.fluia.fluiagent.recommendations.RecommendationsViewModel
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Switch
import com.fluia.fluiagent.ui.AuthAccessPanel
import com.fluia.fluiagent.ui.FocusPanel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fluia.fluiagent.ui.SessionEntryStore
import com.fluia.fluiagent.ui.WelcomeStore
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.fluia.fluiagent.ui.theme.MyApplicationTheme
import com.fluia.fluiagent.ui.UsageHomeScreen
import com.fluia.fluiagent.usage.AndroidUsageRepository
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus
import com.fluia.fluiagent.usage.UsagePeriodPreset
import com.fluia.fluiagent.usage.UsageViewModel

/** Coordena o ciclo de vida e a navegação para as configurações do sistema. */
class MainActivity : ComponentActivity() {
    private lateinit var accessChecker: UsageAccessChecker
    private lateinit var usageViewModel: UsageViewModel

    // O Compose redesenha a tela quando esses estados mudam. Não salvamos uma
    // autorização antiga: ela sempre é consultada novamente ao retomar o app.
    private var accessStatus by mutableStateOf(UsageAccessStatus.UNAVAILABLE)
    private var settingsError by mutableStateOf(false)
    private var resumeTick by mutableIntStateOf(0)
    private var suggestionId by mutableStateOf<String?>(null)
    private var suggestionScope by mutableStateOf<String?>(null)

    private fun readSuggestionIntent(value: Intent) {
        suggestionId = value.getStringExtra(com.fluia.fluiagent.recommendations.BackgroundSessionAnalysis.EXTRA_SUGGESTION)
        suggestionScope = value.getStringExtra(com.fluia.fluiagent.recommendations.BackgroundSessionAnalysis.EXTRA_SCOPE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readSuggestionIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readSuggestionIntent(intent)
        accessChecker = UsageAccessChecker(this)
        // A fábrica injeta o repositório real. O ViewModelProvider reutiliza o
        // mesmo ViewModel após rotação, sem iniciar uma nova consulta automaticamente.
        usageViewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == UsageViewModel::class.java)
                @Suppress("UNCHECKED_CAST")
                return UsageViewModel(AndroidUsageRepository(applicationContext)) as T
            }
        })[UsageViewModel::class.java]
        refreshAccess()
        val appContext = applicationContext
        val localDemo = if (BuildConfig.LOCAL_DEMO) {
            ViewModelProvider(this)[LocalDemoViewModel::class.java]
        } else null
        val toolsViewModel = ViewModelProvider(this)[ToolsViewModel::class.java]
        val dailyGoalModel = ViewModelProvider(this)[DailyGoalViewModel::class.java]
        val chatViewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == ChatViewModel::class.java)
                @Suppress("UNCHECKED_CAST")
                return ChatViewModel(focusContextProvider = {
                    focusChatContext(FocusStore.get(appContext).state.value, System.currentTimeMillis(),
                        UsageAccessChecker(appContext).checkAccess() == UsageAccessStatus.GRANTED)
                }) as T
            }
        })[ChatViewModel::class.java]
        val recommendationsModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == RecommendationsViewModel::class.java)
                @Suppress("UNCHECKED_CAST")
                return RecommendationsViewModel(
                    application = application,
                    tokenProvider = { chatViewModel.recommendationsBearer() },
                    identityScope = { chatViewModel.firebaseUid?.takeIf { chatViewModel.firebaseSignedIn }?.let { "account:$it" } },
                ) as T
            }
        })[RecommendationsViewModel::class.java]
        // Sem scrim: a barra do app desenha o fundo até a borda e os ícones do Android ficam sobre ela.
        enableEdgeToEdge(
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        setContent {
            MyApplicationTheme {
                // A demonstração não consulta estatísticas. A área técnica existente
                // continua separada e exige uma consulta explícita.
                LaunchedEffect(resumeTick) {
                    chatViewModel.refreshDeveloperRole()
                    if (localDemo == null) FocusMonitorBootstrap.startOnAppOpen(this@MainActivity)
                    else if (accessStatus != UsageAccessStatus.GRANTED) {
                        LocalAdvice.dismissAndroidAdvice(this@MainActivity)
                        LocalMonitor.stop(this@MainActivity, "Acesso ao uso indisponível. Autorize e inicie novamente.")
                    }
                }
                val screenState = rememberSaveableStateHolder()
                var showUsage by rememberSaveable { mutableStateOf(false) }
                var showTools by rememberSaveable { mutableStateOf(false) }
                var askLocalNetwork by rememberSaveable { mutableStateOf(false) }
                var realMode by rememberSaveable { mutableStateOf(true) }
                val initialSession = remember {
                    if (localDemo != null) true to true
                    else SessionEntryStore.reconcileOnStart(this@MainActivity, chatViewModel.firebaseSignedIn)
                }
                var welcomeCompleted by remember {
                    mutableStateOf(
                        localDemo != null || WelcomeStore.isCompleted(
                            this@MainActivity,
                            chatViewModel.firebaseSignedIn,
                            chatViewModel.firebaseUid,
                        ),
                    )
                }
                var sessionEntered by remember { mutableStateOf(initialSession.first) }
                var guestSession by remember { mutableStateOf(initialSession.second) }
                LaunchedEffect(suggestionId) {
                    if (suggestionId != null) {
                        showUsage = false
                        showTools = false
                        realMode = true
                    }
                }
                val focusState by FocusStore.get(appContext).state.collectAsState()
                LaunchedEffect(chatViewModel.firebaseSignedIn) {
                    if (chatViewModel.firebaseSignedIn) {
                        SessionEntryStore.enterWithAccount(this@MainActivity)
                        sessionEntered = true
                        guestSession = false
                    } else if (sessionEntered && !guestSession) {
                        SessionEntryStore.clear(this@MainActivity)
                        sessionEntered = false
                    }
                }
                fun setRealMode(real: Boolean) {
                    if (realMode == real) return
                    realMode = real
                    usageViewModel.clearUsage()
                    usageViewModel.selectPreset(UsagePeriodPreset.TODAY)
                }
                fun debugRequestSessionAnalysis() {
                    val context = focusChatContext(
                        FocusStore.get(appContext).state.value,
                        System.currentTimeMillis(),
                        UsageAccessChecker(appContext).checkAccess() == UsageAccessStatus.GRANTED,
                    )
                    recommendationsModel.requestSession(
                        focusContextJson = context,
                        signedIn = chatViewModel.firebaseSignedIn,
                        focusSessionId = null,
                        userVisibleDiagnostics = true,
                    )
                }
                BackHandler(enabled = showUsage) { showUsage = false }
                // O inset inferior não entra no padding do conteúdo: a NavigationBar
                // o ocupa, e o fundo dela chega até os botões do Android. Reservar
                // esse espaço aqui deixava uma faixa vazia entre as duas barras.
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ) { innerPadding ->
                    // onResume atualiza a autorização ao voltar das configurações.
                    // A permissão não inicia consultas ao abrir a demonstração.
                    if (!showUsage) {
                        screenState.SaveableStateProvider("fluia") {
                            FluiaApp(
                                model = chatViewModel,
                                onOpenUsage = { showUsage = true },
                                modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
                                usageState = usageViewModel.state,
                                accessStatus = accessStatus,
                                settingsError = settingsError,
                                onManageAccess = ::openUsageSettings,
                                onRefreshAccess = ::refreshAccess,
                                onQueryUsage = usageViewModel::querySelectedPeriod,
                                onSelectPeriod = usageViewModel::selectPreset,
                                onClearUsage = usageViewModel::clearUsage,
                                refreshProgress = usageViewModel.refreshProgress,
                                onRefreshUsageNow = usageViewModel::refreshNow,
                                onBootstrapUsage = {
                                    if (accessStatus == UsageAccessStatus.GRANTED && realMode) {
                                        usageViewModel.bootstrapIfNeeded()
                                    } else {
                                        usageViewModel.stopAutoRefresh()
                                    }
                                },
                                dailyGoal = dailyGoalModel.goal,
                                goalBusy = dailyGoalModel.busy,
                                goalError = dailyGoalModel.error,
                                onSaveDailyGoal = dailyGoalModel::save,
                                onDeleteDailyGoal = dailyGoalModel::delete,
                                initialPage = if (welcomeCompleted) "main" else "welcome",
                                realMode = realMode,
                                welcomeCompleted = welcomeCompleted,
                                onWelcomeCompleted = {
                                    WelcomeStore.complete(this@MainActivity)
                                    welcomeCompleted = true
                                },
                                resumeTick = resumeTick,
                                requestedSuggestionId = suggestionId,
                                requestedSuggestionScope = suggestionScope,
                                onSuggestionOpened = {
                                    suggestionId = null
                                    suggestionScope = null
                                    intent.removeExtra(com.fluia.fluiagent.recommendations.BackgroundSessionAnalysis.EXTRA_SUGGESTION)
                                    intent.removeExtra(com.fluia.fluiagent.recommendations.BackgroundSessionAnalysis.EXTRA_SCOPE)
                                },
                                sessionEntered = sessionEntered,
                                isGuestSession = guestSession,
                                onEnterAsGuest = {
                                    SessionEntryStore.enterAsGuest(this@MainActivity)
                                    sessionEntered = true
                                    guestSession = true
                                },
                                onEnterWithAccount = {
                                    SessionEntryStore.enterWithAccount(this@MainActivity)
                                    sessionEntered = true
                                    guestSession = false
                                },
                                onReturnToLogin = {
                                    SessionEntryStore.clear(this@MainActivity)
                                    sessionEntered = false
                                    guestSession = false
                                },
                                askLocalNetwork = askLocalNetwork,
                                recommendations = recommendationsModel.takeIf { localDemo == null },
                                localDemo = localDemo,
                            )
                        }
                    } else Column(
                        Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        // Voltar à direita: o 7º toque em FluIA não acerta o botão por engano.
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text("Área técnica", style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { showUsage = false }) { Text("Voltar ao FluIA") }
                        }
                        Text(if (realMode) "Dados do aparelho" else "Demonstração", style = MaterialTheme.typography.titleSmall)
                        if (localDemo == null) {
                            Row {
                                TextButton(onClick = { setRealMode(false) }) { Text(if (!realMode) "✓ Demonstração" else "Demonstração") }
                                TextButton(onClick = { setRealMode(true) }) { Text(if (realMode) "✓ Dados do aparelho" else "Dados do aparelho") }
                            }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text("Pedir rede local no onboarding", Modifier.weight(1f))
                                Switch(checked = askLocalNetwork, onCheckedChange = { askLocalNetwork = it })
                            }
                            Text(
                                "Chat HTTPS: o uso normal autentica com login Firebase na tela inicial. " +
                                    "O token compartilhado abaixo é só fallback de homologação/diagnóstico " +
                                    "(em memória nesta sessão; não vai no APK nem substitui contas individuais).",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            AuthAccessPanel(chatViewModel)
                            if (chatViewModel.developerRole && chatViewModel.firebaseSignedIn) {
                                Row {
                                    Text("Chat experimental de desenvolvedores", Modifier.weight(1f))
                                    Switch(checked = chatViewModel.developerChatEnabled,
                                        onCheckedChange = chatViewModel::updateDeveloperChatEnabled)
                                }
                            }
                        }
                        FocusPanel()
                        if (localDemo == null) {
                            Text(
                                "Debug: análise de sessão (usuário só recebe isso via monitor ao cruzar o limite).",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(
                                onClick = ::debugRequestSessionAnalysis,
                                enabled = !recommendationsModel.busy &&
                                    recommendationsModel.consentGranted &&
                                    chatViewModel.firebaseSignedIn,
                            ) {
                                Text(
                                    if (recommendationsModel.busy) "Analisando sessão…"
                                    else "Debug: analisar sessão agora",
                                )
                            }
                            recommendationsModel.statusMessage?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                            recommendationsModel.error?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        TextButton(onClick = { showTools = !showTools }) {
                            Text(if (showTools) "Ver estatísticas de uso" else "Abrir ferramentas do agente")
                        }
                        if (showTools) {
                            AgentToolsScreen(toolsViewModel, Modifier.weight(1f))
                        } else if (accessStatus == UsageAccessStatus.GRANTED) {
                            UsageHomeScreen(
                                state = usageViewModel.state,
                                onQuery = usageViewModel::querySelectedPeriod,
                                onSelectPeriod = usageViewModel::selectPreset,
                                onCopyJson = ::copyUsageJson,
                                settingsError = settingsError,
                                onManageAccess = ::openUsageSettings,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            UsageAccessScreen(
                                status = accessStatus,
                                settingsError = settingsError,
                                onOpenSettings = ::openUsageSettings,
                                onRefresh = ::refreshAccess,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Também cobre recusa, concessão ou revogação enquanto o app estava fora
        // de foco. Não usamos o retorno da tela de configurações como autorização.
        refreshAccess()
        resumeTick++
    }

    private fun refreshAccess() {
        accessStatus = accessChecker.checkAccess()
        if (accessStatus != UsageAccessStatus.GRANTED) usageViewModel.clearUsage()
    }

    private fun openUsageSettings() {
        settingsError = false
        // Abre a lista geral de acesso ao uso (sem deep link package:, que aciona UsageAccessDetails/ECM no One UI).
        settingsError = !com.fluia.fluiagent.ui.openPermissionSettings(
            this, com.fluia.fluiagent.ui.usageSettingsIntents(),
        )
    }

    /** Copia somente por ação explícita, sem enviar o relatório a outro serviço. */
    private fun copyUsageJson(json: String) {
        refreshAccess()
        if (accessStatus != UsageAccessStatus.GRANTED) return
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("FluIA JSON", json)
        // Chave compatível com versões antigas; Android recente oculta a prévia sensível.
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, R.string.usage_json_copied, Toast.LENGTH_SHORT).show()
    }
}

/** Tela sem chamadas ao Android: recebe estado e ações, permitindo usar Preview. */
@Composable
fun UsageAccessScreen(
    status: UsageAccessStatus,
    settingsError: Boolean,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // A rolagem mantém as ações acessíveis com fonte ampliada ou tela pequena.
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.usage_access_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.usage_access_description))
        Text(stringResource(R.string.usage_access_stage))

        val statusText = when (status) {
            UsageAccessStatus.GRANTED -> R.string.usage_access_granted
            UsageAccessStatus.DENIED -> R.string.usage_access_denied
            UsageAccessStatus.UNAVAILABLE -> R.string.usage_access_unavailable
        }
        // Texto explícito comunica o estado sem depender apenas de uma cor.
        Text(stringResource(statusText), style = MaterialTheme.typography.titleMedium)
        Button(onClick = onOpenSettings) {
            Text(stringResource(
                if (status == UsageAccessStatus.GRANTED) R.string.usage_access_manage
                else R.string.usage_access_allow,
            ))
        }
        Text(stringResource(R.string.usage_access_instructions))
        if (settingsError) {
            Text(stringResource(R.string.usage_access_settings_error), color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = onRefresh) {
            Text(stringResource(R.string.usage_access_retry))
        }
        if (status != UsageAccessStatus.GRANTED) {
            com.fluia.fluiagent.ui.UsageAccessHelp()
        }
    }
}

/** Prévia visual sem aparelho, autorização ou consulta a dados reais. */
@Preview(showBackground = true)
@Composable
fun UsageAccessPreview() {
    MyApplicationTheme {
        UsageAccessScreen(UsageAccessStatus.DENIED, false, {}, {})
    }
}
