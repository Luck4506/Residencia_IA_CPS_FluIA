# Distribuição interna — GitHub → Firebase

Destino: fork `nkborba/Residencia_IA_CPS_FluIA`, branch `androidAPI`, projeto
`fluia-aaac3`, app `com.fluia.fluiagent`, alias de grupo **equipe**. O nome visível
do grupo pode diferir do alias: conferir no Firebase App Distribution.

## Fluxo preparado

`.github/workflows/android-distribution.yml` executa em pushes que alteram Android
ou o próprio workflow. Também oferece disparo manual, com envio desmarcado por
padrão. Só roda no fork/branch definidos; não roda em PR de terceiros nem publica
pelo upstream. Testes JVM + lint precisam passar antes do APK e da distribuição.
Não há emulador, teste instrumentado ou avaliação real de LLM nesse workflow.

- JDK 25, SDK `platforms;android-37.0`, Command-line Tools 24.0, Build Tools 36.0.0, Gradle do repositório.
- Firebase CLI 15.37.0, Node 22. Atualizações de ferramentas são mudanças revisáveis.
- Variante debug para homologação, endpoint HTTPS Railway e Firebase Auth.
  Login Firebase é o caminho normal no app. O token compartilhado (`FLUIA_CHAT_TOKEN`)
  permanece só na área técnica (tela secreta), em memória, como fallback de
  homologação — ver seção “Autenticação do chat HTTPS” no README da raiz.
- Mesma chave debug do APK atualmente instalado, conferida pelo SHA-256 do
  certificado. Não gerar chave aleatória no runner: isso impediria atualizações.
- Version code `10000 + github.run_number`, nome `1.1-ci.<run_number>`.
  Retentativa do mesmo run conserva o código; novo run incrementa. Não reiniciar
  numeração/excluir e recriar esse workflow sem preservar códigos crescentes.
- APK e notas ficam como artefatos do GitHub por 7 dias. O Firebase recebe o grupo
  `equipe`, não uma lista fixa de e-mails. Adicionar pessoas no grupo não altera código.
- Instalação no telefone continua manual. App Distribution não cria conta no
  Firebase Authentication nem concede a claim `developer`.

## Configuração inicial

### 1. GitHub (no computador com este checkout)

Login independente do Enterprise:

```sh
gh auth login --hostname github.com --web
python3 scripts/configure_distribution_github.py --apply
```

O script envia por stdin, sem imprimir conteúdo, os secrets
`FLUIA_GOOGLE_SERVICES_JSON` e `FLUIA_DEBUG_KEYSTORE_BASE64`. Usa o JSON local
ignorado pelo Git e a chave `~/.android/debug.keystore`. Não envia Gemini key,
token de chat ou credenciais administrativas Google. A chave é exclusivamente a
assinatura debug já usada nesta homologação; para produção, preparar assinatura
própria e plano de transição.

Também cadastra as variáveis `FLUIA_FIREBASE_APP_ID`, `FLUIA_CHAT_URL`,
`FLUIA_SIGNING_SHA256`, `FLUIA_WIF_PROVIDER`, `FLUIA_FIREBASE_SERVICE_ACCOUNT`,
`FLUIA_ANDROID_CI_ENABLED=true` e `FLUIA_AUTO_DISTRIBUTE=false`. Reexecutar esse
script desliga envio automático para permitir nova homologação consciente.

## Estado validado (02/12/2026)

- Build push `46957527472` (SHA `b8e42d2`): verde.
- Primeira distribuição manual `46958921874` (`distribute=true`): verde.
  Release `1.1-ci.5` (versionCode 10005) enviada ao grupo `equipe`.
  Console: https://console.firebase.google.com/project/fluia-aaac3/appdistribution/app/android:com.fluia.fluiagent/releases/1n746bcjamvfg
- `FLUIA_AUTO_DISTRIBUTE=true` no fork após essa validação.
- Convite não instala sozinho; Authentication e App Distribution continuam cadastros separados.

### 2. Google (uma vez no Cloud Shell)

Usar conta administradora do projeto, sem baixar chave de service account:

