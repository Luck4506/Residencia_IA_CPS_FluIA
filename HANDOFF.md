# Handoff técnico — arquitetura e DevOps do FluIA

**Referência: 03/12/2026, branch `androidAPI`, código-base `48c29b6`.**
Este documento descreve o produto deste repositório, não todo o acervo acadêmico.
Prioriza código e workflows inspecionados; resultados anteriores são identificados
como históricos. Não houve revalidação do serviço Railway ou do aparelho nesta tarefa.

## 1. Visão geral e estado da entrega

O FluIA combina um **aplicativo Android Kotlin/Jetpack Compose**, que consulta uso
e acompanha sessões de foco, com uma **API Python**, que responde com apoio de uma
base documental. O monitor funciona no aparelho; a IA hospedada é acionada pelo chat.
Não há fluxo automático monitor → rede neural → recomendação implementado.

| Parte | Estado verificado no checkout |
| --- | --- |
| Android | UI Compose, repositório de uso Android, metas, monitor local e cliente HTTP implementados. Modo demonstrativo continua separado. |
| Backend | HTTP protocolo 3, Firebase Auth, opção Bearer compartilhado e adaptadores Gemini/Ollama implementados. |
| RAG hospedado | Pack de documentos e vetores versionado; consulta Gemini + BM25 + fusão RRF; geração pelo agente de ação. |
| CI/CD | Workflows de contratos, imagem Docker, sincronização do fork e distribuição Android presentes. |
| Avaliação | Avaliador de retrieval e rastreio disponíveis; fontes/rótulos e geração ainda precisam de revisão humana. |
| Analista/rede neural | Não integrados ao caminho de produção deste commit. Não há treinamento ou promoção automática de modelos. |

**Divergências com registros antigos:** o monitor agora inicia em espera quando as
notificações permitem, e a validação depende da configuração em Metas. A distribuição
Firebase já tem registro de sucesso em [DISTRIBUTION.md](android/DISTRIBUTION.md),
apesar de seções antigas do README ainda a tratarem como pendente. Flutter/web
permanecem fora do produto. A raiz de estudo não deve ser inicializada/publicada como Git.

### Stack em alto nível

![Stack e conexões de ponta a ponta](docs/diagrams/00-stack.svg)

[Fonte PlantUML](docs/diagrams/00-stack.puml).

As linhas contínuas mostram como o código chega aos ambientes: GitHub → GitHub
Actions → Firebase App Distribution → Android, e GitHub → Railway pela integração
de deployment. As tracejadas mostram o aplicativo em uso: Android → Firebase
Authentication para login; Android → Railway para conversar; Railway → Firebase
para verificar identidade e → Gemini para embeddings e geração.

Authentication e App Distribution têm funções independentes: o primeiro autentica
a pessoa; o segundo entrega o APK. A API no Railway atende o app instalado.
O desenho resume as conexões configuradas no projeto, sem atestar disponibilidade
atual dos serviços; os gates e a sincronização do fork estão na seção de DevOps.

## 2. Arquitetura da aplicação

![Componentes e fronteiras de dados](docs/diagrams/01-componentes.svg)

[Fonte PlantUML](docs/diagrams/01-componentes.puml).

### Android: apresentação, dados e acompanhamento

- **Apresentação:** `MainActivity` conecta a UI Compose aos ViewModels. `UsageViewModel`
  consulta o repositório; `ChatViewModel` mantém o estado da conversa. Isso permite
  testar regras sem depender de telas ou de um aparelho conectado.
- **Uso:** `AndroidUsageRepository` consulta `UsageStatsManager`, verifica autorização
  antes/depois da leitura e distingue falta de permissão, indisponibilidade e ausência
  de eventos. Agregados Android podem ultrapassar o recorte solicitado; contagens de
  eventos não garantem cobertura completa. `FakeUsageRepository` serve à demonstração.
- **Metas:** `DailyGoal` é a meta pessoal diária. `FocusConfig` define objetivo,
  duração, limite fora do foco e pacotes permitidos de uma sessão. Mesmo com controles
  na mesma tela, os contratos e a persistência continuam distintos.
