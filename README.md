# FluIA — Residência em IA

Aplicativo Android experimental e serviço de conversa do projeto FluIA.

## Agente RAG integrado — 27/11/2026

A ponte agora usa a recuperação híbrida e o motor de decisão de **Agente_Acao@cb66212**,
com ferramentas reais do Android quando a ponte técnica estiver ativada. RAG é o modo
padrão; não há fallback para dados simulados. Prepare o ambiente/índice e reinicie o
servidor conforme [chat_service/README.md](chat_service/README.md). A origem dos módulos
está em [rag_agente_acao/ORIGEM.md](rag_agente_acao/ORIGEM.md). A meta diária da interface
e a sessão de foco continuam separadas; analista e rede neural ainda não estão ligados.

## Interface Android — 26/11/2026

O design exportado do Stitch em `android/fluia_ui_design_system/` foi adaptado para Jetpack Compose, sem WebView ou dependências novas de interface. Os HTMLs originais foram preservados como referência.

No primeiro uso, a boas-vindas explica o app e pede, nesta ordem, acesso ao uso, notificações e, no Android que exige, rede local. A demonstração fica ativa por padrão. Um círculo roxo depois de FluIA indica esse modo; ele some quando a tela secreta troca para os dados do aparelho. A sugestão usa a consulta real quando ela existe e, sem isso, o exemplo da demonstração. Cores claras/escuras, cartões, espaçamento e hierarquia tipográfica seguem o export. As fontes remotas Red Hat Display/Commissioner não vieram no pacote: usamos a fonte sans-serif local do Android, sem requisições de fontes durante o uso.

### Comportamento e limites

- No modo Demonstração, resumo e gráficos são explicitamente fictícios (200 minutos no dia; média semanal inteira de 185 minutos). No modo Dados do aparelho, Início e Hábitos exibem somente relatórios Android, depois da autorização e do toque em **Consultar uso**. Trocar modo ou período não coleta dados; a troca de modo descarta a consulta anterior. Ausência de registros, falha ou recusa não são substituídas por exemplos nem apresentadas como uso zero.
- Objetivo, duração diária e pausa da meta atualizam a comparação. A meta demonstrativa permanece temporária. A **meta pessoal** é independente, começa sem configuração e pode ser salva, pausada ou excluída; usa escrita atômica em `noBackupFilesDir/daily-goal.json`. Todas as metas diárias se aplicam a todos os dias; lembretes e seleção de dias não foram ativados. O total real é uma soma de tempo em primeiro plano por aplicativo, com limitações de agregação do Android, e a comparação é aproximada. Não é uma medição exata de tempo de tela ou de uma sessão de foco.
- A aba Assistente no modo Dados do aparelho abre o chat existente diretamente. A consulta diária permanece local e não é anexada ao chat. O assistente demonstrativo usa texto ilustrativo, sem fingir uma resposta de LLM. A ação “Abrir assistente conectado” mantém o chat existente, seu tratamento de erro/permissão e o painel de foco. Ao enviar nesse chat, mensagens e contexto disponível da sessão seguem para a ponte no computador. Não foi realizada inferência como parte desta mudança visual.
- Privacidade permite limpar os dados consultados em memória, excluir a meta pessoal e acessar os controles de permissão e sessão de foco. Estatísticas diárias e sessão permanecem separadas. A confirmação de exclusão limpa somente as conversas locais em memória e a conversa ilustrativa; não promete apagar logs do servidor. O relatório de foco continua gerenciado no painel existente.
- A tela de fontes explica a falta de evidências na demonstração, sem inventar documento clicável ou referências. Integração de fontes reais no novo resumo permanece futura. A conexão de chat segue com o endereço do emulador: acesso ao agente a partir de um celular físico ainda requer configurar o transporte; consultar uso e salvar metas não dependem dele.
- Os estados técnicos de permissão, dados indisponíveis, carregamento e falha continuam nos componentes existentes. A prancha “Estados importantes” do export é referência de equipe, não uma aba do produto.

### Executar e verificar

Abra `android/` no Android Studio e execute a configuração `app`. O APK de desenvolvimento é gerado em `android/app/build/outputs/apk/debug/app-debug.apk`.

