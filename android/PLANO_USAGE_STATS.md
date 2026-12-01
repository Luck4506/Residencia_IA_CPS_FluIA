# Plano incremental — UsageStatsManager

Criado em 17/11/2026. Objetivo do componente: oferecer uma interface de acesso aos dados de uso do Android para os agentes do FluIA. A primeira demonstração permitirá autorizar o acesso, tocar em **Consultar uso** e visualizar o tempo em primeiro plano por aplicativo, mantendo a consulta separada da interface visual.

Desde 26/11, existe um monitor Kotlin de sessões explícitas, com JSONs locais e consulta a eventos a cada aproximadamente 15 segundos. A consulta manual continua separada dos intervalos da sessão. Execução real em segundo plano, consumo de bateria e comunicação de estatísticas aos agentes ainda precisam de validação/integracão.

## Como acompanhar

Implementar uma etapa por vez. Explicar as alterações, verificar o resultado e atualizar este checklist antes de avançar. Marcar uma tarefa somente com evidência de conclusão: código escrito, compilação e execução no aparelho são verificações distintas.

Todo código novo terá comentários em português explicando responsabilidades das classes, métodos e blocos importantes, especialmente permissões, datas, unidades, execução assíncrona e limitações. Evitar comentários que apenas repitam a sintaxe.

**Testes E2E estão fora do escopo neste momento.** Manter testes unitários relevantes e validação manual.

## 1. Preparar e validar a base

- [x] Criar projeto com Kotlin, Compose e Kotlin DSL.
- [x] Conferir pacote `com.fluia.fluiagent` e `minSdk = 26`.
- [x] Colocar o projeto dentro do repositório e renomear a pasta para `android`.
- [x] Confirmar a branch `androidAPI` após a mudança.
- [x] Configurar e verificar `.gitignore`: configurações locais, caches, builds, arquivos do macOS e locais reservados para dados pessoais.
- [x] Reabrir o projeto no Android Studio pelo novo caminho (confirmado pelo usuário).
- [x] Confirmar sincronização do Gradle (informado pelo usuário).
- [x] Compilar a base original (Android Studio, sucesso informado pelo usuário; comando interno não registrado).
- [x] Abrir a tela inicial em emulador: Pixel 6 Pro API 37.0, execução confirmada pelo usuário.

**Conclusão:** projeto original compila e abre, separando problemas de ambiente dos problemas da implementação futura.

## 2. Definir o contrato dos dados

- [x] Criar `UsagePeriod` com início e fim, documentar timestamps e validar início anterior ao fim.
- [x] Criar `AppUsage` com pacote, nome e duração em milissegundos.
- [x] Criar `UsageReport` com período solicitado, instante da consulta e resultados.
- [x] Criar a interface `UsageRepository`, independente da tela.
- [x] Distinguir sucesso com dados, sucesso sem registros, acesso não autorizado e falha.
- [x] Criar implementação simulada para desenvolvimento e testes, claramente identificada.
- [x] Documentar a métrica: tempo em primeiro plano reportado pelo Android, sem equipará-lo automaticamente ao tempo total de tela.

**Conclusão:** contrato compreensível e utilizável sem dependência direta da tela com `UsageStatsManager`.

### Código desta etapa

Arquivos em `app/src/main/java/com/fluia/fluiagent/usage/`:

- `UsageModels.kt`: período com `Instant` (início inclusivo e fim exclusivo), duração em milissegundos, relatório, origem e estados de resultado.
- `UsageRepository.kt`: contrato `queryUsage(period)`. É síncrono; o futuro chamador executará a leitura real fora da thread principal, em IO. Não agenda monitoramento nem abre configurações.
- `FakeUsageRepository.kt`: cenários `WITH_DATA`, `EMPTY`, `ACCESS_DENIED` e `FAILURE`. Usa pacotes fictícios, identifica a origem como `SIMULATED` e aceita um relógio controlado nos testes. As amostras fixas não são um histórico filtrado pelo período.

O relatório registra o período solicitado, sem garantir que os agregados reais se restrinjam a ele. A implementação real e a tela que consomem esse contrato estão descritas nas etapas 4 e 5.

### Validação executada pelo assistente

Na pasta `android`, em 17/11/2026:

```sh
env JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' ./gradlew :app:testDebugUnitTest :app:assembleDebug --offline
```