- **Monitor:** `FocusMonitorService` calcula o tempo fora dos pacotes permitidos
  usando eventos locais. Não chama LLM, RAG ou Railway para decidir uma notificação.
- **Persistência:** `FocusStore` guarda configuração e último relatório em JSONs
  privados dentro de `noBackupFilesDir/focus`; `DailyGoalViewModel` guarda
  `daily-goal.json`. `AtomicFile` protege cada escrita individual, não uma transação
  entre arquivos. A conversa não é persistida pelo backend.

Os arquivos principais estão em
[`android/app/src/main/java/com/fluia/fluiagent/`](android/app/src/main/java/com/fluia/fluiagent).
O estado da sessão contém sua própria configuração: alterar um objetivo posterior
não deve reinterpretar retroativamente os dados já observados.

### Backend: transporte, recuperação e decisão

| Responsabilidade | Entrada/saída e implementação |
| --- | --- |
| HTTP e limites | [`server.py`](chat_service/server.py): `GET /health`, `POST /chat`, autenticação, validação e erros. Usa `ThreadingHTTPServer`, sem framework web. |
| Contexto factual | [`focus_context.py`](chat_service/focus_context.py): valida o snapshot e calcula resumo determinístico; não infere saúde ou atenção. |
| Orquestração | [`rag_agent.py`](chat_service/rag_agent.py): monta consulta, limita histórico, recupera trechos, chama decisão e valida referências/ferramentas. |
| Retrieval hospedado | [`hosted_retrieval.py`](chat_service/hosted_retrieval.py): similaridade cosseno + BM25; RRF combina posições dos rankings; retorna três trechos. |
| Decisão | [`decisor.py`](rag_agente_acao/agente/decisor.py): `MotorDecisao` produz resposta estruturada com estratégia, justificativa e referência. |
| Serviços externos | [`gemini_client.py`](chat_service/gemini_client.py) e [`firebase_auth.py`](chat_service/firebase_auth.py): geração/embeddings e verificação de identidade. |

**Por que um pack hospedado?** Os vetores dos documentos são preparados antes do
deploy. O contêiner carrega textos/vetores e calcula o ranking sem Torch ou Chroma.
Apenas o embedding da pergunta exige uma chamada Gemini durante a recuperação.
BM25 encontra correspondências lexicais; embeddings aproximam significado; RRF
combina os dois rankings. O score resultante não é probabilidade de resposta correta.

O manifesto do pack identifica modelo, dimensão e hash da base. A inicialização
confere o hash do Markdown contra o manifesto e falha se a base mudou. Isso ajuda
a detectar índice desatualizado, mas não comprova qualidade científica dos documentos.
O pack atual usa `gemini-embedding-001`, com 768 dimensões; geração tem default
`gemini-3.1-flash-lite`, substituível por variável. São valores do código/manifesto,
não garantia de disponibilidade futura do provedor.

### Caminho de uma mensagem

![Sequência da requisição autenticada e do RAG](docs/diagrams/02-chat-rag.svg)

[Fonte PlantUML](docs/diagrams/02-chat-rag.puml).

O cliente envia `messages` e, opcionalmente, `focus_context` com `schemaVersion=1`.
O snapshot inclui configuração, tempos agregados da sessão, contagem de eventos e
estado de acesso; não inclui a sequência bruta de eventos nem o mapa de uso por
pacote. Configuração pode incluir pacotes permitidos: não é dado anônimo. Esse
snapshot é relato do cliente, não prova de telemetria autenticada.

Para “Como estou?”, a resposta vem do resumo determinístico, sem retrieval/geração.
Para uma pergunta aberta, a busca combina pergunta e objetivo; a decisão recebe
trechos, resumo factual e até seis mensagens anteriores, truncadas a 1.200 caracteres
cada. A resposta distingue `sources` recuperadas, `cited_sources` citadas e
`source_details`. Validar que o ID citado foi recuperado evita referência inventada,
mas não demonstra que a fonte sustenta cada afirmação.

O retrieval atual sempre oferece candidatos para uma consulta válida sobre o pack
não vazio; não possui limiar de abstenção calibrado. A geração precisa reconhecer
ausência de evidência. Documentos são dados, nunca autorização para executar ações.