Na pasta `android/`:

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest --no-configuration-cache
```

O segundo comando exige um emulador ou dispositivo de teste. O Gradle usa a configuração de toolchain do projeto (Java 25). Foram usados o SDK/API 37, Gradle 9.6.0 e as dependências já declaradas. O teste `FluiaDesignTest` percorre a demonstração. `FluiaModesTest` usa relatórios sintéticos injetados para verificar consulta explícita, permissão/revogação, falha, ausência de dados, isolamento dos modos/metas e limites da barra inferior. Nenhum desses testes envia mensagens ou consulta estatísticas reais. Os testes unitários `DemoPresentationTest` verificam coerência dos totais e comparação com metas pausadas/alteradas.

Consulte também `android/INTEGRACAO_AGENTES.md`, `android/PLANO_USAGE_STATS.md` e `chat_service/README.md` para os componentes anteriores. Esta interface funcional não comprova eficácia comportamental nem qualidade dos modelos.

### Verificação executada

Em 26/11/2026: compilação debug concluída; 54 testes unitários aprovados; lint sem erros e com 19 avisos (dependências, recursos e sugestões de limpeza); dois testes instrumentados aprovados no Pixel 10 Pro/API 37, incluindo navegação, edição/pausa de meta, privacidade e restauração de estado. Boas-vindas, transparência e resumo também foram inspecionados visualmente no emulador. Sem consulta a estatísticas, início de monitor ou envio ao Ollama durante a validação.

### Correção da barra inferior

A `NavigationBar` ocupa o inset inferior do Android: o fundo dela chega até a borda e os rótulos ficam acima dos botões do sistema. O `Scaffold` não reserva esse espaço de novo. Nas telas sem essa barra, o conteúdo usa o mesmo inset uma única vez.

## Plano de conclusão — 01/12/2026

Este plano é incremental; não aprova migração integral. A PoC Flutter ficará em
branch própria. O Android e os experimentos originais serão preservados.

### Etapas e critérios de aceite

1. **Ambiente reproduzível e CI inicial.** Fixar Python e matriz JDK/Gradle/SDK;
   conferir instalação limpa em Linux e numa segunda máquina; separar dependências
   de treino/inferência; parametrizar endpoints. Automatizar testes Python,
   contratos, testes JVM, lint e APK. Aceite: checkout limpo reproduz os testes,
   sem arquivos pessoais, caches, pesos ou credenciais no Git.
2. **MLOps mínimo (prioridade).** Definir alvo não clínico, features, unidades,
   janelas, origem e disponibilidade na inferência. Auditar duplicatas/licenças;
   separar dados sintéticos/reais e participantes ou períodos antes do ajuste.
   Extrair preparação/treino/avaliação dos notebooks, sem coleta implícita.
   Comparar MLP, classe majoritária, regressão logística e regra geradora.
   Registrar F1 macro, acurácia balanceada, métricas por classe, matriz de confusão,
   curvas de perda/aprendizagem, convergência e limites. Preservar teste final.
   Aceite: outra pessoa reproduz um run com commit, dataset, seed, parâmetros,
   dependências e artefatos identificados. Acurácia de treino não aprova modelo.
3. **Versionamento e promoção.** Git para código/prompts/contratos; DVC para dados
   autorizados/corpus; MLflow para runs/modelos. Não duplicar pesos em dois sistemas.
   Manifesto associa hash do modelo, run, commit, schema, corpus, embedding e prompt.
   API carrega versão imutável do pipeline completo; promoção manual após avaliação;
   rollback testado. Treinamento nunca ocorre ao iniciar servidor ou atender chat.
4. **API e agentes.** Evoluir a ponte para FastAPI/Pydantic, preservando contratos e
   módulos RAG/Ollama. Integrar analista e MLP somente após conciliar schemas.
   Separar fatos, previsão, evidência e geração. Avaliar recuperação e geração
   separadamente, com paráfrases, contradições, ausência de evidência e injeção;
   revisão humana permanece explícita. Não presumir colaboração agentiva apenas
   pelo nome de funções. Aceite: integração testável sem Android e sem coleta.
5. **Homologação web e entrega.** Cliente web com contexto sintético visível;
   HTTPS, autenticação, isolamento, limites, mesma origem ou CORS restrito.
   Não publicar a ponte ADB: ações retornam ao Android e são autorizadas localmente.
   CI de PR usa mocks; avaliação real de LLM/treino é job separado, solicitado.
   Merge publica homologação; versão aprovada promove modelo. Aceite: todos acessam
   URL e conseguem distinguir demonstração, erro e resposta real.
6. **Monitoramento e privacidade.** Latência, erros, timeouts, versão, entradas
   inválidas e ausência de evidência; sem registrar conversas/telemetria por padrão.
   Definir retenção, exclusão, backup e restauração. Drift dispara investigação,
   não retreino automático. Confirmar mudança de destino antes de dados reais.
7. **Revamp visual e acessibilidade (camada final).** Reduzir textos, usar resumo
   com detalhes expansíveis e uma ação principal por tela. Rever claro/escuro,
   contraste, foco, teclado, leitor de tela, zoom e tamanhos de toque. Objetivo:
   WCAG 2.2 AA; texto normal >=4,5:1, grande >=3:1, componentes relevantes >=3:1;
   não usar somente cor. Testar 200% de texto, reflow, TalkBack e leitor de tela web.
   Preferir alvos de 48 unidades lógicas no mobile; auditar critérios web específicos.
   Aceite: checklist por tela com medições e revisão manual; não alegar conformidade
   apenas por usar Material. Corrigir bloqueios de acessibilidade desde a PoC.

### Serviços: decisão sugerida e alternativas

Preços consultados em 01/12/2026; confirmar no cadastro. Valores em USD, sem impostos.
Não foram criadas contas, contratados planos nem enviados dados nesta etapa.

| Opção | Uso inicial e limites | Evolução / decisão |
|---|---|---|
| MLflow + DVC em máquina do time | Sem mensalidade de SaaS; custo de hardware, energia e administração. SQLite e artefatos em volume persistente, acesso privado e backup | **Padrão inicial privado** se o plano gratuito hospedado não acomodar o time; migrar SQLite para PostgreSQL e artefatos para storage ao crescer |
| DagsHub Individual | Plano gratuito anuncia 20 GB, até 100 experimentos privados e até 2 colaboradores privados; não comercial. A tabela da mesma página diverge em armazenamento: confirmar limite efetivo | Melhor candidato a MLflow/DVC gerenciados gratuitos se limites atenderem. Não tornar dados públicos para contornar limites. Team anunciado a US$119/usuário/mês mensal: salto caro |
| Render | Frontend estático e API leve podem usar modalidades gratuitas; web service dorme após 15 min; não depender do filesystem efêmero para runs/modelos | Útil para demonstração; backend RAG/Ollama precisa orçamento de RAM/CPU e persistência, não prometer que cabe no gratuito |
| Hugging Face Spaces | Static gratuito; documentação consultada exige plano pago para criar Spaces Docker/Gradio, embora CPU Basic não tenha cobrança horária | Bom para demo de ML, mas não assumir backend dinâmico totalmente gratuito; revisar exposição do app e dados |
| Railway Hobby | Compromisso mínimo de US$5/mês, aplicado ao consumo; excedente cobrado | **Candidato de provedor único** para web/API, MLflow, banco e volumes. Configuração própria, não plataforma MLOps pronta; Ollama pode elevar muito custo. Orçar serviços e impor limite de gasto antes de ativar |
| Uma VM com Docker Compose | Custo depende do provedor/região/RAM; não há cotação validada aqui | Alternativa integrada: web, API, MLflow, volumes e Ollama na mesma VM se couberem. Mais administração e ponto único de falha; separar serviços quando necessário |

Recomendação: GitHub para revisão/CI; MLflow + DVC local privado ou DagsHub se
os limites privados atenderem; web estática e backend privado inicialmente.
Se o time aceitar mensalidade e desejar um provedor de execução, avaliar Railway
com medição real de RAM/latência do Ollama. US$5 não é orçamento para todo o sistema.
Não adotar Kubernetes, Airflow, feature store ou retreinamento automático agora.
Codespaces é opcional para desenvolver no navegador, com orçamento e auto-stop;
não substitui homologação permanente. Hospedagem grátis não garante SLA.

### Checklist manual de configuração

- [ ] Time: escolher responsável técnico, proprietário das contas, região, orçamento
      e quantidade de colaboradores; confirmar licenças e dados permitidos.
- [ ] Responsável: criar projeto privado no serviço escolhido; convidar membros com
      acessos individuais mínimos; habilitar MFA. Não compartilhar token único.
- [ ] MLOps: criar experimento MLflow; configurar tracking URI e credenciais fora do
      Git; configurar remote DVC privado e credenciais locais/CI; testar upload e
      recuperação usando somente fixture sintética. Validar quota e backup.
- [ ] ML: executar primeiro run completo; registrar origem e split dos dados;
      revisar métricas e limitações; aprovar explicitamente versão experimental.
- [ ] Infra: provisionar persistência, autenticação e HTTPS; configurar URL da API,
      destino Ollama e modelo/revisão. Nunca expor Ollama/MLflow abertamente.
- [ ] GitHub: cadastrar secrets e ambientes; limitar permissões dos workflows;
      habilitar checks de PR. Se aprovação de ambiente não existir no plano,
      usar promoção manual por PR revisado em vez de publicação automática.
- [ ] Deploy: publicar somente artefatos permitidos; verificar saúde, timeout,
      erro sem fallback, rollback e restauração do backup.
- [ ] Time: testar onboarding numa segunda máquina e acesso pela web; confirmar
      ausência de envio real automático e registrar validação Android separada.
- [ ] UX: inventariar telas e medir contraste antes/depois; teste com teclado,
      leitor de tela, texto ampliado e telas estreitas; registrar pendências.

### Fontes oficiais

- https://dagshub.com/pricing/
- https://render.com/docs/free
- https://huggingface.co/docs/hub/en/spaces-overview
- https://docs.railway.com/pricing
- https://mlflow.org/docs/latest/self-hosting
- https://doc.dvc.org/user-guide
- https://docs.github.com/en/billing/concepts/product-billing/github-codespaces
- https://www.w3.org/WAI/WCAG22/quickref/

### Continuidade — pequena entrega em 01/12/2026

- Plano de conclusão acima: commit `8e4a968` na `androidAPI`.
- PoC Flutter: commit `102de8b`, branch `codex/flutter-web-poc`, enviada ao origin.
  Seu README contém execução, testes e plano de paridade; não foi mesclada no Android.
- Na `androidAPI`, o chat agora recebe o endpoint via `BuildConfig.CHAT_URL`.
  Padrão preservado: `http://10.0.2.2:8765/chat`. Para compilar para uma API HTTPS:

  ```sh
  cd android
  ./gradlew :app:assembleDebug -PfluiaChatUrl=https://SEU_HOST/chat
  ```

  O parâmetro exige HTTPS, sem credenciais, query ou fragmento; somente o endereço
  HTTP original do emulador é aceito. Não flexibilizamos a segurança de rede.
  A URL fica no APK: nunca inserir tokens. Esta alteração não publica o backend,
  não habilita acesso pela LAN e não altera o destino de nenhum APK já instalado.
  Confirmar destino e consentimento antes de enviar conversas para servidor remoto.