```sh
git clone --branch androidAPI --single-branch \
  https://github.com/nkborba/Residencia_IA_CPS_FluIA.git fluia-distribution-setup
cd fluia-distribution-setup
bash scripts/configure_distribution_google.sh --apply
```

O script habilita APIs de IAM/STS/App Distribution, cria a conta
`fluia-distribution@fluia-aaac3.iam.gserviceaccount.com` com papel
`roles/firebaseappdistro.admin` e a federação OIDC. A confiança exige IDs numéricos
do fork e dono, branch `androidAPI` e caminho exato deste workflow. Não concede
administração de usuários, Firebase Auth ou Railway. Não cria chave privada.

### 3. Primeira execução

O workflow precisa estar registrado no GitHub; para o botão Run workflow, manter
o mesmo arquivo de workflow também na branch padrão `main` do fork. Somente esse
arquivo: não mesclar o produto inteiro na main. A execução deve selecionar
`androidAPI`; `main` não passa no guard do job e não recebe credenciais Google.

1. Actions → Android Firebase distribution → Run workflow → branch `androidAPI`.
2. Primeiro executar sem `distribute`: conferir testes, lint, APK e assinatura.
3. Executar com `distribute=true`; confirmar a versão no App Distribution e
   instalar pelo convite com pelo menos um integrante.
4. Para automatizar os próximos pushes:

```sh
GH_HOST=github.com gh variable set FLUIA_AUTO_DISTRIBUTE \
  --repo nkborba/Residencia_IA_CPS_FluIA --body true
```

Adicionar pessoas depois em App Distribution → Testers & Groups → equipe. Acesso
às versões segue o grupo; autenticação dentro do app continua independente.
Se a sincronização do fork usar GITHUB_TOKEN, um push feito por ela não dispara
outro workflow. Nesse caso, disparar este workflow explicitamente após sincronizar;
não presumir que o agendamento antigo já cobre distribuição.

## Limitações e manutenção

- Workflow e OIDC/Firebase já tiveram uma execução remota aprovada (ver acima).
- O build/distribuição não significam teste funcional completo no aparelho.
- Para atualizar pelo Android Studio depois de instalar um build CI, usar a mesma
  assinatura e `-PfluiaVersionCode=<código igual ou maior ao instalado>`; o padrão
  local 2 é inferior ao da CI. Não pedir desinstalação que apague dados sem necessidade.
- Pausar distribuição automática: variável `FLUIA_AUTO_DISTRIBUTE=false`.
- Chave de assinatura e JSON não entram no Git nem nos artefatos de distribuição.
  O JSON cliente Firebase é compilado no APK por design; credenciais administrativas não.

Fontes:
- https://firebase.google.com/docs/app-distribution/android/distribute-cli?apptype=apk
- https://firebase.google.com/docs/app-distribution/add-remove-testers?platform=android
- https://github.com/google-github-actions/auth


## Incidente de permissões e resolução Gradle — 09/12/2026

### Permissões / instalação