### Dois modos de execução, com destinos explícitos

| Modo | Dependências e destino |
| --- | --- |
| Hospedado, escolhido para homologação | Android → HTTPS Railway → Gemini; Firebase verifica identidade. Pack RAG dentro da imagem. Ferramentas Android desativadas pelo backend Gemini. |
| Local, alternativa de desenvolvimento | Android/emulador → Python local → Ollama local; MiniLM/Chroma + BM25 preparados explicitamente. Ponte Android opcional, token temporário e `adb forward` na porta 8766. |

**Atenção ao modo local:** selecionar `FLUIA_RETRIEVAL_BACKEND=local` explicitamente.
O seletor `auto` prefere o pack hospedado quando ele existe; esse caminho exige
cliente Gemini. Portanto, os comandos antigos que só iniciam Ollama são insuficientes
para garantir recuperação local neste checkout. Não houve inferência local nesta tarefa.

## 3. Funcionamento do monitor de foco

O acompanhamento acontece localmente no Android.
`FocusMonitorBootstrap` pode subir o serviço ao abrir o app, desde que notificações
e canais permitam. Serviço em espera não significa sessão coletando dados.
Salvar/ativar a configuração arma `validationArmed`; a sessão requer acesso ao uso.

Durante a sessão, as leituras ocorrem aproximadamente a cada 15 segundos, sujeitas
à suspensão do sistema. FluIA, launcher, interface do sistema e pacotes permitidos
são excluídos do tempo fora do foco. O aviso ocorre quando o acumulado é
**estritamente maior** que o limite; `alerted` limita a um aviso por sessão.
Voltar a um app permitido não zera o acumulado. Não há bloqueio de aplicativos.

Ao terminar por tempo, o serviço espera nova ativação; Encerrar solicita a parada.
Morte do processo transforma uma sessão salva como ativa em interrompida na próxima
carga. Não se deve prometer retomada automática nem entrega de som/banner. O canal
de alta importância continua subordinado às configurações do Android e da pessoa.

## 4. Arquitetura de DevOps

![Entrega do backend e do aplicativo](docs/diagrams/04-devops.svg)

[Fonte PlantUML](docs/diagrams/04-devops.puml).

Há dois produtos de entrega: **imagem Python para Railway** e **APK debug para
homologação interna no Firebase**. Firebase Authentication identifica usuários;
Firebase App Distribution entrega versões. Um convite de instalação não cria uma
conta nem concede a custom claim `developer`.

### Código, CI e promoção

O remoto `origin` deste checkout aponta para `Luck4506/Residencia_IA_CPS_FluIA`.
O fork de deployment documentado é `nkborba/Residencia_IA_CPS_FluIA`, branch
`androidAPI`. Não trocar remotos nem presumir que um push upstream já publicou no Railway.

| Workflow | Disparo e verificações | Limite da evidência |
| --- | --- | --- |
| [`backend-tests.yml`](.github/workflows/backend-tests.yml) | Push em `androidAPI`/`main`, PR ou manual. Python 3.14, contratos sintéticos; outro job constrói Docker e executa smoke HTTP com credenciais sintéticas. | Não chama Google, não treina nem mede qualidade do RAG; verde não comprova produção saudável. |
| [`sync-fork.yml`](.github/workflows/sync-fork.yml) | Só no fork com variável de ativação. Manual (`apply=false` por padrão) ou horário quando habilitado. Exige fast-forward, testa candidato, confere concorrência e atualiza sem force. | Configuração remota não reconsultada aqui. Não resolve divergência automaticamente. |
| [`android-distribution.yml`](.github/workflows/android-distribution.yml) | Só no fork/`androidAPI` com CI habilitada. Push filtrado por caminhos Android/workflow/script ou manual. Testes JVM + lint + build + conferência de assinatura. | Não executa testes instrumentados nem instalação no aparelho. Envio depende de flag/entrada manual. |

A sincronização usa `GITHUB_TOKEN` e registra o check `sync-verified` no SHA
promovido. Isso não dispara por si só outro workflow de push. A distribuição Android
deve ser disparada explicitamente nesse caminho. A integração Railway/Wait for CI
precisa ser conferida para o SHA exato; o workflow de sync não contém comando de deploy.