- Próximo passo pequeno: CI para testes Python/Android com versões fixas. Depois,
  começar a etapa 2 de MLOps, definindo alvo/split antes de automatizar treinamento.
  API remota ainda precisa de HTTPS, autenticação, configuração e homologação.
- O ZIP `android/fluia_ui_design_system.zip` já estava não rastreado e foi preservado.
  Não adicionar automaticamente ao Git. Nenhuma coleta, treino ou notificação executada.
- Verificação desta alteração: `./gradlew :app:assembleDebug :app:testDebugUnitTest
  --offline` aprovado em 01/12/2026 com endpoint padrão. Não foi realizado teste
  de conexão HTTPS remota, instalação em aparelho ou teste instrumentado.

### Continuidade — CI Python inicial

- Adicionado `.github/workflows/backend-tests.yml`: pushes em `androidAPI`/`main`,
  pull requests e disparo manual; Ubuntu 24.04, Python 3.14, limite de 10 minutos,
  permissão somente de leitura e cancelamento de execução obsoleta.
- Instala somente o cliente Ollama fixado em `requirements-ci.txt`, para executar
  também o contrato de schema que seria ignorado sem essa dependência. Não inicia
  Ollama/ADB, baixa modelos, treina ou acessa dados reais. Chamadas são mockadas.
