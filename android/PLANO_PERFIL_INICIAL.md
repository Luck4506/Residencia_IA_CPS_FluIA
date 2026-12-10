# Perfil inicial — progresso e continuidade

Atualizado em 07/12/2026. Onboarding, recomendações remotas e correções de integração.
Referência visual: `fluia_ui_design_system/3c._chat_inicial/tela de chat.png`.

## Pronto neste incremento

- [x] Sete perguntas fechadas em conversa guiada, com opções clicáveis, progresso, voltar e edição das respostas anteriores.
- [x] Entrada após login/convidado e etapa de permissões; quem já passou pelas permissões preenche o perfil na próxima entrada. “Depois” permite adiar; não marca como concluído.
- [x] Salvar cada resposta localmente e retomar rascunho após fechar o app.
- [x] Perfil JSON versionado, escrita atômica e armazenamento privado fora do backup.
- [x] Arquivos separados por UID Firebase ou convidado, sem associação automática entre eles. Nenhum perfil é enviado ao Firebase.
- [x] Privacidade → Revisar ou excluir meu perfil. Exclusão afeta respostas, não metas ou histórico de uso.
- [x] Permitir seguir sem acesso ao uso; não inventar dados nem exigir essa permissão para responder.
- [x] Coleta local em paralelo ao questionário, quando autorizada: intervalo agregado de hoje + sete dias calendário anteriores. Snapshot separado, com origem/precisão/janela preservadas no JSON de uso.
- [x] Concluir aguarda a coleta em andamento; é possível usar “Depois” para sair. Sem permissão ou em falha, o perfil pode ser salvo sem histórico.
- [x] Revalidar permissão antes de reaproveitar snapshot pronto; teste de revogação.
- [x] Backend possui `POST /recommendations/initial` autenticado: síntese factual determinística → Ação/RAG → checagem estrutural de citações. Sem evidência, retorna indisponível e lista vazia.
- [x] Docker inclui o módulo novo do contrato nos dois modos de execução.

O Cursor contribuiu com a coleta, testes e contrato do backend. A consolidação manteve esses componentes e restaurou navegação/edição e a distinção entre conclusão do perfil e coleta pendente.

## Limitações conhecidas e próximos incrementos

- [ ] Inspecionar visualmente o APK no aparelho, com fonte ampliada, tema escuro, rotação e retomada. Não houve execução instrumentada/E2E nesta etapa.
- [ ] O snapshot é uma consulta agregada do intervalo inteiro, NÃO uma série com cada dia separado. Implementar hoje + dias separados quando necessário, preservando a imprecisão do Android e evitando dupla contagem.
- [ ] Definir atualização/validade do snapshot inicial: por enquanto o snapshot pronto é reutilizado, não representa consulta sempre atual. Tratar retenção e exclusão específica do snapshot em Privacidade.
- [ ] Refinar recuperação de perfil/arquivo corrompido (a tela informa erro e permite tentar novamente/voltar; não apaga silenciosamente).
- [ ] Selecionar apps específicos por lista clicável; esta primeira versão pergunta apenas finalidade/necessidade e não define allowlist de pacotes.
- [x] Consentimento + POST de perfil/snapshot já coletados (`RecommendationsViewModel`).
- [x] Orientação inicial sem exigir excesso, usando Ação/RAG. A síntese e checagem atuais são Python determinístico; não representam integração completa do Agente Analista da outra branch.
- [x] Cards remotos com origem/fontes/descarte e atalhos (`actionTarget` / tool local).
- [x] UI suporta confirmação de `applyConfig`; o backend não gera meta numérica sem escolha do usuário. Atalho `GOALS` abre a configuração.
- [x] `/recommendations/session` só propõe com excesso; gatilho do usuário removido da Início.
- [x] Com a Activity aberta, eventos do monitor podem disparar análise ao ultrapassar o limite. Sucesso encerra tentativas; falhas permitem até três tentativas, separadas por um minuto. Botão manual na área técnica.
- [x] Consentimento de análise remota na tela de Permissões (mesmo `PermissionStatusCard` das demais autorizações), não na Início.
- [x] Início auto-carrega sugestão com login+consentimento; botão renomeado para “Pedir sugestão”.
- [x] “Pedir sugestão” permanece disponível com intervalo local de um minuto após sugestão recebida e salva com sucesso; falhas permitem nova tentativa manual imediata. O backend mantém seu rate-limit.
- [ ] Resolver autenticação de convidado para análise remota; não colocar segredo compartilhado no APK.
- [ ] Banco remoto/vinculação persistente de perfil a login: etapa posterior, por decisão do time.

