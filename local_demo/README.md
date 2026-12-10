# FluIA Android local no Mac Mini

A variante de teste usa as telas da `androidAPI` e instala o pacote separado `com.fluia.fluiagent.local`. Ela abre no cadastro, sem Firebase nem login. O transporte usa ADB reverse, um servidor Python em `127.0.0.1:8766` e uma chave de pareamento de uso local. O serviço de homologação usa seus próprios endpoints e a autenticação habitual.

## Preparar e abrir

Execute a partir da cópia isolada `FluIA-Integracao-Local`, na branch `trabalho/fluia-local-monitor`. Use o SDK Android já instalado, o JDK 25 e o cache local de embeddings `sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2`. O ambiente Python do Analista já preparado no Mac tem as dependências das duas RAGs.

```sh
cd ~/dev/FluIA-Integracao-Local
git branch --show-current
export FLUIA_PYTHON=/Users/lucasgoncalves/dev/FluIA-Analista/.venv/bin/python
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
export HF_HUB_OFFLINE=1 HF_HUB_DISABLE_TELEMETRY=1 TRANSFORMERS_OFFLINE=1
export ANONYMIZED_TELEMETRY=False
"$FLUIA_PYTHON" -B chat_service/prepare_rag.py
(cd android && ./gradlew --offline -PfluiaLocalDemo=true :app:assembleDebug :app:testDebugUnitTest)
```

Em um terminal separado, use o Ollama local com os pesos de `qwen2.5:3b` já instalados. O comando abaixo usa uma cópia dos pesos do ambiente preparado no Mac e inicia o serviço apenas em loopback. Deixe esse terminal aberto.

```sh
fluia_ambiente=/Users/lucasgoncalves/dev/FluIA-Analista/.runtime
fluia_ollama_tmp="$(mktemp -d)"
cp -cR "$fluia_ambiente/modelos-ollama" "$fluia_ollama_tmp/pesos"
OLLAMA_HOST=127.0.0.1:11434 OLLAMA_MODELS="$fluia_ollama_tmp/pesos" \
OLLAMA_NO_CLOUD=1 OLLAMA_NOPRUNE=1 \
"$fluia_ambiente/Ollama.app/Contents/Resources/ollama" serve
```

No terminal da cópia, crie o diretório de estado e inicie o backend. Guarde o caminho impresso se quiser reler o histórico em outra execução. Execute o comando com o mesmo diretório para retomar o estado.

```sh
export FLUIA_DEMO_ESTADO="$(mktemp -d)/dados"
printf '%s\n' "$FLUIA_DEMO_ESTADO"
OLLAMA_MODEL=qwen2.5:3b \
"$FLUIA_PYTHON" -B -m local_demo.server --estado "$FLUIA_DEMO_ESTADO" &
fluia_backend_pid=$!
```

Com o emulador ou aparelho de teste conectado, instale o APK e pareie essa instalação. Se houver mais de um dispositivo, selecione o ID mostrado por `adb devices -l` com `ANDROID_SERIAL`. A chave privada gerada pelo backend entra no diretório de dados sem backup do APK de teste.

```sh
"$ANDROID_HOME/emulator/emulator" -avd Medium_Phone_API_36.1 -port 5572 -no-snapshot-save &
export ANDROID_SERIAL=emulator-5572
"$ANDROID_HOME/platform-tools/adb" -s "$ANDROID_SERIAL" wait-for-device
until [ "$("$ANDROID_HOME/platform-tools/adb" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do
  sleep 2
done
"$ANDROID_HOME/platform-tools/adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
sh local_demo/pair-android.sh "$FLUIA_DEMO_ESTADO"
"$ANDROID_HOME/platform-tools/adb" shell am start \
  -n com.fluia.fluiagent.local/com.fluia.fluiagent.MainActivity
```

Para remover a ponte e encerrar o backend iniciado acima:

```sh
"$ANDROID_HOME/platform-tools/adb" reverse --remove tcp:8766
kill "$fluia_backend_pid"
```

## Percorrer as telas

1. Na abertura, escolha se quer conceder acesso às estatísticas de uso pelo Android. Conclua o questionário existente. Para mudar as respostas depois, abra **Privacidade → Revisar ou excluir meu perfil**.
2. Em **Metas**, escolha um aplicativo e salve a meta de reduzir interrupções no estudo, um limite diário ou os dois.
3. Em **Privacidade**, autorize a análise no Mac, a consulta à Ação e as retenções que deseja usar. O uso do padrão dos check-ins no parecer e o repasse agregado à Ação têm autorizações separadas. Autorizar o histórico permite registrar inclusive rodadas sem recomendação. O repasse da recorrência observada é independente. É possível configurar horário de silêncio.
4. Em **Início → Check-in diário**, registre sono, humor ou estresse. Um novo salvamento atualiza o registro da mesma data local. A visão dos últimos sete dias conta os dias com resposta para cada indicador.
5. Em **Início → Analisar interrupções no estudo**, confirme que os últimos 30 minutos foram de estudo. A análise lê a janela pelo repositório Android e envia apenas o resumo do pacote escolhido. **Analisar meta diária do app** usa a janela civil de hoje. Os totais agregados do Android podem incluir uso fora da janela, então essa análise pode terminar inconclusiva.
6. Uma orientação aparece em **Início** se a revisão confirmar pertinência, fundamento no trecho recuperado e respeito ao perfil. **Hábitos** exibe os desfechos quando o histórico está autorizado.