- Dependências transitivas desse ambiente leve ainda não estão congeladas;
  próximo refinamento: lock CI reproduzível em Linux, sem carregar Torch/Chroma.
- Após publicar a branch, conferir **Actions → Backend contracts**. Primeira
  execução Linux ainda pendente; execução local não comprova execução no GitHub.
  O disparo manual depende de o workflow estar disponível na branch padrão.
- Depois da primeira execução bem-sucedida, configurar o check `contracts` como
  obrigatório no PR, se o plano do GitHub permitir. Builds Android e avaliação real
  de modelos continuam como próximos incrementos separados.

### Fork de deployment e Gemini — configuração pendente

Destino informado: `nkborba/Residencia_IA_CPS_FluIA`; upstream preservado:
`Luck4506/Residencia_IA_CPS_FluIA`. A chave Gemini foi cadastrada pelo usuário
no Railway. Não foi lida nem copiada. O adaptador Gemini e a imagem leve de homologação foram preparados; deployment e
inferência real ainda precisam de validação. Consulte `chat_service/README.md`.

Preparado `.github/workflows/sync-fork.yml`, **inativo por padrão**. Faz fetch da
`androidAPI` upstream, exige fast-forward, testa o candidato e só então atualiza o
fork sem force. Interrompe em divergência ou teste falho. Não mescla branches de
experimentos e não publica alterações locais automaticamente.

