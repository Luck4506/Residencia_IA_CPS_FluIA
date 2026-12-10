# FluIA para testes no Mac Mini

A cópia `~/dev/FluIA-Demo-Cenarios` está na branch `temporaria/fluia-cenarios`. O APK debug usa `com.fluia.fluiagent.local.scenarios`. A instalação usa o cadastro e as telas do FluIA integrado, a ponte local em `127.0.0.1:28766` via ADB reverse e o Ollama em `127.0.0.1:21434`, sem Firebase.

## Abrir e rodar os cenários

1. Abra a pasta `android` deste checkout no Android Studio com JDK 25. O `android/local.properties` desta cópia já tem `fluiaCenarios=true`. Pela linha de comando, a opção equivalente é `-PfluiaCenarios=true`.
2. Inicie o AVD dedicado e selecione o APK debug. Em uma instalação nova, conclua o questionário do FluIA e siga para **Contexto de uso**. Em uma instalação com cadastro concluído, o app abre **Início**.
3. Abra **Privacidade** e escolha as autorizações. Para as janelas periódicas, habilite análise de uso e envio automático de observações do monitor. Para foco, salve a configuração em **Metas**. A autorização da Ação, as redes, os check-ins e a guarda do histórico seguem as escolhas do cadastro.
4. Abra **Início → Cenários**. É possível usar um pacote fictício ou indicar um app instalado para a janela fictícia. A síntese recebe uma finalidade de estudo ou trabalho somente quando o pacote da janela corresponde ao que foi declarado no cadastro.
5. Execute **Quatro horas de madrugada** para injetar **00:00–04:00 no fuso local**. Em **Privacidade → Contexto de uso**, defina ou altere a hora habitual de dormir e repita. O painel mostra o parecer e os campos de contexto enviados, a referência civil de hora habitual, as redes e o estado da entrega. No foco, **Encerrar ocorrência agora** encerra a telemetria fictícia enquanto a análise pode concluir.
6. **Limpar histórico de cenários** esvazia as rodadas fictícias. O cadastro, as autorizações, os check-ins e o histórico de leituras Android permanecem disponíveis. **Hábitos** identifica as rodadas fictícias quando a guarda está autorizada.

O botão fornece a janela fictícia de uso e os totais diários fictícios do Pielot. Para sobrecarga, o cenário admite horas de sono, humor e estresse somente quando foram registrados no check-in do próprio cadastro, na mesma data e fuso e até o instante da observação. O uso também exige autorização para guardar check-ins, personalizar o parecer e considerar a rede. Sem a definição e a coleta das outras medidas, a rede indica `sem_dados` e a análise prossegue. A dívida de sono e outras medidas da POC precisam de insumos próprios para entrar no modelo.

O relógio fictício avança um dia civil a partir da última rodada desta sequência e usa o fuso do Android. A rotina de dormir é uma declaração pontual. O painel compara horário e data locais, incluindo a passagem pela meia-noite. Depois da meia-noite, a referência das 22:00 pode ser da noite anterior. O horário de silêncio segue a preferência de notificações. Os check-ins mantêm a data real de registro. A síntese usa somente o padrão agregado quando autorizado e elegível na regra do FluIA. Um único dia registrado continua visível no check-in e é insuficiente para caracterizar um padrão.

## Onde ficam os dados

- O questionário, o UUID e a preferência de receber notificações ficam no armazenamento privado do APK. O servidor recebe as escolhas relevantes para a análise.
- Contexto de uso, autorizações e check-ins ficam no cadastro canônico em `<estado>/perfis`. As rodadas ficam no mesmo UUID, no diário `monitor.cenarios`. A janela fictícia atualiza esse diário somente com autorização e fica fora dos totais e do histórico do monitor Android. Revogar a guarda também limpa a categoria correspondente do diário.
- A versão anterior usava um UUID separado para as rodadas, com dados fixos em `<estado>/perfis-cenarios`. Esses registros legados continuam no diretório antigo e ficam fora das análises atuais. A atualização lê o cadastro canônico que já existia. O diário novo é criado conforme as rodadas autorizadas chegam.
- A chave privada de pareamento fica em `<estado>/bridge.key` e no armazenamento sem backup do APK. O aviso do cenário tem canal e cartão próprios. A mensagem avisa somente com aprovação, continuidade e autorização de entrega.