### Backend hospedado

[`Dockerfile`](Dockerfile) usa Python 3.14 slim, dependências leves fixadas,
usuário não root `10001`, pack RAG e porta de ambiente `PORT`. A
[`.dockerignore`](.dockerignore) permite somente os arquivos necessários à imagem.
Segredos entram por variáveis no Railway; `.env` não é carregado automaticamente.

`/health` informa protocolo, provedor, RAG, modelo de embedding, quantidade de chunks
e hash da fonte. É uma verificação de inicialização: não faz uma pergunta real ao
Gemini. O processo limita globalmente a 30 requisições/minuto e dois atendimentos
simultâneos no caminho do agente; não há fila persistente nem limite por usuário.
Com mais réplicas, esses limites se multiplicam. Não equivalem a orçamento financeiro.

O servidor suprime logs de conteúdo HTTP e registra falhas com motivo e duração.
Ainda faltam painéis/alertas operacionais e acompanhamento sistemático de latência,
erros e qualidade. Uma réplica é a configuração documentada, não inspecionada ao vivo.

### APK, assinatura e credenciais

O workflow fixa JDK 25, SDK Android 37.0, Build Tools 36.0.0 e Firebase CLI 15.37.0.
O APK usa HTTPS, configuração Firebase e assinatura debug estável de homologação.
O SHA-256 do certificado é conferido antes da publicação; `versionCode` é
`10000 + github.run_number`. Artefatos e notas com SHA ficam no GitHub por sete dias.

Secrets do GitHub fornecem JSON cliente Firebase e keystore de teste; o material
temporário é removido ao final do build. O job de distribuição usa OIDC/Workload
Identity Federation para obter credencial temporária Google, sem chave administrativa
duradoura. A confiança é restringida ao fork, branch e workflow pelos scripts de setup.
Detalhes e nomes de variáveis: [android/DISTRIBUTION.md](android/DISTRIBUTION.md).

**Registro histórico:** esse documento registra build `46957527472`, distribuição
`46958921874` e versão `1.1-ci.5` aprovados em 02/12, além de envio automático
habilitado. Não reexecutamos distribuição nem consultamos essas configurações agora.

### Identidade, dados e limites de segurança

O app usa Firebase Auth; o servidor verifica o ID token via Identity Toolkit
`accounts:lookup` quando project ID e Web API key estão configurados. Allowlist de
e-mails é opcional. Bearer compartilhado continua como fallback de homologação,
mantido em memória no app, nunca embutido no APK.

A claim `developer=true` controla a visibilidade do chat na UI, **não autorização
por papel no endpoint**. Sete toques abrem a área técnica, mas não autenticam ninguém.
Antes de ampliar acesso, alinhar a política do servidor às permissões desejadas.

No modo hospedado, mensagens e contexto deixam o aparelho e podem chegar ao Google.
Ausência de persistência no backend não implica ausência de retenção no provedor.
Revisar consentimento, minimização e exclusão antes de ampliar uso com dados reais.

## 5. MLOps: o que está rastreado e o que falta

DevOps verifica e entrega software. MLOps acrescenta rastreio e avaliação dos dados,
modelos e respostas. Hoje o pack/manifesto são versionados e
[`eval_retrieval.py`](chat_service/mlops/eval_retrieval.py) registra hashes, revisão,
ambiente, parâmetros e métricas em JSONs locais ignorados pelo Git. Não há registry,
retreinamento ou promoção automática; MLflow/DVC são opções futuras, não requisitos
para o próximo incremento.

O [registro experimental](chat_service/mlops/README.md) relata, em 02/12, oito casos
respondíveis com Hit@3=1 e MRR@3=0,875, e dois negativos que também receberam candidatos.
São casos de desenvolvimento com rótulos provisórios. Não equivalem a teste final,
fidelidade das respostas ou benefício comportamental. Sem gate configurado, saída
zero do avaliador significa execução concluída, não aprovação do modelo.

Próximas entregas, em ordem sugerida:

1. Revisar corpus/rótulos, separar desenvolvimento e teste final; comparar retrieval
   com baseline lexical. Avaliar geração separadamente: suporte por afirmação,
   restrições, abstenção, contradições e injeção de instruções.
2. Fixar o contrato de fatos para o analista, incluindo origem, janela e dados ausentes;
   integrar analista → agente de ação com testes de colaboração observável.
3. Definir alvo/features disponíveis antes de adaptar a rede neural. Em dados
   sintéticos, comparar regra geradora, classe majoritária e regressão logística;
   não inventar sono, humor ou estresse a partir do uso Android.
4. Compartilhar resultados sintéticos revisados como artefatos, com hashes e
   configuração; definir critérios de promoção antes de automatizar aprovação.

## 6. Continuidade operacional

### Diagnóstico e recuperação

| Sintoma | Primeiro exame | Conduta |
| --- | --- | --- |
| 401 no chat | Conta/token, projeto Firebase, Web API key e allowlist | Renovar login ou corrigir configuração; não remover autenticação. |
| 429 | Orçamento por minuto e concorrência do processo | Aguardar/reduzir chamadas; não criar repetição automática ilimitada. |
| 503 | `reason_code`, quota/modelo, rede e integridade da base | Corrigir causa; não substituir silenciosamente por resposta simulada. |
| Health OK e resposta aberta falha | Health não exercita Gemini | Fazer teste sintético autorizado de pergunta aberta e revisar fontes. |
| APK não atualiza | Assinatura e versionCode | Usar mesma identidade e código compatível; evitar desinstalação que apague dados. |
| Fork divergente | Ancestralidade de `androidAPI` | Resolver por revisão; sync interrompe sem force. |

Para rollback de backend, preferir redeploy de revisão conhecida com seu pack e
configuração compatíveis. [`Dockerfile.without-rag`](Dockerfile.without-rag) é somente
diagnóstico de transporte: anunciar `rag=false` e não tratar isso como MVP completo.
Para Android, reconstruir a revisão desejada com a mesma assinatura e novo versionCode
crescente. Pausar distribuição automática com `FLUIA_AUTO_DISTRIBUTE=false` quando
necessário. Esses procedimentos não foram executados neste handoff.

### Comandos de verificação e limites desta tarefa

Na raiz deste produto, a suíte de contratos é:

```sh
chat_service/.venv/bin/python -B -m unittest discover -s chat_service -v
```

Ela usa mocks/dados sintéticos. Para uma futura alteração Android, com SDK/JDK e
dependências disponíveis:

```sh
cd android
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline
```

Esses comandos não substituem testes instrumentados nem validação no aparelho.
Preparação de RAG, avaliação `--live`, downloads e treinamento são operações
separadas: consultar os READMEs específicos antes de executá-las.

**Verificação desta entrega documental:** 53 testes Python versionados passaram.
A descoberta completa no checkout passou 59 testes, incluindo seis locais ainda
não versionados. Os links locais foram conferidos, os quatro SVGs foram gerados
com PlantUML e as imagens inspecionadas. Não houve build Android, coleta,
treinamento, inferência externa ou deployment. O renderizador Java foi baixado
somente para o diretório temporário; não adiciona dependência ao produto.

No início desta tarefa já existiam alterações locais em `chat_service/mlops/README.md`
e arquivos não rastreados, incluindo `analyst_input.py`, seu teste, uma PoC Flutter
e um ZIP de design. Foram preservados fora do commit documental. O adaptador de
entrada do analista não deve ser presumido disponível em um clone deste commit.

Os quatro diagramas têm fontes `.puml` e SVGs versionados. Para regenerar localmente
com PlantUML 1.2025.10 e Java, sem enviar seu conteúdo a um serviço de renderização:

```sh
java -Djava.awt.headless=true -jar /caminho/plantuml-1.2025.10.jar \
  -charset UTF-8 -tsvg docs/diagrams/*.puml
```

Os diagramas de componentes/deployment usam o layout Smetana integrado, sem Graphviz.
Ao mudar contratos, conexões entre serviços ou workflows, revisar também o diagrama
correspondente e manter SVG e fonte sincronizados.
