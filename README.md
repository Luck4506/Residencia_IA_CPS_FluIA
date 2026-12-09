# FluIA — Residência em IA

Aplicativo Android experimental e serviço de conversa do projeto FluIA.

## Monitor → agentes em segundo plano — 09/12/2026

O serviço de foco agora encaminha o excesso ao backend sem depender da Activity.
A detecção continua determinística em Kotlin; os agentes Python executam no backend.
O serviço autentica com Firebase, exige consentimento remoto e acesso ao uso, e envia
somente o resumo da sessão ativa. O fluxo Python existente produz e revisa a proposta.

- HTTP roda em job de IO separado das leituras. Usa a credencial atual, revalida
  conta/consentimento antes do envio e antes de aceitar o resultado.
- A sessão fica vinculada à conta presente em seu início; login posterior como
  outra conta não transfere a sessão. Convidado continua sem análise remota.
- Estado de tentativas e sucesso é persistido no armazenamento privado, fora de
  backup: até três tentativas, intervalo mínimo de 60 s, nenhuma repetição após
  sucesso. Novas leituras fornecem contexto recente; não há replay de sessão antiga.
- A sugestão aprovada é salva antes da notificação “Tenho uma sugestão para você”.
  O toque abre seu conteúdo e fontes, incluindo quando a Activity já existe.
  Só a conta correspondente pode resolver o ID para conteúdo local.
- O aviso local de limite continua independente da rede. A nova notificação de
  sugestão respeita a preferência do perfil (apenas cards/decidir depois não
  notificam), além das permissões/canais do Android.
- Gravações dos cards pela tela e pelo serviço são serializadas e mescladas para
  preservar sugestões e descartes; a tela observa mudanças no armazenamento.

