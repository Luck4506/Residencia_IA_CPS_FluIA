# Monitor contínuo do FluIA Local

## Usar no Mac Mini

Siga a preparação de SDK, Python, Ação, Ollama e ADB reverse do [roteiro da variante local](README.md). A nova rota é `/recommendations/local/monitor`, na mesma ponte exclusiva de loopback. O APK local continua usando `com.fluia.fluiagent.local` e a porta 8766. O pacote de teste abaixo é separado.

1. No cadastro ou em **Privacidade → Editar horário de dormir e finalidade dos apps**, preencha os campos que quiser. O horário habitual declarado e as listas de estudo e trabalho são contextos opcionais. O horário de silêncio se configura separadamente.
2. Em **Privacidade**, autorize **Analisar resumo de uso no Mac** e **Autorizar envio automático de observações do monitor**. Escolha a cadência entre 5 e 60 min. O padrão é 15 min. Autorize a Ação separadamente se quiser receber orientação.
3. Se quiser contexto de vários dias, autorize **Guardar pareceres e desfechos no Mac** e **Guardar resumos por dia para o Analista**. O repasse de padrões à Ação é uma escolha separada.
4. Conceda o acesso ao uso nos ajustes nativos do Android e permita notificações para manter o serviço visível. Toque em **Iniciar monitor contínuo**. Use **Desligar monitor** em Privacidade ou **Desligar** na notificação permanente para encerrar. A ativação só vale para aquela execução do serviço. Depois de encerramento pelo sistema, revogação ou reinício do aparelho, inicie novamente pela tela.

## Dados e decisões

- O serviço reutiliza o `FocusEventReader` e adapta o ciclo do serviço de foco. Lê as transições localmente a cada aproximadamente 15 s. O Android pode atrasar leituras em suspensão. Retomadas, pausas, trocas e bloqueios observados delimitam trechos. Uma lacuna de coleta ou alteração de relógio encerra a continuidade presumida. A cobertura continua desconhecida.
- Ao fechar uma janela com uso observado, a ponte recebe o perfil local, o identificador e o período com fuso, origem e precisão. Inclui até três apps por tempo estimado em primeiro plano, a quantidade de trechos, o maior trecho contínuo estimado e se havia uso em curso no fim. O maior trecho pode começar antes da janela. Os totais da janela somam só o seu próprio intervalo. As leituras de 15 s ficam no dispositivo. Não há limiar de duração, horário obrigatório ou meta para enviar a janela.
- É feita uma rodada HTTP por vez. Se a ponte estiver ocupada, fica em fila apenas a janela mais recente. Janelas vazias, antigas, duplicadas ou em silêncio não geram novas rodadas. Falha de conexão não é interpretada como zero uso. A proteção contra reenvio usa o fim da última tentativa. A ponte também rejeita períodos sobrepostos.
- Quando autorizado, o Mac agrega deterministamente por dia civil de fechamento, fuso e app. As horas representam o fim das janelas, e as estimativas não cobrem o uso total do aparelho. O Analista recebe até sete dias anteriores com o recorte de apps pertinente e o acumulado do dia marcado como já incluindo a janela atual. A retenção é de até 30 dias. Sem autorização para guardar resumos, a análise usa a janela atual. Desligar a guarda apaga os respectivos agregados.
- Só o Analista decide o encaminhamento. Ele recebe o resumo, o perfil declarado, o histórico autorizado e a RAG técnica. Pielot e sobrecarga são consultados quando autorizados. Uma janela de até três apps não fornece os totais diários completos e as outras medidas exigidas pelas redes. Nesse caso os sinais ficam como dados insuficientes. Pielot e sobrecarga não decidem o desfecho. O relógio, mesmo de madrugada, não informa intenção, sono ou dano.
- A Ação é consultada apenas se o Analista justificar e houver autorização. Uma devolutiva precisa de trecho efetivamente recuperado e do aceite nos três critérios do PR #1. Após a resposta, o Android espera uma nova leitura e exige o mesmo trecho do app principal ainda em primeiro plano. Uma pausa, troca, bloqueio, erro, silêncio ou ausência de confirmação suprime o card e o aviso daquela rodada. O parecer e a aprovação continuam no histórico quando autorizado. O FluIA não executa a orientação e a adesão fica não verificada.

## Prévia com emulador isolado

Use um emulador separado do aparelho em uso. A prévia usa janelas de 30 s com leitura de uso real do emulador e respostas fictícias marcadas no card e na notificação. A porta 18766, o aplicativo `com.fluia.fluiagent.local.monitorcheck` e o estado do backend são exclusivos da prévia. O backend da variante normal rejeita pedidos de teste.

```sh
cd /Users/lucasgoncalves/dev/FluIA-Android-Local
export ANDROID_HOME="$HOME/Library/Android/sdk"
export FLUIA_PYTHON=/Users/lucasgoncalves/dev/FluIA-Analista/.venv/bin/python
export ANDROID_SERIAL=emulator-5572
(cd android && ./gradlew --offline -PfluiaLocalDemo=true -PfluiaMonitorCheck=true \
  :app:assembleDebug :app:testDebugUnitTest)

fluia_estado_teste="$(mktemp -d)/dados"
"$FLUIA_PYTHON" -B -m local_demo.test_monitor \
  --estado "$fluia_estado_teste" --resposta aceite --atraso-revisao 15 &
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

Para reproduzir uma recusa ou um uso sem indicação na prévia, inicie outro estado privado com `--resposta recusa` ou `--resposta sem_indicacao`, pareie o mesmo APK isolado com a nova ponte e configure novamente as autorizações desse estado. Os testes do backend usam relógios de tarde e madrugada, verificam repetições e silêncio e incluem insumos sintéticos compatíveis para executar as duas redes.

## Pontos de revisão

- `android/app/src/main/java/com/fluia/fluiagent/localdemo/monitor` contém coleta, postagem, validação posterior e notificações. `LocalMonitorSection.kt`, `LocalProfileContextSection.kt` e `LocalDemoSections.kt` integram os controles às telas.
- `local_demo/monitor.py`, `service.py` e `server.py` recebem e validam a janela, com a mesma autenticação da ponte. `agente_analista/perfil/medicoes.py` agrega as medições separadamente dos pareceres.
- O Analista, a ponte para a Ação e o revisor usam o fluxo já presente nesta cópia. A base permanece em `8cec057`. A rota local nova usa os eventos de foco e o leitor Kotlin desta base, independentemente das alterações posteriores de `origin/androidAPI` nas rotas normais e no repositório de totais agregados.

[Cartão de coleta contínua](https://trello.com/c/bWZotR4z/) · [PR #1 de revisão semântica](https://github.com/Luck4506/Residencia_IA_CPS_FluIA/pull/1)

## Resultados da validação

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