Resultado: **BUILD SUCCESSFUL**. Seis testes novos em `UsageContractTest` passaram: períodos invertido e vazio, duração negativa, preservação de milissegundos/zero, origem/período/instante da simulação e distinção entre vazio/acesso negado/falha. O teste de exemplo do template também passou. Não foram executados testes E2E nem consultas ao dispositivo.

Ambiente observado: Gradle 9.6.0, JVM de lançamento JetBrains 25.0.4, daemon configurado para Java 25, macOS 26.6.2 aarch64. Configuração do projeto: AGP 9.5.1, plugin Compose Kotlin 2.2.10, compile/target SDK 37 e mínimo 26. Nenhuma dependência adicionada.

## 3. Implementar o acesso especial

- [x] Declarar `android.permission.PACKAGE_USAGE_STATS` no Manifest.
- [x] Implementar verificação com `AppOpsManager`, com caminhos para APIs 26–28, 29–35 e 36+; comportamento em cada versão ainda requer validação no dispositivo.
- [x] Implementar tela com finalidade da consulta, dados acessados e status da autorização.
- [x] Criar botão **Permitir acesso ao uso** com `Settings.ACTION_USAGE_ACCESS_SETTINGS` e tratar indisponibilidade da tela.
- [x] Implementar nova verificação em `onResume`; abrir configurações não significa autorização concedida.
- [x] Validar avanço automático para a tela principal após conceder acesso e retornar (confirmado pelo usuário).
- [ ] Validar manualmente concessão, recusa e revogação.

**Conclusão:** tela reflete a autorização real. Ainda não consultar o histórico nesta etapa.

### Como acompanhar o código e testar esta etapa

- `usage/UsageAccessChecker.kt`: verifica o acesso do próprio app com `AppOpsManager`, sem consultar estatísticas. Distingue autorização, ausência de autorização e impossibilidade de verificar.
- `MainActivity.kt`: abre as configurações e verifica o acesso na criação e em `onResume`. A autorização seleciona automaticamente `UsageHomeScreen`; acesso negado ou indisponível seleciona `UsageAccessScreen`. Ambas recebem estado e callbacks e têm Preview. A consulta da tela principal foi adicionada nas etapas 4 e 5.
- `AndroidManifest.xml`: declara o acesso especial. A supressão pontual de lint `ProtectedPermissions` se aplica porque esse acesso é concedido pelo usuário nas configurações, não por `requestPermissions`.
- `res/values/strings.xml`: textos em português e nome do aplicativo **FluIA**, facilitando encontrá-lo nas configurações.

Roteiro manual no Pixel 6 Pro API 37.0 (ainda pendente):

1. Executar novamente pelo botão Run do Android Studio para instalar a versão atualizada.
2. Com o acesso desabilitado, conferir **Acesso ainda não autorizado**.
3. Tocar em **Permitir acesso ao uso**, encontrar **FluIA** e voltar sem habilitar: o status deve continuar não autorizado.
4. Reabrir as configurações, habilitar o acesso e voltar: o app deve sair automaticamente da tela de autorização e mostrar **Uso de aplicativos**, **Acesso autorizado** e **Gerenciar acesso ao uso**.
5. Usar esse botão para revogar o acesso e voltar: o app deve retornar à tela de autorização. Reabrir o app com acesso concedido deve levar diretamente à tela principal.
6. Se a verificação falhar, usar **Verificar novamente**. Se a tela do sistema não puder ser aberta, o app mostra instruções para encontrá-la manualmente.

O acesso autorizado não comprova que a consulta real funciona: a leitura implementada na etapa 4 ainda precisa de validação no emulador. A verificação de autorização não consulta histórico. Nenhum teste E2E foi adicionado.

Validação local em 17/11/2026:

```sh
env JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

**BUILD SUCCESSFUL**: sete testes existentes passaram e APK gerado. Lint concluiu sem erros bloqueantes, com avisos sobre label redundante e cores não usadas do template, além de sugestões de atualização de ferramentas/dependências. Não foram alteradas versões. A tentativa inicial com `--offline` falhou porque `lint-gradle:32.5.1` não estava no cache; a execução acima baixou a ferramenta e concluiu. Validação manual de autorização no emulador permanece pendente, assim como verificação em APIs anteriores.

## 4. Implementar a consulta Android

- [x] Criar `AndroidUsageRepository`, implementando o contrato.
- [x] Validar período, verificar acesso e tratar falhas durante a operação.
- [x] Usar inicialmente `queryAndAggregateUsageStats(inicio, fim)` e `totalTimeInForeground`.
- [x] Executar a consulta fora da thread principal, pelo ViewModel em `Dispatchers.IO`.
- [x] Converter resultados para os modelos do projeto.
- [x] Resolver nomes quando disponíveis; usar pacote como alternativa, sem exigir acesso amplo à lista de apps.
- [x] Ordenar por duração decrescente e documentar filtros, inclusive para duração zero.
- [x] Não interpretar ausência de registros como prova de uso zero ou como confirmação de acesso autorizado.
- [x] Documentar as limitações dos intervalos agregados.
- [ ] Validar a leitura real no emulador; testes locais usam funções controladas, sem leitura do Android.

**Conclusão:** dados reais estruturados e estados explícitos, sem depender de componentes visuais.

**Limitação:** o Android pode expandir o período solicitado para seus intervalos de agregação. Não prometer medição exata de uma sessão ou recorte temporal estrito. Desde 26/11, `queryEvents` também fornece entradas observadas; isso não altera a duração agregada nem reconstrói sessões completas.

**Contrato aplicado:** o repositório retorna apenas pacotes com `foregroundTimeMs > 0`, em ordem decrescente, com desempate pelo pacote. Não aplica top 10 nem exclui aplicativos de sistema ou o próprio FluIA. Mantém milissegundos no modelo; nomes indisponíveis usam o pacote como alternativa. Confere autorização antes e depois da leitura e distingue sucesso vazio de indisponibilidade do serviço/usuário bloqueado. Não armazena nem transmite o relatório.

## 5. Conectar botão e lista

- [x] Criar tela Compose e `ViewModel` simples para controlar os estados.
- [x] Conectar tela → ViewModel → UsageRepository → UsageStatsManager.
- [x] Usar inicialmente o início do dia no fuso local até o momento da consulta.
- [x] Adicionar seleção de Hoje, últimas 24h, últimas 72h e últimos 7 dias (168h), com cálculo comum reutilizável pela futura integração.
- [ ] Validar manualmente o seletor e os resultados dos quatro períodos no emulador.
- [x] Exibir período solicitado, instante da consulta e ressalva sobre agregação.
- [x] Adicionar **Consultar uso**, acionando leitura por ação do usuário.
- [x] Exibir carregamento e impedir consultas simultâneas pelo botão.
- [x] Listar nome, pacote e duração formatada por aplicativo.
- [x] Exibir nome (ou pacote quando indisponível) e duração lado a lado; tocar na linha expande nome completo, pacote e categoria opcional do Android.
- [ ] Validar manualmente expansão/recolhimento, nomes longos, fonte ampliada e categoria no emulador.
- [x] Exibir mensagens para acesso pendente, ausência de registros e erro.
- [x] Identificar explicitamente relatórios simulados quando fornecidos à tela; o app está conectado ao repositório real.
- [ ] Validar manualmente lista, atualização, rotação e retorno após revogação no emulador.

**Conclusão:** após autorizar o acesso, a pessoa toca no botão e recebe resultados ou uma mensagem adequada.

### Como acompanhar esta implementação

**Atualização de 24/11/2026:** `usage/UsagePeriods.kt` centraliza `UsagePeriodPreset.resolve(now, zone)`. Hoje é meia-noite local até agora; os outros presets são janelas móveis de 24, 72 e 168 horas, sem confundir a semana móvel com a semana civil anterior. O instante de referência é capturado no clique. Trocar a seleção limpa o resultado anterior e não coleta dados; durante uma leitura a seleção fica desabilitada. `UsageRepository.queryUsage(UsagePeriod)` continua aceitando início/fim personalizados, sem UI ou ViewModel. O seletor não muda a limitação de precisão dos agregados Android.

Guia da conexão com Python: [INTEGRACAO_AGENTES.md](INTEGRACAO_AGENTES.md). Inclui API Kotlin, JSON local, regras da contagem observada e exemplos de integração. HTTP é somente uma alternativa para agentes externos. Ponte de runtime/rede e reconstrução de sessões completas ainda não estão implementadas.

1. `usage/AndroidUsageRepository.kt` conecta os serviços reais ao contrato. Seu construtor interno permite testar a lógica sem acessar dados do aparelho.
2. `usage/UsagePresentation.kt` calcula o período no fuso local e formata durações; inclui tratamento de meia-noite e horário de verão.
3. `usage/UsageViewModel.kt` controla carregamento e resultado em memória. A leitura ocorre em IO, o botão não dispara consultas simultâneas e a perda de autorização cancela o trabalho e limpa o estado. O ViewModel sobrevive à rotação, sem persistir dados em disco.
4. `ui/UsageHomeScreen.kt` apresenta metadados, origem, avisos e lista com `LazyColumn`. Não chama a API Android diretamente.
5. `MainActivity.kt` injeta o repositório real no ViewModel e mantém o fluxo de autorização.

Dependências: `lifecycle-viewmodel-ktx` 2.11.0 declarado explicitamente para o ViewModel e seu escopo (já estava presente transitivamente); `kotlinx-coroutines-test` 1.9.0 adicionado somente aos testes para controlar carregamento e cancelamento. Sem framework de injeção ou biblioteca de rede.

**Atualização visual de 18/11/2026:** cada resultado ocupa uma linha com nome e duração; o pacote substitui o nome quando indisponível. `UsageAppRow` usa estado de expansão por pacote e mostra nome completo, pacote e categoria ao toque, sem fazer nova coleta. Inclui ação/estado para leitores de tela e Preview com exemplos fictícios. A categoria opcional `AppUsage.category` recebe o título localizado de `ApplicationInfo.getCategoryTitle`, disponível desde API 26. Não vem do UsageStatsManager nem é inferida pelo FluIA. Categoria indefinida ou metadados inacessíveis aparecem como **Não informada ou indisponível**; a categoria não determina se o uso está alinhado à rotina do usuário.

### Roteiro de validação manual da consulta (pendente)

1. Sincronizar o Gradle e executar pelo Run do Android Studio no Pixel 6 Pro API 37.0.
2. Com acesso autorizado, tocar em **Consultar uso**. Conferir carregamento, período, origem Android e lista ou mensagem de ausência de registros.
   Repetir para Hoje, últimas 24h, últimas 72h e últimos 7 dias; conferir os limites solicitados e que trocar a seleção limpa a lista antes da nova consulta.
3. Usar algum aplicativo do emulador, voltar ao FluIA e consultar novamente. Pode haver atraso na atualização; não exigir igualdade imediata com um cronômetro.
4. Conferir nomes/pacotes e ordenação; o identificador do pacote é uma alternativa esperada quando o Android não expõe o nome.
5. Rotacionar durante ou após a consulta: a consulta não deve ser duplicada e o resultado deve permanecer na mesma instância do ViewModel.
6. Revogar acesso em **Gerenciar acesso ao uso** e voltar: a tela de autorização deve reaparecer. Ao autorizar novamente, o relatório antigo não deve reaparecer sem nova consulta.

Não publicar capturas, relatórios ou logs com histórico pessoal. O assistente não executou consultas ao emulador.

### Validação local das etapas 4 e 5

Executado pelo assistente em 17/11/2026, na pasta `android`:

```sh
env JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline
```

Resultado final: **BUILD SUCCESSFUL**, APK gerado e **19 testes passaram, sem falhas**: 6 de contrato, 5 do repositório com funções controladas, 3 de datas/formatação, 4 de estados/cancelamento do ViewModel e 1 do template. Antes dessa execução, o comando sem `--offline` baixou as dependências necessárias. Ambiente e versões base permanecem os registrados na etapa 2; dependências adicionais estão justificadas acima.

Lint concluiu sem erros bloqueantes, com avisos de label redundante e cores não usadas do template, além de sugestões de atualização de versões (incluindo a biblioteca de testes de coroutines). Essas sugestões não foram aplicadas nesta etapa. Não foram executados testes E2E nem coleta real pelo assistente. Resultados locais não comprovam exatidão dos agregados nem funcionamento nas diferentes versões do Android.

## 6. Verificar e documentar

### Exportação JSON — incremento de 26/11/2026

- [x] Adicionar `UsageResult.toJson()` e `UsageRepository.queryUsageJson(period)` com schema versionado, datas UTC, unidades explícitas e nulls preservados.
- [x] Consultar eventos da janela e calcular entradas por sequência de pacotes; ignorar retomadas consecutivas do mesmo pacote e reiniciar a sequência em barreiras de tela/bloqueio (API 28+) e reinício/desligamento (API 29+).
- [x] Incluir categoria, último uso agregado, primeira entrada observada e contagem observada; marcar cobertura desconhecida e eventos indisponíveis separadamente.
- [x] Oferecer **Ver JSON / Copiar JSON**, sem nova consulta ou envio automático.
- [ ] Validar no emulador visualização, cópia, categorias ausentes, janela sem eventos e revogação; não presumir correspondência exata com `appLaunchCount` do ADB.

Arquivos didáticos: `UsageEventSummary.kt` define a heurística, `AndroidUsageRepository.kt` lê e combina fontes e `UsageJson.kt` serializa. A produção usa `org.json` já fornecido pelo Android. Apenas os testes JVM adicionam `org.json:json:20240303`, pois os stubs do SDK não executam a serialização real. Os testes não leem dados pessoais.

Validação em 26/11/2026: `JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline` concluiu com **BUILD SUCCESSFUL** e **31 testes, zero falhas**. A primeira execução sem `--offline` baixou a dependência de testes. Lint sem erros bloqueantes; permanecem avisos de template, sugestões de atualização e falso positivo de ortografia para “momento”. O ajuste de compatibilidade dos eventos removeu os avisos de API 28/29. Não executados E2E nem consulta/cópia no dispositivo pelo assistente.

### Testes unitários e verificações locais

- [x] Testar período inválido e duração negativa; preservar precisão em milissegundos.
- [x] Testar ordenação e filtros, incluindo preservação de mais de dez resultados.
- [x] Testar formatação de duração, incluindo zero e valores acima de uma hora.
- [x] Testar estados com repositório simulado: sucesso, vazio, acesso negado e erro, além de duplo clique e cancelamento.
- [x] Executar compilação e lint das etapas 4 e 5, registrando resultados.

### Validação manual

- [ ] Verificar acesso concedido, recusado e revogado.
- [ ] Verificar ausência de registros e erros quando reproduzíveis.
- [ ] Usar aplicativos e consultar novamente; registrar comportamento observado, atrasos e diferenças.
- [ ] Confirmar que os dados ficam em memória até ação explícita de copiar JSON; a cópia os coloca na área de transferência do sistema.

### Documentação

- [x] Documentar como abrir, compilar e executar a versão atual.
- [x] Registrar ambiente, versões, comandos efetivamente executados e resultados.
- [x] Documentar contrato, unidades, período, filtros e limitações.
- [x] Separar resultados de testes simulados da validação real no aparelho, ainda pendente para a consulta.
- [x] Atualizar este checklist com pendências e evidências, sem dados pessoais; continuar atualizando nas próximas etapas.

**Conclusão:** demonstração reproduzível com limites conhecidos. Não implementar testes E2E nesta etapa.

## 7. Planejar a integração com agentes e o monitor

Monitor de sessões implementado em 26/11; sem transmissão automática de telemetria e sem promessa de observação ininterrupta.

- [ ] Definir onde os agentes executarão e o contrato de comunicação com o Android: formato, unidades, timestamps, erros e versão do schema.
- [x] Definir sessão de estudo editável: objetivo, duração, pacotes permitidos e limite de minutos fora da lista.
- [x] Consultar `queryEvents` na janela da sessão a cada aproximadamente 15 segundos, sem somar totais diários.
- [ ] Avaliar execução em segundo plano nas versões Android suportadas, consumo de bateria e comportamento com o app fechado. Não prometer observação ininterrupta antes dessa validação.
- [x] Implementar início e encerramento explícitos, notificação persistente e interrupção por perda de acesso; validar no emulador. Pausa/retomada da mesma sessão fica para depois.
- [x] Reter somente o último resumo, em diretório privado sem backup, com exclusão pelo usuário; não transmitir automaticamente.
- [x] Manter monitor, regras e tela separados. Reutilizar o verificador de acesso; usar um leitor de eventos próprio, pois os agregados de `UsageRepository` não delimitam exatamente uma sessão.

**Conclusão futura:** estratégia documentada e validável para conectar a fonte Android aos agentes e acompanhar a rotina definida pelo usuário.

## Limites da primeira demonstração

- A demonstração original tinha apenas consultas manuais. A etapa 7 agora adiciona sessões explícitas com coleta periódica e persistência local do último resumo; não há envio automático de telemetria.
- Não incluir dados pessoais de uso ou capturas sensíveis no Git.
- Manter implementação simples; justificar qualquer dependência adicional.
- Integração com agentes Python e transporte de dados, possivelmente JSON, serão planejados depois. A interface Kotlin não é diretamente acessível por agentes Python externos ao app.
- Esta API local, isoladamente, não comprova o atendimento ao requisito acadêmico de APIs externas e colaboração entre agentes.
- Tempo elevado de uso não será apresentado como diagnóstico ou prejuízo automático.

## Registro de progresso

| Data | Evidência / alteração | Pendências |
| --- | --- | --- |
| 17/11/2026 | Arquivos inspecionados: Kotlin DSL, Compose, pacote e SDK mínimo. Pasta renomeada para `android`; branch `androidAPI` confirmada. | Compilação e execução não verificadas pelo assistente. |
| 17/11/2026 | Plano criado; testes E2E excluídos por solicitação do usuário. | Implementação do acesso e da consulta ainda não iniciada. |
| 17/11/2026 | Configurados ignores da raiz e do Android. Usuário confirmou projeto aberto no Android Studio. Registrado objetivo de interface para agentes e futuro monitor de rotina. | Sincronização, compilação e estratégia do monitor ainda pendentes. |
| 17/11/2026 | Usuário confirmou sync, primeira build e execução no Pixel 6 Pro API 37.0. Implementado contrato e repositório simulado comentados; build e testes unitários locais passaram. Configurações `.idea` da pasta antiga também ignoradas, sem excluir arquivos. | Próxima etapa: acesso especial do Android. Consulta real, tela e monitor ainda não implementados. |
| 17/11/2026 | Implementada tela de autorização, verificação com AppOpsManager e retorno via onResume. Build, sete testes unitários e lint concluíram. | Validar concessão, recusa e revogação no emulador. Consulta real e monitor ainda não implementados. |
| 17/11/2026 | Após feedback do usuário, autorização passa a selecionar automaticamente a tela principal ao retornar das configurações ou reabrir o app. Revogação seleciona novamente a tela de autorização. | Validar manualmente a transição; tela principal ainda sem consulta de tempos. |
| 17/11/2026 | Usuário confirmou o funcionamento da transição automática após a correção. Build e testes unitários da correção também passaram. | Recusa, revogação e reabertura ainda sem confirmação específica. Próxima implementação: consulta real ao UsageStatsManager. |
| 17/11/2026 | Implementados repositório Android, consulta manual em IO, ViewModel e lista com origem/período/avisos. Build, 19 testes unitários e lint concluíram. | Validar leitura real, atualização, rotação e revogação no emulador. Monitor e integração com agentes ainda não implementados. |
| 18/11/2026 | Usuário aprovou o resultado anterior e solicitou lista linear expansível. Implementados nome/tempo lado a lado, detalhes ao toque e categoria opcional do Android. Mesmo comando de validação das etapas 4/5: build e 19 testes passaram; lint sem erros bloqueantes. Nenhuma dependência adicionada. | Validar nova apresentação e metadados no emulador; sem testes E2E nem leitura de dados pelo assistente. |
| 24/11/2026 | Implementados quatro períodos selecionáveis e resolução reutilizável. Criado INTEGRACAO_AGENTES.md. Executado o comando de build/testes/lint da seção 4/5 com `--offline`: sucesso, 23 testes sem falhas e lint sem erros bloqueantes (avisos de template/versões). Exemplos Python/JSON verificados apenas quanto à sintaxe. Nenhuma dependência adicionada. | Validar seletor no emulador. API HTTP e transporte Python–Android são propostas; precisão por sessão exige outra implementação. |
| 26/11/2026 | Implementado JSON local com metadados, totais, categoria, último uso e entradas observadas; visualização e cópia explícita. Build, 31 testes e lint concluídos. Guia atualizado para chamada interna sem HTTP. | Validar eventos e copiar JSON no emulador. Contagem é heurística, não lançamentos exatos; reconstrução de sessões e monitor contínuo não implementados. |

## Chat inicial — 26/11/2026

- [x] Inspecionar branches remotas sem trocar a branch `androidAPI` nem sobrescrever as alterações locais.
- [x] Abrir no chat, mantendo a tela de uso acessível por sete toques no título FluIA.
- [x] Separar autorização de uso da navegação principal e permitir retorno ao chat.
- [x] Adaptar o agente de ação para um serviço Python local, com RAG opcional e indicação de modo/fontes.
- [x] Testar contrato, falha de conexão e gesto de acesso com dados sintéticos.
- [x] Verificar resposta do adaptador com Ollama local usando mensagem fictícia.
- [ ] Validar visualmente chat, rotação e retorno da tela técnica no emulador.
- [x] Preparar ambiente RAG e verificar recuperação real com a base selecionada (27/11).
- [ ] Avaliar fundamentação e fidelidade das recomendações com casos revisados.
- [x] Definir contrato local de sessão/metas e implementar monitor Kotlin independente do chat.
- [ ] Integrar ferramentas dos agentes ao contrato local, com confirmação das alterações e envio explícito de dados.

Execução e análise das branches: [guia do chat](../chat_service/README.md). O serviço atual recebe texto; não implementa o transporte de estatísticas proposto no guia de agentes.

## Configuração e monitor — 26/11/2026

- [x] Mapear ferramentas da branch `Agente_Acao@0832d05` e implementar notificações, consulta do objetivo como tarefa e histórico por pacote no Android.
- [x] Adicionar botões independentes na tela secreta e retorno JSON explícito.
- [x] Criar ponte loopback debug por ADB/token e adaptador Python para substituir os mocks.
- [x] Detectar versão antiga do serviço de chat que ignora contexto.
- [x] Verificar build/lint, 52 testes Android e 15 Python, incluindo token inválido, requisição truncada, parâmetros incorretos e ponte antiga.
- [ ] Validar botões/notificações, histórico e ponte ADB no aparelho; não considerar mocks de teste como validação real.

- [ ] **Melhoria solicitada: substituir o campo de pacotes por uma lista clicável de aplicativos para selecionar os permitidos.** Manter pacote como identificador interno; implementar depois.
- [x] Incluir contexto de foco atualizado em cada mensagem, sem toggle, conforme solicitado; não exportar eventos ou uso por pacote.
- [x] Tratar Estudar Python como configuração inicial efetiva, preservando personalizações e sem iniciar o monitor automaticamente.
- [x] Simplificar loading para “Consultando o agente…”.
- [x] Responder consultas diretas de estado com a regra do monitor e distinguir falta de dados, leitura antiga, acesso revogado e sessão não ativa.
- [ ] Validar no emulador a conversa com contexto após reiniciar o serviço Python e atualizar o APK.

- [x] Adaptar a separação dos antigos `configuracao.json` e `uso.json`, usando pacotes e unidades explícitas.
- [x] Oferecer base editável para estudar Python, Docs, Drive e Pydroid, sem presumir instalação.
- [x] Persistir configuração e último resumo em `noBackupFilesDir/focus`, com escrita atômica por arquivo.
- [x] Monitorar a sessão em serviço Kotlin visível, com notificação e ação Encerrar.
- [x] Emitir no máximo um aviso quando o tempo observado fora da lista ultrapassar o limite.
- [x] Permitir apagar o último uso e preparar o objetivo no rascunho do chat, sem anexar estatísticas.
- [x] Executar build, 43 testes unitários Android e lint sem erros bloqueantes; casos novos usam eventos sintéticos.
- [ ] Validar no emulador: permissões, persistência, troca de apps, aviso, encerramento, revogação e morte do processo.
- [ ] Avaliar precisão e consumo de bateria em aparelho real. Não considerar o monitor validado apenas pelos testes locais.

Detalhes, schema e limitações em [INTEGRACAO_AGENTES.md](INTEGRACAO_AGENTES.md#configuração-e-monitor-kotlin--26112026).

## Referências

- [UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager)
- [UsageStats](https://developer.android.com/reference/android/app/usage/UsageStats)
- [AppOpsManager](https://developer.android.com/reference/android/app/AppOpsManager)
- [ApplicationInfo: categoria e título localizado](https://developer.android.com/reference/android/content/pm/ApplicationInfo#getCategoryTitle(android.content.Context,%20int))
- [Configuração de acesso ao uso](https://developer.android.com/reference/android/provider/Settings#ACTION_USAGE_ACCESS_SETTINGS)

### Integração RAG — 27/11/2026

- [x] Importar componentes de Agente_Acao@cb66212 com registro de origem.
- [x] Usar busca híbrida e motor de decisão no chat, sem mocks em falhas.
- [x] Disponibilizar ferramentas reais somente com ponte/token configurados.
- [x] Preparação explícita do índice e respostas com IDs/fontes recuperados.
- [ ] Avaliar relevância/fidelidade em conjunto de perguntas revisadas pela equipe.
- [ ] Integrar contratos do analista/rede neural; não confundir meta diária e sessão.
