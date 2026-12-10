# Monitor contínuo do FluIA Local

## Usar no Mac Mini

Siga a preparação de SDK, Python, Ação, Ollama e ADB reverse do [roteiro da variante local](README.md). A nova rota é `/recommendations/local/monitor`, na mesma ponte exclusiva de loopback. O APK local continua usando `com.fluia.fluiagent.local` e a porta 8766. O pacote de teste abaixo é separado.

1. No cadastro ou em **Privacidade → Editar horário de dormir e finalidade dos apps**, preencha os campos que quiser. O horário habitual declarado e as listas de estudo e trabalho são contextos opcionais. O horário de silêncio se configura separadamente.
2. Em **Privacidade**, autorize **Autorizar análise de uso no Mac, inclusive na sessão de foco** e **Autorizar envio automático de observações do monitor**. Escolha a cadência entre 5 e 60 min. O padrão é 15 min. Autorize a Ação separadamente se quiser receber orientação. Para receber também o aviso, selecione **Também gostaria de notificações** no perfil.
3. Se quiser contexto de vários dias, autorize **Guardar pareceres e desfechos no Mac** e **Guardar resumos por dia para o Analista**. O repasse de padrões à Ação é uma escolha separada.
4. Conceda o acesso ao uso nos ajustes nativos do Android e permita notificações para manter o serviço visível. Toque em **Iniciar monitor contínuo**. Use **Desligar monitor** em Privacidade ou **Desligar** na notificação permanente para encerrar. A ativação só vale para aquela execução do serviço. Depois de encerramento pelo sistema, revogação ou reinício do aparelho, inicie novamente pela tela.

## Dados e decisões