As preferências declaradas ainda não alteram metas, pausas, apps permitidos ou notificações do monitor. A Início mostra cards remotos quando o pipeline responde; a regra local (`Suggestion.kt`) permanece como fallback/ilustração.

## Arquivos principais

- `app/src/main/java/com/fluia/fluiagent/profile/`: questionário, codec, armazenamento e coleta local.
- `app/src/main/java/com/fluia/fluiagent/ui/ProfileOnboardingScreen.kt`: conversa guiada.
- `app/src/main/java/com/fluia/fluiagent/ui/FluiaApp.kt`: navegação e Privacidade.
- `app/src/test/java/com/fluia/fluiagent/profile/`: contratos de perfil, período e coleta.
- `../chat_service/recommendations_contract.py`, `recommendations_pipeline.py`, `analyst_input.py` e testes: contratos, validade da sessão e integração Ação/RAG.
- `../HANDOVER_FLUIA_SESSAO.md`: handoff detalhado local (ignorado pelo Git); este plano é o registro compartilhado.

## Verificação

Comandos: `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline` em `android/`; `chat_service/.venv/bin/python -B -m unittest discover -s chat_service -q` na raiz. Testes usam fixtures; não coletam dados do aparelho nem chamam Gemini. Resultado final e distribuição serão registrados ao concluir.

Verificação local concluída: 77 testes JVM e 63 testes Python passaram; APK debug compilado; lint sem erros e com 26 avisos. Dados e chamadas dos testes são sintéticos. Distribuição usa o workflow Android do fork pessoal; conferir o run correspondente ao commit para o APK instalável com assinatura/versionCode de homologação.

Publicação: commit inicial `20df845` enviado à `androidAPI` do upstream e fork pessoal. A CI do backend passou. O primeiro workflow Android (`47252829502`) falhou ao resolver o plugin Foojay antes de compilar. Removido esse resolver não utilizado: Android Studio/CI já fornecem o JDK. O APK local para o emulador usa explicitamente o endpoint HTTPS Railway e versionName `1.1-onboarding`; o Firebase mantém a numeração própria da CI.

## Correções de integração — 04/12/2026

- [x] Troca de escopo cancela os jobs e limpa imediatamente os cards e ações pendentes; revogar consentimento invalida respostas em andamento. A credencial Firebase é capturada antes do envio, sem fallback para token técnico. Cancelamento não recolhe dados já enviados ao servidor.
- [x] Uma resposta inicial é descartada se o perfil tiver sido alterado/excluído durante a chamada. Persistência usa o escopo capturado, nunca a conta presente no momento da resposta.
- [x] Sessão exige estado ativo, acesso ao uso, eventos, relógio/duração consistentes e atualização de até 45 segundos, usando o relógio do servidor. Meta/limite são os da sessão iniciada, e excesso usa `>` como o monitor Kotlin.
- [x] Removidas meta automática de 120 minutos e respostas fictícias ao questionário no fluxo de sessão.
- [x] Instruções específicas são parâmetros de cada chamada do motor; não há mutação compartilhada entre `/chat`, onboarding e sessão. Teste concorrente verifica isolamento.
- [x] Janela e data da coleta acompanham a síntese do uso histórico. Resumos não prontos não fornecem apps ao prompt.
- [x] Docker inclui dependências da validação de sessão, inclusive no modo sem RAG.
- [x] Revisão semântica integrada localmente aos endpoints inicial/sessão: após a checagem estrutural, o Analista avalia pertinência, fundamentação e respeito ao perfil. Três aprovações são obrigatórias; falha ou reprovação não geram card. Aguarda publicação do backend; qualidade do julgamento com LLM real ainda precisa de avaliação.
- [x] Em 09/12, envio transferido para o serviço foreground do monitor, com credencial/consentimento e deduplicação persistente. Sem fila de replay: o endpoint exige sessão ativa e recente. Detalhes e limitações no README; o registro acima sobre dependência da Activity é histórico.
- [ ] Atualizar/inutilizar snapshots antigos automaticamente e invalidar cards persistidos ao editar o perfil (a proteção atual cobre a requisição em andamento). Não interpretar snapshot histórico como leitura atual.