As consultas manuais permanecem em **Início**. Os dois gatilhos automáticos compartilham o mesmo Analista local. Em **Metas**, configure e inicie uma sessão de foco. Ultrapassar o limite fora dos apps permitidos permite uma análise, se autorizada em **Privacidade**. O [monitor opcional](MONITOR.md) envia resumos periódicos mesmo sem meta, após ativação explícita. Um resumo aceitável ou um excesso sem contexto suficiente pode terminar sem orientação. O histórico do Mac guarda desfechos por até 30 dias e registra adesão como não verificada. Excluir o perfil com o backend conectado também limpa os registros dessa instalação no Mac. Revogar a guarda de check-ins ou do histórico remove os respectivos registros ao salvar.

O APK padrão preserva cadastro, sugestões iniciais e foco em segundo plano da `androidAPI`. Durante uma sessão conectada com análise autorizada, o aviso de sugestão depende da revisão e da preferência do perfil. Sem análise remota, o monitor de foco continua oferecendo o aviso local do limite. Ele é compilado sem `-PfluiaLocalDemo=true`. Para testar o login Firebase de ponta a ponta, configure um projeto de teste e uma conta fictícia em vez de apontar para a homologação. A variante local funciona por pareamento via ADB, sem login ou configuração Firebase. O monitor periódico e a coleta Pielot desta integração pertencem à variante local.

## Rodar os testes HTTP

Depois de preparar o índice e iniciar o Ollama conforme acima:

```sh
FLUIA_TESTAR_OLLAMA=1 \
"$FLUIA_PYTHON" -B -m unittest -v local_demo.test_http local_demo.test_focus local_demo.test_monitor
```

Os testes usam perfis e coletas fictícios. O teste marcado com `FLUIA_TESTAR_OLLAMA` usa as duas recuperações reais e o Ollama local com uma ocorrência fictícia. Os outros casos controlam as respostas de síntese e revisão e usam evidência de teste. Essa simulação existe apenas no módulo de testes.

A [organização dos agentes e validação dos caminhos](AGENTES.md) documenta as duas RAGs e os comandos de teste.

## Origem da integração

O fluxo Python veio do estado de trabalho de `FluIA-Sistemas` descrito em `simples_langchain/SISTEMA_TERMINAL_FLUIA.md`, incluindo módulos que ainda não estavam rastreados lá. O backend chama o núcleo dos agentes e as mesmas validações de cadastro, consentimento, revisão e evidência. A Ação recupera trechos do corpus da `androidAPI`, cujo índice é preparado localmente. Os PDFs licenciados e o catálogo da base científica ficam em `agente_analista/rag/fontes`.

## Validação no Mac Mini em 9 de dezembro de 2026

- O APK local compilou e passou nos 85 testes Kotlin. O build debug padrão também compilou e passou nos testes em uma cópia temporária.
- A bateria do backend passou com aceite, recusa, coleta indisponível, falha da Ação, autenticação, escopo do pacote, repetição da ocorrência, revogação do histórico e repasse agregado autorizado. A rodada com Ollama e coleta fictícia usou a recuperação híbrida do Analista, consultou a Ação e terminou sem exibir a proposta que a revisão recusou.
- No emulador `Medium_Phone_API_36.1`, o APK abriu sem login. Foi possível continuar com acesso negado, conceder o acesso pelos ajustes do Android, salvar o perfil e um check-in fictício datado e enviar uma análise pelo ADB reverse. As retomadas do Relógio vieram da coleta real do emulador durante alternâncias feitas para o teste. A declaração de estudo nesse roteiro era fictícia.
- A primeira rodada no emulador exibiu uma orientação aprovada e registrou a adesão como não verificada. A inspeção encontrou uma alegação sobre atenção que a coleta não sustentava. Reforcei a geração e a revisão para recusar a alegação e promessas semelhantes. A rodada seguinte registrou a recusa em Hábitos, sem card. Os testes controlados verificaram o aceite e que cada uma das duas alegações isoladas é recusada.
- Ao remover somente o ADB reverse, o app exibiu a falha de acesso ao servidor e deixou de apresentar orientação para aquela rodada.
- O teste usou o emulador de API 36.1. Aparelho físico, diferentes fabricantes e autenticação Firebase real ficaram fora dessa validação.

Além dos comandos acima, usei este comando focado para o contrato e o revisor do Nicolas:

```sh
PYTHONPATH=chat_service "$FLUIA_PYTHON" -B -m pytest -q -p no:cacheprovider \
  chat_service/test_revisao_contexto_real.py chat_service/test_recommendations_contract.py
```

Para repetir a conexão interrompida no emulador usado na validação:

```sh
"$ANDROID_HOME/platform-tools/adb" -s emulator-5560 reverse --remove tcp:8766
ANDROID_SERIAL=emulator-5560 sh local_demo/pair-android.sh "$FLUIA_DEMO_ESTADO"
```

O build padrão foi verificado com o comando abaixo em uma cópia temporária para preservar o APK local já gerado.

```sh
(cd android && ./gradlew --offline :app:assembleDebug :app:testDebugUnitTest)
```

No emulador, as alternâncias usadas para produzir eventos reais de teste foram:

```sh
adb_demo="$ANDROID_HOME/platform-tools/adb"
for rodada in 1 2 3; do
  "$adb_demo" -s emulator-5560 shell am start -a android.intent.action.SHOW_ALARMS
  sleep 2
  "$adb_demo" -s emulator-5560 shell am start \
    -n com.fluia.fluiagent.local/com.fluia.fluiagent.MainActivity
  sleep 1
done
```