- O serviço reutiliza o `FocusEventReader` e adapta o ciclo do serviço de foco. Lê as transições localmente a cada aproximadamente 15 s. O Android pode atrasar leituras em suspensão. Retomadas, pausas, trocas e bloqueios observados delimitam trechos. Uma lacuna de coleta ou alteração de relógio encerra a continuidade presumida. A cobertura continua desconhecida.
- Ao fechar uma janela com uso observado, a ponte recebe o perfil local, o identificador e o período com fuso, origem e precisão. Inclui até três apps por tempo estimado em primeiro plano, a quantidade de trechos, o maior trecho contínuo estimado e se havia uso em curso no fim. O maior trecho pode começar antes da janela. Os totais da janela somam só o seu próprio intervalo. As leituras de 15 s ficam no dispositivo. Não há limiar de duração, horário obrigatório ou meta para enviar a janela.
- É feita uma rodada HTTP por vez. Se a ponte estiver ocupada, fica em fila apenas a janela mais recente. Janelas vazias, antigas, duplicadas ou em silêncio não geram novas rodadas. Falha de conexão não é interpretada como zero uso. A proteção contra reenvio usa o fim da última tentativa. A ponte também rejeita períodos sobrepostos.
- Quando autorizado, o Mac agrega deterministamente por dia civil de fechamento, fuso e app. As horas representam o fim das janelas, e as estimativas não cobrem o uso total do aparelho. O Analista recebe até sete dias anteriores com o recorte de apps pertinente e o acumulado do dia marcado como já incluindo a janela atual. A retenção é de até 30 dias. Sem autorização para guardar resumos, a análise usa a janela atual. Desligar a guarda apaga os respectivos agregados.
- A rota de foco `/recommendations/local/foco` envia o período da sessão ativa, o tempo fora dos apps escolhidos, o limite e a contagem de eventos. Nenhum nome de pacote é enviado nesse pedido. Resumos de uso geral dão prioridade à sessão de foco e descartam janelas que a sobrepõem. O Analista decide após a recuperação científica híbrida. Se houver indicação e autorização, a Ação consulta sua própria base. O Analista revisa o texto e a referência antes de devolver o card.
- Um único painel e canal entregam cards dos dois gatilhos. Conteúdo idêntico e mesmas referências são deduplicados por 15 minutos na mesma execução. O toque abre o card daquela notificação. O foco valida novamente a sessão e o mesmo evento de retomada fora dos apps permitidos. O monitor periódico espera uma leitura nova e confirma o mesmo trecho do app principal. Silêncio, revogação, troca de contexto ou ausência de confirmação impedem a publicação. A notificação permanente do serviço mantém os controles de encerrar.
- Pielot mede o intervalo de cada desbloqueio até a tela ficar não interativa, inclusive quando o foco tem prioridade. [A recuperação de dias completos](#recuperação-pielot-no-android) atende os dois gatilhos. A rede exige pelo menos cinco dias válidos, incluindo o último. A avaliação original separou participantes entre treino, validação e teste. No teste de 336 exemplos (36 participantes), a MLP teve MAE de 39,12 min e a média dos sete dias 38,25 min.
- A entrada de sobrecarga aproveita horas de sono, humor e estresse do check-in autorizado da data e a presença de sessão de foco, quando conhecida. Ainda faltam fontes com cobertura e definição equivalentes para `divida_sono_3d`, `tempo_distracao_min`, `ratio_distracao`, `media_sessao_min`, `taxa_fragmentacao_h`, `uso_noturno_min` e `maior_pausa_min`. O acumulado fora dos apps de uma sessão de foco não substitui as medidas de distração da POC. O Analista recebe `sem_dados` e segue com a observação. A prévia isolada pode enviar as 11 entradas sintéticas para exercitar a rede. A rede foi treinada com rótulos de uma fórmula aplicada a dados sintéticos. Ela não mede dano ou risco clínico. Falta de medidas, falha da fonte ou modelo, recusa na revisão e consentimento negado têm estados distintos.


## Prévia com emulador isolado

Use um emulador separado do aparelho em uso. A prévia usa janelas de 30 s com leitura de uso real do emulador e respostas fictícias marcadas no card e na notificação. A porta 18766, o aplicativo `com.fluia.fluiagent.local.monitorcheck` e o estado do backend são exclusivos da prévia. O backend da variante normal rejeita pedidos de teste.

```sh
cd ~/dev/FluIA-Integracao-Local
export ANDROID_HOME="$HOME/Library/Android/sdk"
export FLUIA_PYTHON=/Users/lucasgoncalves/dev/FluIA-Analista/.venv/bin/python
export ANDROID_SERIAL=emulator-5572
(cd android && ./gradlew --offline -PfluiaLocalDemo=true -PfluiaMonitorCheck=true \
  :app:assembleDebug :app:testDebugUnitTest)

fluia_estado_teste="$(mktemp -d)/dados"
"$FLUIA_PYTHON" -B -m local_demo.test_monitor \
  --estado "$fluia_estado_teste" --resposta aceite --redes suficientes --atraso-revisao 15 &
"$ANDROID_HOME/platform-tools/adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
sh local_demo/pair-android.sh "$fluia_estado_teste" --teste-monitor
"$ANDROID_HOME/platform-tools/adb" shell am start \
  -n com.fluia.fluiagent.local.monitorcheck/com.fluia.fluiagent.MainActivity
```

Ative o monitor pelas telas e abra o Relógio. Mantê-lo em primeiro plano durante a rodada e a leitura após a resposta permite a devolutiva fictícia. Para verificar a resposta atrasada, volte ao FluIA logo após a linha `TESTE: revisão iniciada` da ponte. Ao aguardar a próxima leitura, o desfecho pode estar aprovado em **Hábitos** e o card e a notificação de orientação ficam suprimidos. A notificação permanente é o controle do serviço. Ela continua visível durante uma execução ativa.

```sh
"$ANDROID_HOME/platform-tools/adb" shell am start -a android.intent.action.SHOW_ALARMS
"$ANDROID_HOME/platform-tools/adb" shell dumpsys notification | \
  rg 'fluia_local_review|fluia_local_monitor'
"$FLUIA_PYTHON" -B -m unittest -v \
  local_demo.test_monitor local_demo.test_http
```

Para reproduzir uma recusa ou um uso sem indicação na prévia, inicie outro estado privado com `--resposta recusa` ou `--resposta sem_indicacao`, pareie o mesmo APK isolado com a nova ponte e configure novamente as autorizações desse estado. Use `--redes insuficientes` para insumos fictícios incompletos ou `--redes reais` para as entradas da coleta. Os testes do backend usam relógios de tarde e madrugada, verificam repetições e silêncio e incluem insumos sintéticos compatíveis para executar as duas redes.

## Recuperação Pielot no Android

- Requer a variante local, Android API 28 ou posterior, acesso ao uso nos ajustes do aparelho e autorização de análise e Pielot. Os dois gatilhos usam as sete datas civis completas anteriores à observação, no mesmo fuso do pedido. Cada linha contém somente `data` e `uso_total_minutos`. A ausência usa `null`. Um zero indica um dia inteiro verificado sem tempo entre desbloqueio e tela não interativa. Com menos de cinco valores ou sem o último dia, o Analista segue sem previsão.
- O monitor começa a acompanhar a tela num ponto comprovadamente não interativo. Lê intervalos curtos com 30 s de atraso e confere o estado resultante com os estados vistos ao vivo. Divide a duração na virada civil, inclusive em fusos com horário de verão. Uma lacuna acima de 45 s, suspensão prolongada, estado divergente, reinício no intervalo, mudança de relógio ou fuso ou interrupção de autorização descarta o dia em formação. Um dia longo com mais de 1.440 minutos de uso fica ausente porque o total excede o domínio da rede. Uma sessão de foco pode usar os dias já verificados e tentar confirmar os pendentes. A coleta contínua depende do monitor.
- Por data e fuso, um dia ainda sem total verificado só é reconsultado quando o monitor registrou cobertura integral. O Android relê o intervalo entre as duas viradas depois de pelo menos dois minutos e confere duração, contagem e estados nas bordas. Uma leitura parcial, indisponível ou alterada por eventos tardios deixa a data ausente. O monitor também faz essa conferência após a virada para guardar o valor enquanto os eventos ainda podem estar disponíveis. A prova pendente contém apenas o resumo local da conferência e é removida após a tentativa. Não há armazenamento de horários ou sequências de eventos. Android 35+ filtra os tipos de evento na própria consulta. Em versões anteriores o aplicativo ignora os demais tipos e não lê nomes de apps para Pielot.
- A [API de eventos do Android](https://developer.android.com/reference/android/app/usage/UsageStatsManager#queryEvents(long,%20long)) retém eventos por poucos dias e não informa quais dias estão completos. Uma instalação nova, dias anteriores à autorização, dias sem observação e eventos que o Android já descartou podem deixar lacunas. Os agregados de tela interativa e chaveamento do bloqueio medem estados separados e não reproduzem o intervalo do treino. Os totais verificados já existentes valem para o mesmo perfil e fuso. Eles são reaproveitados sem nova consulta. Desativar Pielot ou a autorização de análise nos ajustes do FluIA limpa os dados locais da Pielot.

Use um AVD temporário sem conta e o APK descartável da prévia. Os testes instrumentados controlam o acesso ao uso, injetam eventos fictícios para a recuperação histórica e fazem uma leitura separada das transições reais de tela do emulador. A bateria Python exercita os dois endpoints com o modelo real e observações de teste. Os casos cobrem dia parcial, zero observado, lacuna, virada civil, horário de verão, revogação e o mínimo exigido pela rede. A duração da retenção em aparelhos reais e sete dias de coleta não são demonstrados por esses testes.

```sh
(cd android && ./gradlew --offline -PfluiaLocalDemo=true -PfluiaMonitorCheck=true \
  :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest)
"$ANDROID_HOME/platform-tools/adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
"$ANDROID_HOME/platform-tools/adb" install -r \
  android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$ANDROID_HOME/platform-tools/adb" shell am instrument -w \
  -e class com.fluia.fluiagent.PielotRecoveryTest \
  com.fluia.fluiagent.local.monitorcheck.test/androidx.test.runner.AndroidJUnitRunner
"$FLUIA_PYTHON" -B -m unittest -v local_demo.test_focus local_demo.test_monitor local_demo.test_http
```

Na validação de interface com um perfil fictício sem totais anteriores, o Relógio em primeiro plano acionou o monitor e a tela mostrou **Pielot · dados insuficientes**. Em **Metas**, uma sessão com limite de zero minuto e o Relógio fora da lista acionou a rota de foco da mesma ponte. Os casos suficientes usam dias fictícios e o modelo Pielot real na bateria Python.

## Pontos de revisão

- `android/app/src/main/java/com/fluia/fluiagent/localdemo/monitor` contém coleta, postagem, validação posterior e notificações. `LocalMonitorSection.kt`, `LocalProfileContextSection.kt` e `LocalDemoSections.kt` integram os controles às telas.
- `local_demo/monitor.py`, `service.py` e `server.py` recebem e validam a janela, com a mesma autenticação da ponte. `agente_analista/perfil/medicoes.py` agrega as medições separadamente dos pareceres.
- O Analista, a Ação e a revisão usam o mesmo fluxo para os resumos e o foco local. `local_demo/focus.py` adapta o pedido de foco, `local_demo/signals.py` projeta as medidas autorizadas e `SignalInputs.kt` mede os dias completos no Android.

[Cartão de coleta contínua](https://trello.com/c/bWZotR4z/) · [PR #1 de revisão semântica](https://github.com/Luck4506/Residencia_IA_CPS_FluIA/pull/1)

## Validação anterior à mescla

- Os builds debug local, de prévia e padrão passaram. A suíte Kotlin teve 90 testes aprovados. A bateria Python teve 15 testes aprovados e ignorou a chamada opcional ao Ollama real. Os testes do contrato e do revisor do Nicolas também passaram.
- O caso de tarde, o de madrugada e o de uso comum foram exercitados no contrato. O teste de vários dias manteve medições, parecer sem indicação, ação ausente e adesão não verificada separados. O exemplo distinguiu o Classroom declarado para estudo e o TikTok sem finalidade declarada. As duas redes reais devolveram estimativas ao receber insumos sintéticos compatíveis. Com o resumo reduzido, o Analista continuou com os sinais marcados como insuficientes. As buscas reais foram verificadas localmente, incluindo a recuperação de trechos pela consulta da Ação.
- O emulador Android 36.1 `emulator-5572` coletou o uso real do Relógio. O aceite e a evidência eram fictícios. Com revisão atrasada em 15 s, saí do Relógio antes da resposta. O aceite permaneceu em Hábitos e não saíram card nem aviso de orientação. Com o Relógio em primeiro plano até a leitura posterior, saiu o card marcado como teste e o Android publicou a notificação real de orientação `1867`. A notificação permanente de serviço é a `1866`.
- Duas novas janelas aprovadas com a mesma orientação mantiveram a notificação existente, sem republicação.
- Aparelho físico, reprodução de madrugada no aparelho, análise semântica nova com Ollama real de ponta a ponta e comportamento sob suspensão prolongada ficaram fora desta rodada.

Artefatos compilados em cópia temporária e copiados para `android/app/build/outputs/apk/fluia-monitor/`. O build debug padrão foi exercitado com `./gradlew --offline :app:assembleDebug :app:testDebugUnitTest`. O APK local foi gerado com `./gradlew --offline -PfluiaLocalDemo=true :app:assembleDebug :app:testDebugUnitTest`. Os dois comandos foram executados no diretório `android`. Para os testes focados do contrato e da revisão:

```sh
PYTHONPATH=chat_service "$FLUIA_PYTHON" -B -m pytest -q -p no:cacheprovider \
  chat_service/test_revisao_contexto_real.py chat_service/test_recommendations_contract.py
```

No teste isolado, configurei silêncio entre 00:01 e 23:59 e abri o Relógio com o serviço ativo. A ponte não registrou janela adicional e nenhum aviso de orientação saiu. Desliguei então o monitor, fechei e reabri o APK da prévia e confirmei que o serviço continuou desligado.


## Validação da integração no AVD Medium_Phone_API_36.1

- Na prévia local, completei o cadastro sem Firebase, salvei as autorizações e mantive o Relógio em primeiro plano. A coleta veio do Android e o parecer e a orientação eram de teste. O resumo entrou no histórico sem meta diária. O toque no aviso mostrou o card e a referência da rodada. Em Metas, iniciei uma sessão com limite de zero minuto e o histórico registrou uma revisão para o gatilho de foco. Revoguei a análise pela tela e a ponte registrou como desativadas a análise, a Ação, o monitor periódico e as duas redes.
- Em outro estado privado da prévia, usei `--resposta recusa --redes insuficientes`. A tela mostrou a recusa e a insuficiência marcada como simulada para ambas as redes. O histórico registrou a recusa sem sugestão e ficou visível apenas a notificação permanente do monitor. Repeti com `--resposta sem_indicacao --redes reais`. O app informou que o parecer terminou sem orientação, o histórico registrou `parecer_sem_indicacao_para_acao` e o monitor ficou sem aviso de orientação.
- No APK conectado, usei um ID de pacote descartável e uma conta fictícia no Firebase Auth Emulator. As rotas de sugestões iniciais e de sessão retornaram 200 com sujeito autenticado. Mantive o Relógio em primeiro plano para iniciar a análise de foco. Toquei no aviso e abri a sugestão. A proposta, sua referência e o aceite da revisão eram fixtures identificadas no app. O fluxo padrão com serviços de produção ficou fora do teste.
- A bateria Python passou com 116 testes e 58 subtestes. Ela exercitou os endpoints, a deduplicação, a revogação durante a revisão, a abstenção da Ação, a apresentação de um uso aceitável sem orientação e as inferências com entradas completas ou incompletas. A rodada opcional com Ollama e RAGs reais usou coleta fictícia, fez busca científica híbrida e registrou a recusa da proposta na revisão. Os builds locais e padrão passaram com 120 testes de unidade Kotlin por build. A instrumentação passou com nove testes de permissões, cadastro e modos em um pacote descartável sem perfil prévio.