Relato: tester em **1.1-ci.19 (10019)**, instalação pelo Firebase ainda não confirmada.
A imagem mostra “Controlled by Restricted Setting” no acesso ao uso. A instalação
já ocorreu; não há mensagem de incompatibilidade de APK ou assinatura nas imagens.
A build/distribuição [ci.19](https://github.com/nkborba/Residencia_IA_CPS_FluIA/actions/runs/48353659038)
passou, inclusive a conferência de assinatura. O commit `026b804` não mudou manifest,
SDK alvo ou assinatura. Ainda faltam modelo, versão Android e confirmação do caminho
de instalação para explicar por que só essa atualização foi restringida.

O acesso ao uso é especial, separado da lista comum de permissões. Notificações
negadas nessa lista não provam que o manifest deixou de declarar acesso ao uso.
O Android pode restringir acessos conforme a instalação. O app não concede nem
remove essa proteção por conta própria. Orientação oficial:
https://support.google.com/android/answer/12623953?hl=pt-BR.

Se o tester reconhecer a versão da equipe e decidir autorizar: Configurações →
Apps → FluIA → Informações do app → menu ⋮ → Permitir configurações restritas;
depois voltar a Acesso especial → Acesso ao uso e habilitar FluIA. Nomes/opções
variam por fabricante e política do aparelho. Não é necessário desinstalar/apagar
os dados nem desligar o Play Protect para executar esse procedimento.

Correção no aplicativo: cada acesso tem sua própria ação, “Continuar” não dispara
ajustes externos e diálogos runtime simultaneamente. Há ajuda contextual para
restrição e atalho aos detalhes do app (`Informações do app`) tanto no onboarding
quanto nas telas principais (`Início`, `Hábitos`, `Metas` e tela de acesso), cobrindo
também testers que já haviam concluído o onboarding antes de atualizar. Notificações
usam `NotificationManagerCompat.areNotificationsEnabled()`, têm atalho permanente aos
ajustes quando o prompt não aparece após recusa, e o estado é reconsultado na volta.
Também é possível continuar sem permissões; isso não cria estatísticas fictícias.

Hipóteses técnicas para a restrição ter surgido apenas nessa atualização no aparelho:
no Android 13+ (ampliado em Android 14/15 e skins OEM), o sistema aplica
`OP_ACCESS_RESTRICTED_SETTINGS` a `PACKAGE_USAGE_STATS` quando a instalação é
classificada como arquivo baixado/local (`PACKAGE_SOURCE_DOWNLOADED_FILE` /
`PACKAGE_SOURCE_LOCAL_FILE` — por exemplo, abrir o link do e-mail do Firebase no
navegador em vez do app Firebase App Tester, reinstalar após desinstalação ou
atualização de política do Play Protect/sistema operacional). Sem modelo, versão do
Android e confirmação exata do instalador usado, essas causas permanecem hipóteses.

### Build

A [ci.20](https://github.com/nkborba/Residencia_IA_CPS_FluIA/actions/runs/48428746512)
falhou antes de compilar, resolvendo o marker do plugin Compose `2.2.10`; nenhum
APK dessa execução foi distribuído. Com `--info` ativado, a
[ci.22](https://github.com/nkborba/Residencia_IA_CPS_FluIA/actions/runs/48452541141)
revelou a causa HTTP exata: `HTTP 429` em `repo.maven.apache.org` a partir de IPs
compartilhados dos runners do GitHub Actions (`us-east-1`). Quando o IP da VM sofre
rate-limit por minutos, mesmo a nova tentativa local no mesmo runner volta a receber 429.

Mitigação definitiva:
1. Resolução explícita do módulo `org.jetbrains.kotlin:compose-compiler-gradle-plugin` mantendo Kotlin `2.2.10`.
2. Espelho oficial Google do Maven Central (`https://maven-central.storage-download.googleapis.com/maven2/`) antes de `mavenCentral()` em `settings.gradle.kts` (tanto em `pluginManagement` quanto em `dependencyResolutionManagement`), eliminando o bloqueio `HTTP 429` de `repo.maven.apache.org`.
3. Cache de módulos públicos do Gradle (`actions/cache@v4` em `~/.gradle/wrapper` e `~/.gradle/caches/modules-2/files-2.1`, sem incluir segredos ou keystore) no workflow.
4. `scripts/gradle_ci.sh` com `--stacktrace --info`, preservação de logs por sete dias em caso de falha e uma repetição apenas para erro de rede/resolução.

Referências: https://plugins.gradle.org/plugin/org.jetbrains.kotlin.plugin.compose/2.2.10
 e https://docs.gradle.org/current/userguide/plugins_intermediate.html#sec:plugin_resolution_rules.

### Verificação executada e pendências manuais

Verificação local concluída em 09/12/2026:
- `python3 scripts/test_gradle_ci.py`: 4 testes aprovados (retry único apenas em falha de resolução/rede).
- `chat_service/.venv/bin/python -B -m unittest discover -s chat_service`: 94 testes aprovados.
- `./gradlew :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug :app:assembleDebug --offline --no-configuration-cache -PfluiaChatUrl=https://residenciaiacpsfluia-production.up.railway.app/chat`: 107 testes JVM aprovados (incluindo `StartupSessionReconciliationTest`), `PermissionsSetupTest` (4 cenários) compilado, lint sem erros e APK debug gerado.

### Correção complementar (`1.1-ci.23` e `1.1-ci.24`) — abertura pós-instalação, Auto Backup e remoção da regressão de deep link em `1.1-ci.21`

Na homologação da `1.1-ci.21` via Firebase App Tester em Samsung One UI 7 (Android 15):
1. **Numeração `19 → 21`:** o sufixo segue `github.run_number`; a `ci.20` falhou no Gradle antes de gerar APK e portanto nunca entrou no Firebase.
2. **Regressão entre `1.1-ci.19` e `1.1-ci.21` no Samsung One UI 7 (encontrada e removida):**
   - Até a `1.1-ci.19` (`026b804`), todos os botões de acesso ao uso chamavam `Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)` **sem URI `package:`** (contrato oficial do SDK: `Input: Nothing`). No Samsung One UI 7, essa intent abre `Settings$UsageAccessSettingsActivity` — a lista nativa `Acesso especial → Acesso aos dados de uso`, que possui chave liga/desliga direta na linha de cada app.
   - No commit `cc6209fa` (`1.1-ci.21`), `usageSettingsIntents` passou a tentar primeiro `Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))`. Esse esquema `package:` casa com uma **segunda Activity interna** do Android (`Settings$AppUsageAccessSettingsActivity`), desviando da lista nativa da Samsung para o fragmento individual do AOSP (`UsageAccessDetails`), onde `checkEcmRestrictionAndSetDisabled(OPSTR_GET_USAGE_STATS)` trava a chave com *“Controlado pelas configurações restritas / Acesso negado ao app”*.
   - **Remoção da regressão:** `usageSettingsIntents()` voltou a emitir exclusivamente `Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)` sem URI `package:`, coberto por teste unitário JVM (`PermissionSettingsTest`) e instrumentado (`PermissionsSetupTest`).
   - **Diferença para o relato anterior na `1.1-ci.19`:** entre `ci.7` (`02/12`) e `ci.19` (`09/12`), `git diff` comprova zero alterações em `AndroidManifest.xml`, `build.gradle.kts`, `targetSdk`, dependências ou assinatura. Em aparelhos Android 15 Stock (Pixel/Motorola, mensagens em inglês *“Controlled by Restricted Setting”*), mesmo tocar no app na lista geral abre `UsageAccessDetails`, que no Android 15 aplica *Enhanced Confirmation Mode* a instalações novas/reinstaladas fora da Play Store; para esses aparelhos permanece disponível o guia opcional `UsageAccessHelp()` (`Informações do app → ⋮ → Permitir configurações restritas`).
3. **Abertura direta na conversa de perfil em vez do Login (`1.1-ci.23`):** `AndroidManifest.xml` permitia Auto Backup padrão sobre `shared_prefs` (`fluia-session-entry.xml` e `fluia-welcome.xml`), enquanto `noBackupFilesDir` (perfil JSON) e a chave Keystore do Firebase Auth não são restaurados em reinstalações. Com `mode="account"` ou `"guest"` e `completed=true` restaurados da nuvem sem sessão Firebase ativa nem perfil local, o app pulava `LoginScreen` e `PermissionsSetupScreen` e caía direto nos balões de conversa de `ProfileOnboardingScreen`. Além disso, **Sair da conta** em Privacidade não limpava `SessionEntryStore`.
4. **Correção aplicada na sessão:** `SessionEntryStore` e `WelcomeStore` agora persistem em `noBackupFilesDir`, reconciliam `MODE_ACCOUNT` contra `firebaseSignedIn`, ignoram/limpam `SharedPreferences` legadas sem evidência local em `noBackupFilesDir`, limpam a sessão ao sair da conta e `backup_rules.xml` / `data_extraction_rules.xml` excluem `sharedpref` do backup em nuvem e transferência.

Nenhum emulador/aparelho estava conectado (`adb devices` vazio); a execução de
`connectedDebugAndroidTest` e a validação da restrição do fabricante continuam
pendentes em dispositivo físico (incluindo notificações concedidas, negadas e
desativadas pelos ajustes, além do retorno ao app).