Validação deste incremento: testes de contrato Python e JVM, compilação debug e lint locais. Nenhum teste E2E, envio real ao Gemini, coleta do aparelho ou validação científica. Não houve publicação/deploy neste incremento.

Resultado final de 04/12/2026: **82 testes JVM e 71 testes Python passaram**; APK debug compilado e lint sem erros, com 27 avisos. `git diff --check` sem problemas de whitespace. Não foi instalado outro APK nem executado commit/push nesta etapa.

## Revisão semântica — 07/12/2026

- Núcleo compartilhado: `rag_agente_acao/agente/revisao_semantica.py`, adaptado dos critérios existentes do Analista em `integracao/agentes@7d0655f`.
- Integração local: `chat_service/recommendations_pipeline.py` usa o mesmo cliente/modelo autorizado da Ação, com prompt independente e uma chamada adicional. Sem perfil fictício, sem loop de reformulação ou execução de ferramentas. Gemini agora valida booleanos estritamente.
- PR dos agentes: [#1 — revisar sugestões com contexto real](https://github.com/Luck4506/Residencia_IA_CPS_FluIA/pull/1), base `integracao/agentes`, commit `93b5f86`, autoria pessoal `nicholasborba@gmail.com`. Inclui o núcleo, entrada pública no Analista, testes e documentação; não inclui mudanças Android/backend locais.
- Validação local: **80 testes Python do backend**; na branch da PR, **47 testes e 17 subtestes**. Respostas simuladas verificam bloqueio/contratos; não comprovam fidelidade ou resistência a injeções da LLM real.
- A integração da `androidAPI` continua local, sem commit/push/deploy. As correções anteriores foram preservadas. Não houve nova instalação do APK.
- Próxima avaliação: casos revisados por humanos com evidência irrelevante, necessidade profissional, números inventados, confusão entre períodos e injeção em documento; medir recuperação e geração separadamente. Uma aprovação do Analista é falível.

## Publicação solicitada — 07/12/2026

Consolidação das correções Android e da revisão semântica para envio da `androidAPI`
ao upstream e ao fork pessoal que executa a distribuição Firebase. A PR #1 dos agentes
permanece aberta para revisão independente; esta publicação não a mescla.
Validações locais anteriores deste conjunto: 82 testes JVM, 80 testes Python, build
debug e lint sem erros (27 avisos). A CI deve confirmar a build do commit publicado.
No app, solicitar uma nova sugestão para avaliar o novo fluxo; cards persistidos não
são reavaliados automaticamente. A revisão semântica depende também do deploy do backend.

## Falha transitória e botão de nova sugestão — 07/12/2026

- O erro relatado foi `http_503:UNAVAILABLE`, gerado pelo Gemini e propagado pelo pipeline. `/health` respondeu normalmente durante a investigação; isso não comprova disponibilidade de inferência no provedor.
- Backend repete uma vez respostas HTTP 502/503/504, após um segundo e usando o orçamento restante da abertura de conexão. Aplica-se à recuperação por embeddings, geração e revisão. Não muda provedor/modelo, não pula RAG/revisão e não repete quota/autenticação/timeouts.
- O intervalo de 60 segundos agora só começa após sugestão recebida e salva com sucesso. Falhas HTTP, `unavailable`, perfil alterado e erro de persistência não impõem o intervalo. Repetição manual fica disponível; não há loop automático provocado pela recomposição da tela.
- Durante o intervalo, botão desabilitado em cor neutra com `Pedir sugestão (60s)` e contagem regressiva. Ao zerar, volta a habilitar. Relógio monotônico preserva o tempo decorrido em segundo plano; trocar de conta limpa o estado.
- 503 persistente continua possível por indisponibilidade externa. A interface explica o problema e permite tentar novamente; não inventa sugestão nem afirma que o provedor foi recuperado.
- Testes sintéticos cobrem recuperação 503→sucesso, limite de duas chamadas, falha persistente sanitizada, embeddings, ausência de repetição em quota/autenticação e término/reset do contador. Sem chamada real à LLM nesta validação.

Validação local deste ajuste: 84 testes JVM e 84 testes Python passaram; APK debug compilado; lint com 0 erros e 27 avisos. Publicação na `androidAPI` para nova build.

## Fallback Gemini 3.1 → 3.5 — 07/12/2026

Diagnóstico no Railway confirmou `http_503:UNAVAILABLE` com mensagem de high demand
no `gemini-3.1-flash-lite`. `gemini-2.5-flash-lite` indisponível para novas contas na
chave usada. Mitigação no adaptador: após o retry HTTP no mesmo modelo, se o
primário for 3.1 e a falha for 502/503/504, tenta uma vez `gemini-3.5-flash-lite`.
Documentado em `chat_service/README.md`. Não altera o APK.

## Ações coerentes com a sugestão e diagnóstico — 07/12/2026

- [x] CHUNK 03 verificado no pack: desativar notificações não essenciais, preservando as importantes. A ação é `NOTIFICATION_SETTINGS`, não enviar aviso.
- [x] Removida inferência de tool pela palavra “notificação” e preferência por avisos. Essa preferência não autoriza transformar qualquer recomendação em envio imediato.
- [x] Cards CHUNK 03 antigos e novos abrem “Configurar notificações”: guia breve, atalho para ajustes Android (com fallback) e atalho para metas do FluIA. Nenhuma configuração de terceiros é alterada automaticamente.
- [x] Ação de teste, quando presente em outros cards, chama-se “Simular aviso”, identifica o texto como simulação e usa alta importância. Respeita configurações do canal e Não perturbe; pop-up não é garantido.
- [x] Backend instrumentado por etapa com identificador técnico, sem conteúdo pessoal. Consulte a seção de diagnóstico em `chat_service/README.md`.
- [ ] Próxima prioridade proposta: sugestão → configuração guiada de objetivo/duração → seleção clicável de apps e contatos essenciais → confirmação explícita → início da sessão. Reaproveitar metas/monitor existentes e distinguir meta diária de sessão.
- [ ] Integrar essa configuração à conversa; esta entrega apenas encaminha às telas/ajustes existentes. Não há seleção de apps nem agendamento automático de silêncio de outros apps neste incremento.
- [ ] Definir como orientar Modos/Foco/Não perturbe em aparelhos diferentes, sem tratar todos os apps fora da lista como dispensáveis por padrão. Contatos de emergência/trabalho/família precisam de decisão do usuário.
- [ ] iOS: estudo de viabilidade separado para Screen Time/FamilyControls/DeviceActivity e seus entitlements; não presumir equivalência à coleta/exportação Android. TestFlight é candidato à distribuição de beta privado para o grupo, não implementação iniciada.

Validação deste incremento: 85 testes JVM e 92 testes Python passaram; build debug e lint sem erros. Testes sintéticos, sem inferência real nem confirmação de pop-up em aparelho.

## Origem das perguntas — conferência de 09/12/2026

A referência consultada foi a POC de HigorMelo1980 em `feat/mvp-fluia-00`,
`fluia_mvp_01_llm_ollama.py` (introduzido em `b768333`), função
`executar_etapa_2_checkin_8_perguntas`. O outro chat, “Criar app Android mínima”,
registra explicitamente a consulta à branch antes de propor o perfil inicial.

O original pede o nome **antes** das oito perguntas de check-in diário: horário
em que deixou o celular, qualidade do sono, exercício, tempo sentado, progresso
na meta noturna, energia, humor e sofrimento emocional persistente. Há respostas
abertas, escala e sim/não. O script usa inclusive o nome para construir um ID local.

O Android não reproduz esse formulário literalmente. O plano adaptou a ideia
para sete perguntas fechadas de perfil inicial: interrupções, prioridades, usos
essenciais, frequência percebida de aberturas por impulso, tipo de ajuda,
necessidades e preferência de notificações. Objetivos/preferências são mais
estáveis; sono, energia e humor foram considerados check-in posterior. A triagem
emocional não foi copiada nem apresentada como instrumento validado. Em 09/12,
algumas respostas passaram a aceitar múltiplas escolhas após feedback de uso.

O nome não havia sido incluído inicialmente no perfil Android. Em 10/12/2026, a
pergunta opcional *“Como você gostaria de ser chamado(a)?”* foi incorporada como
primeiro passo da conversa guiada (`totalProfileSteps = 8`: 1 pergunta opcional
de nome/apelido + 7 perguntas fechadas de rotina), com opção explícita *“Prefiro
não informar”* e edição na tela de revisão. O valor `preferredName` fica apenas
no `UserProfile` local (por escopo `account:{uid}` ou `guest`), nunca é enviado
em `POST /recommendations/initial` e alimenta prioritariamente a saudação da
tela `Início` (`homeGreeting`).

Formulação correta: “As perguntas partiram da POC do Higor e foram reformuladas
para o perfil inicial do app; não são as oito perguntas originais de check-in.”
