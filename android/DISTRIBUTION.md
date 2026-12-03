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