Ativação, após confirmar a branch conectada no Railway:
1. Publicar a CI mínima pendente na `androidAPI` upstream via fluxo de revisão do time.
2. Instalar somente o workflow de sincronização na `main` do fork (branch padrão),
   sem mesclar todo o aplicativo na main apenas para instalar a automação.
3. Habilitar Actions no fork. Em Settings → Secrets and variables → Actions →
   Variables, definir `FLUIA_SYNC_BRANCH=androidAPI`. Não é um secret.
4. Executar manualmente primeiro com `apply=false`; conferir candidato e testes.
5. Executar com `apply=true` e validar resultado. Para agendar, definir
   `FLUIA_AUTO_SYNC=true`; frequência horária aproximada, sujeita à fila do GitHub.
6. Validar CI/deploy antes de ativar autodeploy no Railway. Atualizações feitas com
   GITHUB_TOKEN não disparam outro workflow de push. A sincronização já executa
   os testes antes de atualizar, mas isso NÃO comprova a associação de um check ao
   SHA de destino nem o comportamento de Wait for CI do Railway. Se necessário,
   adicionar dispatch explícito da CI e verificar o SHA antes de liberar deployment.

Esta preparação ainda não foi instalada no fork nem executada no GitHub. A branch
Railway informada pelo usuário é `androidAPI`. Não adicionar token pessoal amplo para contornar isso.
Fontes: https://docs.github.com/en/actions/concepts/security/github_token e
https://docs.railway.com/deployments/github-autodeploys.


### Continuidade — backend Gemini, 01/12/2026

- Preparados adaptador REST Gemini, configuração por ambiente, autenticação Bearer,
  limites básicos e imagem Docker **explicitamente sem RAG**. Ollama/RAG local preservado.
- 36 testes de contrato passaram localmente, sem consumir API ou coletar dados reais.
- O usuário confirmou `GEMINI_API_KEY` e `FLUIA_CHAT_TOKEN` cadastrados no Railway.
  Valores não foram lidos nem verificados; não pedir que sejam enviados no chat.
  Instruções e limitações em `chat_service/README.md`.
- Próximos passos técnicos: validar imagem/CI, disponibilizar versão no fork, validar
  health e inferência sintética, implementar autenticação dos clientes, medir/adaptar
  RAG e acrescentar rastreio de versões/avaliações MLOps. Nada disso deve ser marcado
  concluído apenas porque `/health` respondeu.


### Handoff para o Cursor — 01/12/2026

**Comece aqui.** O diretório Git do produto é
`semana-5_6/Residencia_IA_CPS_FluIA`, dentro do acervo de estudo. Não inicializar
Git nem publicar a raiz do acervo. Branch atual: `androidAPI`; HEAD inspecionado:
`fba248f` (`ci: prepare opt-in fast-forward fork synchronization`).

**Preferências e decisões do usuário:** seis integrantes; GitHub + Railway + API
Gemini; nada permanentemente rodando na máquina local (no máximo emulador).
Deployment pelo fork `nkborba/Residencia_IA_CPS_FluIA`, branch `androidAPI`.
Upstream/origin: `Luck4506/Residencia_IA_CPS_FluIA`. Preservar os remotos.

**Estado entregue localmente, ainda sem commit/push nesta etapa:**

- `chat_service/gemini_client.py`: adaptador REST com chave em header, timeout,
  rejeição de redirecionamentos, erros sem conteúdo sensível e validação local
  do subconjunto de schema usado pelo decisor.
- `chat_service/server.py`: provider/model/host/port por ambiente, token Bearer
  obrigatório fora do loopback, limite global de 30 pedidos/minuto e duas
  inferências simultâneas. `/health` público; perguntas de status determinísticas.
- `chat_service/rag_agent.py` e `rag_agente_acao/agente/decisor.py`: injeção do
  cliente LLM e import Ollama tardio; Gemini não executa ferramentas Android.
  Caminho completo RAG + Gemini ainda não foi validado com API real.
- `Dockerfile` e `.dockerignore`: imagem stdlib Python 3.14, sem secrets no contexto,
  usuário sem privilégios, início explícito `--without-rag`. RAG permanece no código,
  mas não integra esta imagem. Não vender esse diagnóstico como MVP completo.
