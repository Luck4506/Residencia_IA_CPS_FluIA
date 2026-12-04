# Perfil inicial — progresso e continuidade

Atualizado em 03/12/2026. Incremento Android + contrato preparatório do backend.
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
- [x] Backend possui contrato autenticado `POST /recommendations/initial`. Ainda devolve `unavailable`, `agent_pipeline_not_connected` e lista vazia: não chama agentes nem inventa cards.
- [x] Docker inclui o módulo novo do contrato nos dois modos de execução.

O Cursor contribuiu com a coleta, testes e contrato do backend. A consolidação manteve esses componentes e restaurou navegação/edição e a distinção entre conclusão do perfil e coleta pendente.

## Limitações conhecidas e próximos incrementos

- [ ] Inspecionar visualmente o APK no aparelho, com fonte ampliada, tema escuro, rotação e retomada. Não houve execução instrumentada/E2E nesta etapa.
- [ ] O snapshot é uma consulta agregada do intervalo inteiro, NÃO uma série com cada dia separado. Implementar hoje + dias separados quando necessário, preservando a imprecisão do Android e evitando dupla contagem.
- [ ] Definir atualização/validade do snapshot inicial: por enquanto o snapshot pronto é reutilizado, não representa consulta sempre atual. Tratar retenção e exclusão específica do snapshot em Privacidade.
- [ ] Refinar recuperação de perfil/arquivo corrompido (a tela informa erro e permite tentar novamente/voltar; não apaga silenciosamente).
- [ ] Selecionar apps específicos por lista clicável; esta primeira versão pergunta apenas finalidade/necessidade e não define allowlist de pacotes.
- [x] Consentimento + POST de perfil/snapshot já coletados (`RecommendationsViewModel`).
- [x] Pipeline Analista→Ação→revisão em `/recommendations/initial` (orientação sem exigir excesso).
- [x] Cards remotos com origem/fontes/descarte e atalhos (`actionTarget` / tool local).
- [x] v2 aplicar meta com confirmação (`applyConfig` + diálogo).
- [x] `/recommendations/session` só propõe com excesso; gatilho do usuário removido da Início.
- [x] Monitor dispara análise de sessão ao cruzar o limite (uma vez por sessão); botão manual só na área técnica (debug).
- [x] Consentimento de análise remota na tela de Permissões (mesmo `PermissionStatusCard` das demais autorizações), não na Início.
- [x] Início auto-carrega sugestão com login+consentimento; botão renomeado para “Pedir sugestão”.
- [ ] **Revisar:** o botão “Pedir sugestão” permanece para o usuário, só para dev, ou some após o auto-load? Se ficar para o usuário, definir cooldown/rate-limit para não spammar o backend.
- [ ] Resolver autenticação de convidado para análise remota; não colocar segredo compartilhado no APK.
- [ ] Banco remoto/vinculação persistente de perfil a login: etapa posterior, por decisão do time.

As preferências declaradas ainda não alteram metas, pausas, apps permitidos ou notificações do monitor. A Início mostra cards remotos quando o pipeline responde; a regra local (`Suggestion.kt`) permanece como fallback/ilustração.

## Arquivos principais

- `app/src/main/java/com/fluia/fluiagent/profile/`: questionário, codec, armazenamento e coleta local.
- `app/src/main/java/com/fluia/fluiagent/ui/ProfileOnboardingScreen.kt`: conversa guiada.
- `app/src/main/java/com/fluia/fluiagent/ui/FluiaApp.kt`: navegação e Privacidade.
- `app/src/test/java/com/fluia/fluiagent/profile/`: contratos de perfil, período e coleta.
- `../chat_service/recommendations_contract.py` e testes: envelope futuro, sem inferência.
- `../HANDOVER_FLUIA_SESSAO.md`: handoff detalhado local (ignorado pelo Git); este plano é o registro compartilhado.

## Verificação

Comandos: `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline` em `android/`; `chat_service/.venv/bin/python -B -m unittest discover -s chat_service -q` na raiz. Testes usam fixtures; não coletam dados do aparelho nem chamam Gemini. Resultado final e distribuição serão registrados ao concluir.

Verificação local concluída: 77 testes JVM e 63 testes Python passaram; APK debug compilado; lint sem erros e com 26 avisos. Dados e chamadas dos testes são sintéticos. Distribuição usa o workflow Android do fork pessoal; conferir o run correspondente ao commit para o APK instalável com assinatura/versionCode de homologação.

Publicação: commit inicial `20df845` enviado à `androidAPI` do upstream e fork pessoal. A CI do backend passou. O primeiro workflow Android (`47252829502`) falhou ao resolver o plugin Foojay antes de compilar. Removido esse resolver não utilizado: Android Studio/CI já fornecem o JDK. O APK local para o emulador usa explicitamente o endpoint HTTPS Railway e versionName `1.1-onboarding`; o Firebase mantém a numeração própria da CI.