Reutilizamos o serviço foreground já ativo, sem outra dependência ou agendador.
O contrato remoto exige uma sessão ativa e recente: não se agenda envio tardio de
histórico como se fosse um alerta atual. Encerrar o serviço cancela seus jobs; não
há reinício automático após force-stop, morte do processo ou reboot. O Android
pode atrasar leituras e impedir banners. Isso não é diagnóstico de perda de foco.
Navegação por notificação segue a [documentação Android](https://developer.android.com/develop/ui/views/notifications/navigation).

Verificação local: 101 testes JVM e 94 Python passaram; APK debug com endpoint
Railway compilado; lint sem erros (28 avisos); testes instrumentados compilados.
Testes novos usam respostas sintéticas e não coletam telemetria nem chamam LLM.
Ainda requer teste ponta a ponta no aparelho: iniciar sessão autenticada com
consentimento e preferência por notificações, deixar o FluIA em segundo plano,
ultrapassar o limite, aguardar sugestão aprovada e tocar no aviso. Repetir com
falha de rede, consentimento revogado e preferência apenas cards. Não foi alegada
validação real do fluxo nem disponibilidade permanente do Railway/Gemini.

## Usabilidade — 09/12/2026

Esta seção prevalece sobre os registros históricos dessas telas.

Incremento baseado em uma entrevista breve de primeiro uso de 08/12, sem conta
logada. O relato identifica dificuldades de interface; **não demonstra eficácia
comportamental nem valida notificações ou recomendações durante uso prolongado**.
O roteiro de entrevista foi tratado como evidência, não como instruções operacionais.
O documento e os relatos pessoais não são incluídos no repositório.

- **Perfil:** múltiplas escolhas em momentos, prioridades, usos essenciais, ajuda
  e necessidades. Frequência e preferência de avisos continuam com resposta única;
  “não sei”, “nenhuma”, “depois” e “apenas informações” excluem alternativas
  incompatíveis. Uma pergunta por tela, seleção visível e botão “Salvar e continuar”.
  A revisão completa aparece ao terminar. Perfis v1 são lidos como listas sem perder
  ID, datas ou conclusão; novas gravações/payloads usam v2. O backend aceita v1/v2
  e inclui todas as escolhas na síntese do analista. Publicar backend junto ao app.
- **Hoje versus 24h:** o leitor de produção deixou de usar os totais de
  `queryAndAggregateUsageStats`, que podem expandir a janela. Reconstrói duração
  a partir de retomadas, pausas e bloqueios e recorta no intervalo solicitado.
  Até 24h anteriores reconstituem somente o estado inicial; não somam tempo fora
  da janela. Início volta a Hoje após visitar outro período em Hábitos, sem mostrar
  temporariamente 24h sob o título Hoje. O cartão mostra início/fim da consulta.
- **Metas:** referência diária (30–480 min) e sessão (5–240 min) têm controles e
  salvamentos independentes. Salvar, pausar ou retomar a meta diária não inicia uma
  sessão. A sessão exige ação explícita, apps e acesso ao uso. Os textos explicam
  que os apps escolhidos não contam para o aviso e que **nenhum app é bloqueado**.
  Isso também preserva acesso a contatos importantes conforme escolha da pessoa.

Bloqueio de aplicativos e mascote ficam como hipóteses para avaliar em outra
rodada, não funcionalidades implementadas ou pedidos consensuais. A próxima rodada
precisa testar compreensão de Hoje/24h, seleção múltipla, meta versus sessão,
recusa de permissões e uso prolongado com/sem conta, sem induzir respostas.

Limites: eventos Android têm retenção/cobertura desconhecidas; sessões sem retomada
observada não são inferidas, e multijanela/lacunas podem alterar a estimativa. Sete
dias podem ter histórico parcial. Não é medição exata de tela ou atenção. Snapshots
históricos já salvos não são reescritos. Nenhuma coleta pessoal, treinamento ou
chamada real à LLM foi necessária à validação com dados sintéticos.

Validação local: Python 3.14 com `chat_service/requirements-ci.txt`, 94 testes
aprovados; Android com JDK 25, 92 testes JVM e 6 testes instrumentados
aprovados no emulador Pixel 10 Pro/API 37. APK debug compilado; lint sem erros
(27 avisos). Os testes instrumentados cobrem navegação, retorno a Hoje, separação
da meta diária e seleção múltipla acessível. Validação em aparelho físico e nova
rodada com usuário continuam pendentes. Comandos:

```sh
python -B -m unittest discover -s chat_service
cd android
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline --no-configuration-cache
./gradlew :app:connectedDebugAndroidTest --offline --no-configuration-cache
```

## Handoff de arquitetura — 03/12/2026

Consulte o [handoff técnico versionado](HANDOFF.md) para a arquitetura atual da
aplicação, fluxo RAG, monitor de foco, CI/CD, MLOps e continuidade operacional.
Inclui quatro diagramas: stack em alto nível, componentes, sequência do chat/RAG e
DevOps, com imagens SVG e fontes PlantUML. A referência é o código
`48c29b6`; registros históricos abaixo podem descrever comportamentos anteriores.

## Perfil inicial — incremento de 03/12/2026

Conversa guiada com sete perguntas fechadas, perfil local por conta/convidado e coleta
local autorizada do intervalo inicial. O contrato de recomendações foi preparado,
mas o app ainda não envia esses dados aos agentes. Progresso, limitações e próximos
passos em [android/PLANO_PERFIL_INICIAL.md](android/PLANO_PERFIL_INICIAL.md).

## Estado e escopo atual — 02/12/2026

Esta seção prevalece sobre os registros históricos abaixo.

- Produto Android Kotlin; **Flutter e frontend web fora do projeto**. A PoC antiga
  fica apenas como experimento, sem compromisso de integração. CORS não é pendência
  do cliente Android nativo.
- Backend Railway com Gemini, Firebase Auth e RAG hospedado leve já implementado.
  Health e CI (contracts/cloud-image) conferidos em 02/12; login no aparelho e
  pergunta aberta foram confirmados pelo usuário na sessão anterior.
- Conversas não precisam persistir. Chat livre na beta 1 fica atrás de flag de
  desenvolvedor; código e agente de ação preservados. Configuração de contas ainda
  pendente. Recomendações estruturadas podem continuar usando LLM/RAG sem chat.
- Avaliação corrigida: embeddings reais por consulta, métricas e rastreio; consultar
  `chat_service/mlops/README.md`. Resultados antigos com vetor médio não medem
  qualidade semântica. Rótulos de desenvolvimento ainda aguardam revisão humana.
- Prioridades: avaliar retrieval/geração, rede neural + analista, colaboração entre
  agentes e reprodução de experimentos. MLflow/DVC são opções, não pré-requisitos
  para esta etapa. Infraestrutura permanente local não faz parte da solução escolhida.
- UX beta: textos concisos, TalkBack, fonte ampliada, contraste e alvos de toque.
  Fidelidade visual absoluta ao Stitch e fontes específicas não são requisitos.

### Autenticação do chat HTTPS

- **Fluxo normal:** login Firebase na tela inicial (e-mail/senha do time). O ID token
  vai no `Authorization` das chamadas ao Railway. Em Privacidade: conta conectada +
  sair, ou atalho “Ir para o login” na sessão guest. Não há painel de token aí.
- **Área técnica** (toques repetidos em “FluIA”): além de modo demo/dados e rede local,
  mantém o **token compartilhado** (`FLUIA_CHAT_TOKEN` no backend) só como fallback de
  homologação/diagnóstico. Fica em memória na sessão, não é embutido no APK e não
  substitui contas individuais. Há texto explicativo nessa tela.
- Detalhe de variáveis e validação Firebase no servidor:
  [chat_service/README.md](chat_service/README.md). Distribuição do APK:
  [android/DISTRIBUTION.md](android/DISTRIBUTION.md).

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

Registro histórico do plano de 01/12. O escopo atual acima substitui as propostas
de Flutter/web, persistência de chat e infraestrutura permanente local. As tabelas
de serviços abaixo são alternativas levantadas naquele momento, não decisões atuais.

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
5. **Plano histórico de homologação web (fora do escopo atual).** Cliente web com contexto sintético visível;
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

Registro histórico da preparação inicial (adaptador Gemini, Bearer, Docker
diagnóstico). Detalhes operacionais atuais: `chat_service/README.md`.

### Handoff de sessão (local, não versionado)

O checklist completo do que foi cumprido em 02/12/2026 (passos 5–8, Firebase,
RAG hospedado, WCAG parcial, pendências) fica em `HANDOVER_FLUIA_SESSAO.md` na
raiz do produto — **gitignored**, não commitado. Copie/compartilhe esse arquivo
fora do Git se precisar passar contexto a outro agente.

## Beta 1 — decisões e comportamento observado (02/12/2026)

### Chat: preservar como experimento de desenvolvedores

Decisão do usuário: remover o chat da experiência comum por uma flag, preservando
código e progresso. Contas de desenvolvedores podem vê-lo e desligá-lo na área
interna de ferramentas. Não remover LLM/RAG nem confundir essa flag visual com
controle de acesso da API. Login precisa continuar acessível sem depender do chat;
a sessão de foco também deve ter entrada independente. Flutter fora do projeto.
Persistência de conversas não é necessária.

### Monitor e notificações: o que existe hoje

O monitor nativo (`FocusMonitorService`) acompanha uma sessão configurada em
`FocusConfig`: objetivo, duração de 1–240 minutos, limite de distração e pacotes
permitidos. **Não acompanha automaticamente a meta diária** (`DailyGoal`), que
contém tempo total diário, texto e estado ativo/pausado. Não converter uma meta
diária de 3 horas numa sessão de 3 horas nem deduzir apps permitidos pelo texto.

- Início atual: ação explícita “Salvar e iniciar monitor”, com acesso ao uso e
  notificações autorizados. Abrir o app/conceder acesso não inicia sessão.
- Leitura aproximada a cada 15 segundos; suspensão do Android pode atrasar.
- Tempo fora do foco é acumulado na sessão, excluindo apps permitidos, FluIA,
  interface do sistema e launcher. Uso observado não comprova desatenção.
- Um único aviso quando esse acumulado fica **estritamente maior** que o limite
  escolhido. Igual ao limite não dispara. `alerted` impede novos avisos na sessão.
- Voltar a um app permitido não zera o acumulado nem rearma o aviso. Descartar a
  notificação também não o rearma. Nova sessão começa com novo acumulado/aviso.
- Exceder o limite não bloqueia aplicativos e não encerra a sessão.
- A sessão termina no tempo configurado ou ao tocar Encerrar. Não há aviso de
  conclusão separado. O primeiro alerta ainda pode ocorrer na leitura final.
- Notificação permanente informa que o monitor está ativo e permite encerrar.
  A notificação de alerta usa canal de alta importância na alteração local já
  existente; o Android/usuário ainda podem impedir som/banner. Não prometer entrega.
- Monitor não reinicia sozinho após encerramento do processo/reboot.

Direção solicitada: iniciar após definir objetivo/regras, sem botão técnico
separado. Falta alinhar se isso significa sessão de foco ou monitor diário. A UI
precisa explicar a coleta ao salvar, tratar permissão recusada/retorno e respeitar
pausa/encerramento; abrir o app nunca deve reativar sessão que o usuário encerrou.
Não iniciar a configuração demonstrativa padrão sem escolha do usuário.

Para beta, sugestão técnica: manter um aviso por sessão até avaliar tolerância.
Repetição, cooldown, novo desvio após retomada e aviso ao terminar são decisões
pendentes, não parâmetros já implementados ou intervalos cientificamente validados.

### Gráficos: períodos reais versus ilustração

As barras Manhã/Tarde/Noite/Madrugada em `HabitsScreen` são **ilustrativas**, com
valores fixos 35/65/80/20 minutos. Não há função classificando eventos nessas faixas,
nem limites horários, fuso ou embasamento científico definidos para esses rótulos.
Não apresentar esses números como distribuição observada no aparelho.

Os períodos realmente implementados em `UsagePeriodPreset` são:

| Seleção | Intervalo solicitado |
| --- | --- |
| Hoje | Meia-noite da data local do aparelho até agora |
| Últimas 24 horas | Agora menos 24 horas até agora |
| Últimas 72 horas | Agora menos 72 horas até agora |
| Últimos 7 dias | Agora menos 168 horas até agora |

Janelas móveis não equivalem a dias de calendário. Fusos/horário de verão afetam
“Hoje”; os agregados Android podem não respeitar exatamente o recorte solicitado.
Essas escolhas são convenções de interface, não categorias científicas de sono,
cronotipo ou prejuízo. Antes de gráficos reais por faixa: definir intervalos sem
sobreposição, repartir sessões que cruzam fronteiras, testar fuso e horário de
verão e verificar evidência se houver alegação científica. Nenhum estudo foi
verificado nesta tarefa para justificar cortes de manhã/tarde/noite/madrugada.

### Depois da primeira distribuição Firebase

- Dias da semana de aplicação da meta e janelas de notificação/horário silencioso;
  excluir fins de semana conforme escolha do usuário. Definir fuso, janela que
  cruza meia-noite, pausa e política para avisos suprimidos (não disparar em lote).
- Decidir repetição/rearme dos avisos com limite máximo, opção de silenciar e
  testes de transição; não acrescentar notificações só porque houve nova leitura.
- Validar gráficos reais por faixa e acessibilidade antes de alegar essa cobertura.

Primeira distribuição ainda precisa de evidência: APK com endpoint HTTPS e
Firebase Auth, contas dos seis integrantes, build/testes/lint e instalação por
outro integrante pelo Firebase App Distribution. Login Firebase já funcionando
não significa que App Distribution foi configurado. Não há workflow Android ou
App Distribution neste checkout; CI existente cobre backend e Docker.

### Flag visual do chat implementada — configuração de contas pendente

O Android consulta a custom claim booleana `developer=true` do ID token Firebase.
Sem login, sem claim, com token compartilhado ou em falha de atualização, a aba
Assistente e “Conversar sobre isso” ficam ocultos. Login fica em Privacidade e na
área interna. Sete toques no nome FluIA da tela principal abrem a área interna,
independentemente do chat; o gesto não é autenticação. A sessão de foco pode ser
acessada em Privacidade ou nessa área, sem passar pelo chat.

Contas desenvolvedoras têm um switch “Chat experimental de desenvolvedores”. A
escolha fica no ViewModel (resiste à rotação, não ao encerramento do processo),
não apaga código ou histórico em memória e não altera a claim no Firebase. Ao
reiniciar o processo, a flag local volta a habilitada, mas só aparece após validar
a claim. Atualização da claim ocorre no login e ao retomar a Activity. Logout ou
revogação observada escondem o chat. Não há promessa de revogação instantânea em
uma tela que permanece aberta indefinidamente.

**Flag de interface, não nova autorização da API:** `/chat` continua aceitando as
credenciais atualmente configuradas. Restringir também chamadas diretas por papel
requer política no backend e deve ser feito antes de abrir contas públicas. Isso
preserva clientes e testes existentes durante a homologação dos seis integrantes.

Atribuir `developer` é tarefa administrativa, nunca botão no APK. No ambiente
administrativo confiável (por exemplo Cloud Shell), usar Firebase Admin SDK com
credenciais do projeto e preservar claims existentes:

```python
# Com firebase-admin instalado apenas no ambiente administrativo.
import firebase_admin
from firebase_admin import auth
firebase_admin.initialize_app(options={"projectId": "fluia-aaac3"})
uid = "UID_DA_CONTA_ESCOLHIDA_NO_FIREBASE"
user = auth.get_user(uid)
claims = dict(user.custom_claims or {})
claims["developer"] = True  # para revogar: claims.pop("developer", None)
auth.set_custom_user_claims(uid, claims)
```

Não executado nesta tarefa: os UIDs/contas autorizados ainda precisam ser escolhidos.
Credenciais administrativas não devem ir ao APK, Git ou chat. A documentação oficial
explica a propagação no ID token e a necessidade de autorização no backend:
https://firebase.google.com/docs/auth/admin/custom-claims.

Validação desta flag: 64 testes JVM passaram; APK debug com endpoint Railway e
Firebase compilou; lint sem erros, com 29 avisos. Testes instrumentados compilaram,
mas não foram executados nesta etapa. Falta testar visualmente login com/sem claim,
switch e retorno da área interna no APK antes de distribuir aos testers.


### Automação de distribuição preparada — 02/12/2026

Workflow Android → Firebase App Distribution e scripts de configuração em
[android/DISTRIBUTION.md](android/DISTRIBUTION.md). Grupo `equipe` criado pelo
usuário; integrantes podem ser adicionados depois. Secrets GitHub, federação Google
 e primeira distribuição ainda precisam de configuração/validação. Não confundir
workflow escrito com entrega concluída. A automação não modifica a flag developer,
monitor ou agenda de notificações.