- `.env.example`: nomes de variáveis, sem valores secretos. O servidor não carrega
  `.env` automaticamente; Railway injeta as variáveis.
- Testes novos em `test_gemini_client.py` e `test_http_contract.py`; 36 testes
  passaram localmente. `smoke_hosted.py` e job `cloud-image` no workflow preparam
  build/smoke Docker com credenciais falsas, sem chamada ao Google.
- Build Docker, execução remota desse novo job, inferência real Gemini, consumo
  de memória e deployment Railway **não foram verificados**. Nenhuma URL pública
  foi confirmada. O health não valida credencial/quota nem qualidade de resposta.

**Preservar alterações preexistentes:** `FocusMonitorService.kt` e `FocusPanel.kt`
no Android já estavam modificados antes desta etapa. Não descartar nem incluí-los
em commit do backend sem revisão. Também há ZIP de design e `flutter_poc/`
não rastreados nesta branch; não usar `git add .`. O teste Flutter está na branch
separada `codex/flutter-web-poc` (commit histórico `102de8b`), não foi integrado
à branch Android. Verificar estado remoto antes de trocar branches.

**Próximos passos, na ordem:**

1. Revisar o diff local e executar na raiz do produto:
   `chat_service/.venv/bin/python -B -m unittest discover -s chat_service -v`
   e `git diff --check`. Se o ambiente não existir, criar um ambiente separado
   com as dependências de `chat_service/requirements-ci.txt`.
2. Revisar e commitar somente arquivos desta etapa. Publicar a branch e acompanhar
   os jobs `contracts` e `cloud-image`. Registrar SHA e resultado efetivo; não
   assumir que a CI antiga valida o Docker novo.
3. Disponibilizar o commit validado na `androidAPI` do fork. A sincronização
   automática foi apenas preparada: não está instalada/ativada no fork. Seguir
   a seção anterior e resolver a interação entre GITHUB_TOKEN, checks e Wait for CI.
   Conferir divergência antes de qualquer atualização; não usar force push.
4. Railway: usuário confirmou configuração e os dois secrets. Conferir sem expor
   valores: modelo efetivo via `/health`, raiz vazia, Dockerfile, comandos
   customizados vazios, health `/health`, uma réplica. Configuração detalhada em
   `chat_service/README.md`. Não precisar manter servidor local.
5. ~~Gerar domínio e validar `/health`, 401, status Bearer e chamada Gemini.~~
   **Concluído em 02/12/2026** em
   `https://residenciaiacpsfluia-production.up.railway.app` com
   `gemini-3.1-flash-lite`. `ListModels` listou também `gemini-2.5-flash-lite`,
   mas `generateContent` desse ID retornou `http_404:NOT_FOUND` no adaptador
   anterior; o default validado ficou `gemini-3.1-flash-lite`.
6. Autenticação de cliente: Bearer em memória (fallback) **e** login individual
   via Firebase Auth (ID token), sem persistir conversas no Railway. Ativar com
   `google-services.json` local + `FLUIA_FIREBASE_PROJECT_ID` (e allowlist opcional).
   CORS web opcional via `FLUIA_CORS_ORIGINS`. Detalhes em `chat_service/README.md`.
7. ~~RAG hospedado e MLOps incremental.~~ **Implementado em 02/12/2026** com
   adaptação leve (sem Torch no Railway): pack Gemini + BM25/RRF, Dockerfile com
   RAG, `Dockerfile.without-rag` para rollback, `/health` com versões do pack e
   `chat_service/mlops/eval_retrieval.py`. Não declara MLflow, rede neural ou
   pipeline de treino. Validar no Railway: `/health` com `"rag": true` após redeploy.
8. Acessibilidade WCAG no Android (sem Flutter nesta etapa): tokens de contraste,
   tipografia mínima e alvos de toque 48 dp ajustados em 02/12/2026. Redução de
   verbosidade/layout do chat e fidelidade plena ao design system ainda pendentes.

**Limitações operacionais:** servidor HTTP padrão e limites em memória são uma
homologação, não autenticação multiusuário ou teto de custo. Configurar quotas e
alertas do provedor; orçamento ainda não definido. Mensagens/contexto no modo Gemini
vão ao Google via Railway; dados reais exigem consentimento e revisão dos termos,
retenção e exclusão. Não alegar coleta Android, validação científica ou desempenho
superior de modelo com base nos testes mockados.