## Backend e validação em uma instalação separada

Em um terminal no checkout, configure JDK, Python e SDK. O índice da Ação pode ser reconstruído offline com os embeddings disponíveis no Mac.

```sh
cd ~/dev/FluIA-Demo-Cenarios
export FLUIA_PYTHON="$HOME/dev/FluIA-Analista/.venv/bin/python"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
export HF_HUB_OFFLINE=1 TRANSFORMERS_OFFLINE=1 HF_HUB_DISABLE_TELEMETRY=1
"$FLUIA_PYTHON" -B chat_service/prepare_rag.py
```

Use o ambiente de validação para evitar interromper a instalação em uso. A ponte e o Ollama de validação usam `28767` e `21435`.

```sh
mkdir -p -m 700 "$HOME/.local/state/fluia-cenarios"
fluia_execucao="$(mktemp -d "$HOME/.local/state/fluia-cenarios/perfil-unico.XXXXXXXX")"
fluia_runtime="$HOME/dev/FluIA-Analista/.runtime"
cp -cR "$fluia_runtime/modelos-ollama/blobs" "$fluia_execucao/blobs"
cp -cR "$fluia_runtime/modelos-ollama/manifests" "$fluia_execucao/manifests"
env OLLAMA_HOST=127.0.0.1:21435 OLLAMA_MODELS="$fluia_execucao" OLLAMA_NO_CLOUD=1 OLLAMA_NOPRUNE=1 \
  "$fluia_runtime/Ollama.app/Contents/Resources/ollama" serve &
OLLAMA_MODEL=qwen2.5:3b "$FLUIA_PYTHON" -B -m local_demo.server \
  --cenarios --validacao-cenarios --estado "$fluia_execucao/backend" &
(cd android && ./gradlew --offline -PfluiaCenariosValidacao=true \
  :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest)

export ANDROID_SERIAL=emulator-5576
adb="$ANDROID_HOME/platform-tools/adb"
"$adb" emu avd name
"$adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
sh local_demo/pair-android.sh "$fluia_execucao/backend" --validacao-cenarios
```

Confira `FluIA_Cenarios_Validacao` no comando de identificação antes de instalar. A matriz HTTP cria e exclui somente o UUID descartável que ela própria gerou.

```sh
"$FLUIA_PYTHON" -B -m local_demo.scenarios_smoke --validacao --estado "$fluia_execucao/backend"
FLUIA_OLLAMA_CENARIOS=validacao FLUIA_TESTAR_OLLAMA=1 "$FLUIA_PYTHON" -B -m unittest -q \
  local_demo.test_http local_demo.test_focus local_demo.test_monitor local_demo.test_signals

"$adb" install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
pacote=com.fluia.fluiagent.local.scenarios
runner="$pacote.test/androidx.test.runner.AndroidJUnitRunner"
"$adb" shell pm grant "$pacote" android.permission.POST_NOTIFICATIONS
"$adb" shell am instrument -w -e class com.fluia.fluiagent.ScenarioProfileTest "$runner"
"$adb" shell am instrument -w -e class com.fluia.fluiagent.ScenarioNotificationTest "$runner"
```

`ScenarioProfileTest` usa uma instalação limpa no AVD de validação. `ScenarioNotificationTest` injeta uma resposta controlada no APK de instrumentação para testar o bloqueio tardio e a abertura pelo `PendingIntent`. Para testar o toque na central de notificações, acrescente `-e toqueManual true` e toque no aviso enquanto o teste aguarda.

## Atualizar a instalação de Lucas preservando o cadastro

Faça a troca após a revisão combinada e quando a sessão atual puder ser interrompida. O APK deve usar o mesmo identificador, a mesma assinatura debug e a porta **28766**. Reutilize o mesmo diretório de estado da ponte ativa. O estado verificado nesta sessão é `~/.local/state/fluia-cenarios/validacao.aHDNnAYl/backend`.

1. Compile com `(cd android && ./gradlew --offline -PfluiaCenarios=true :app:assembleDebug)`. Confirme que a opção `fluiaCenariosValidacao` está desligada. Use o APK resultante ou `~/.local/state/fluia-cenarios/perfil-unico.7ozjs5dF/fluia-para-testes-atualizacao-sobrecarga.apk`, assinado com a mesma chave.
2. Combine a pausa do processo **Python** de cenários que escuta em `127.0.0.1:28766`. Reinicie só essa ponte com o comando abaixo e mantenha o Ollama na porta `21434`.
3. Confira o AVD atual e instale por cima com `-r`. O pareamento e o cadastro Android são preservados como dados do APK. O servidor lê os mesmos dados canônicos no Mac. Abra o app e confira o horário em **Privacidade → Contexto de uso**, o check-in em **Início** e depois o painel **Cenários**.

```sh
estado_atual="$HOME/.local/state/fluia-cenarios/validacao.aHDNnAYl/backend"
OLLAMA_MODEL=qwen2.5:3b "$FLUIA_PYTHON" -B -m local_demo.server \
  --cenarios --estado "$estado_atual" &

export ANDROID_SERIAL=emulator-5574
adb="$ANDROID_HOME/platform-tools/adb"
"$adb" emu avd name
"$adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
"$adb" shell am start -n com.fluia.fluiagent.local.scenarios/com.fluia.fluiagent.MainActivity
```

Se a ponte ADB reverse tiver sido removida, use `sh local_demo/pair-android.sh "$estado_atual" --cenarios`. O APK e o servidor novos precisam ser usados juntos. Se precisar voltar ao backend anterior após gravar rodadas, a opção **Limpar histórico de cenários** do backend novo retira somente o diário novo do cadastro. O esquema anterior volta a ser legível depois disso.

## Resultados

- A matriz real repetiu a mesma janela de 00:00–04:00 em `America/Sao_Paulo`, com o mesmo perfil, check-ins, preferências, app e telemetria. A única edição do perfil entre essas rodadas foi a hora habitual. A primeira enviou 22:00 da véspera, a segunda 08:00 do mesmo dia e a terceira deixou a referência ausente. As três retornaram `sem_indicacao`, sem consulta à Ação. A síntese retornada nas três foi “O Android observou uso em primeiro plano na janela acompanhada.” O contrato do Analista não devolveu uma justificativa específica sobre o peso da hora. A regra de encaminhamento consulta a Ação quando o parecer é `merece_atencao`.
- O Pielot retornou 185,135 min com cinco de sete dias civis válidos, incluindo ontem. A sobrecarga retornou `sem_dados` nas três rodadas, pois faltavam medidas da POC. Um teste Python isolado conferiu a projeção do check-in autorizado e a inferência do artefato com os campos restantes fornecidos pela instrumentação. O fluxo do APK não recebe essa fixture.
- O silêncio de 22:00–06:00 bloqueou uma rodada separada. Outra rodada verificou a finalidade de trabalho e a personalização de check-ins desligada. Essas mudanças ficaram fora da comparação da hora.
- A matriz verificou a contribuição do histórico de cenários às análises seguintes, o bloqueio de entrada sem consentimento, o check-in recusado após revogar a guarda e o reset preservando as preferências e os check-ins. Nenhuma rodada desta matriz gerou orientação aprovada.
- No AVD de validação, o teste de interface concluiu o questionário, salvou 22:00 e um check-in, acionou o cenário de quatro horas com 22:00, 08:00 e o campo em branco, e confirmou no painel o recorte 00:00–04:00, a síntese e o fallback de sobrecarga. A síntese marcou o único dia de check-in como insuficiente para um padrão. Limpar o histórico e reabrir preservaram o cadastro e o check-in.
- A instalação por cima no AVD descartável preservou os arquivos privados e de pareamento do app, o cadastro no Mac e a abertura em Início. O APK preparado para a sessão atual tem o mesmo identificador e a mesma assinatura do APK instalado. A instalação em uso no `emulator-5574` ficou reservada para a revisão.
- Passaram 122 testes Kotlin e 23 testes Python, incluindo a regressão HTTP com o Ollama local. O teste HTTP separado de ocorrência de estudo chamou a Ação e o revisor real recusou a proposta. O teste de Android verificou o bloqueio tardio e a abertura pelo `PendingIntent` com resposta controlada no APK de instrumentação.
