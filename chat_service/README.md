# Chat Android + agente de ação com RAG

## Executar

Na raiz do repositório, prepare uma vez o ambiente (Python 3.14 no Mac atual):

```sh
python3.14 -m venv chat_service/.venv
source chat_service/.venv/bin/activate
python -m pip install -r chat_service/requirements-lock.txt
python chat_service/prepare_rag.py
```

A preparação baixa o embedding multilíngue MiniLM e indexa a base Markdown importada
em `rag_agente_acao/data/base_conhecimento/` (ignorada pelo Git). Não baixa modelos
Ollama nem consulta dados do aparelho. A coleção é `bem_estar_digital`; reexecute a
preparação se a base mudar. Cada máquina precisa preparar seu índice.

Abra o Ollama, confira `ollama list` e, se necessário, baixe explicitamente
`ollama pull qwen2.5:3b`. Depois:

```sh
source chat_service/.venv/bin/activate
python chat_service/server.py --model qwen2.5:3b
```

**Encerre primeiro o servidor antigo com Ctrl+C.** Python não recarrega sozinho.
A mensagem de início deve dizer **RAG híbrido ativo · Agente_Acao@cb66212**.
`curl http://127.0.0.1:8765/health` informa protocolo 3, revisão, RAG e configuração
das ferramentas. Falta de base/dependências interrompe a inicialização, sem fallback
silencioso. `--without-rag` existe somente como modo explícito de diagnóstico.

Execute o APK debug atualizado. No modo Dados do aparelho, a aba Assistente abre o
chat conectado; a conversa demonstrativa continua ilustrativa. O emulador acessa
`10.0.2.2:8765`, o servidor escuta `127.0.0.1:8765` e Ollama `127.0.0.1:11434`.
Autorize a rede local quando o Android solicitar. Transporte para celular físico
ou release ainda precisa de configuração própria.

## Fluxo integrado

`Chat Android → resumo de sessão → RecuperadorAgente → BuscaHibrida
(embeddings + BM25 + RRF) → MotorDecisao/Ollama → resposta e ferramentas Android`.

Usamos os módulos da branch **Agente_Acao@cb66212**, de Vicente, presentes neste
checkout: não é necessário manter outra worktree nem passar `--rag-root`.
Origem e adaptações estão em `rag_agente_acao/ORIGEM.md`.

A busca usa a pergunta atual e o objetivo da sessão. A decisão recebe também o
histórico limitado e o resumo factual. Perguntas diretas como “Como estou?” usam
as regras determinísticas existentes, sem pedir à LLM que calcule o limite.
A configuração inicial Estudar Python continua válida; ausência de sessão/eventos,
permissão revogada e dados antigos não são tratados como sucesso de foco.
A meta diária da nova interface permanece separada da sessão: não se presume que
uma seja a outra. O monitor Kotlin continua local, sem chamadas periódicas ao RAG.

A API retorna `answer`, `mode`, `sources` (IDs recuperados), `cited_sources`
(IDs selecionados pelo modelo), `source_details` (origem/referência documental) e
`execution` quando uma ferramenta for chamada. IDs citados precisam pertencer aos
recuperados. Isso NÃO valida fidelidade semântica. A base é experimental e referências
precisam de revisão. Sem estratégia pertinente, o agente deve explicar a limitação.
A resposta não contém o campo interno `pensamento`.

## Ferramentas reais, opcionais

Na tela técnica (sete toques em FluIA), abra Ferramentas e ative a ponte. Ela permite
notificação, consulta da configuração de estudo e histórico por pacote. No terminal:

```sh
adb forward tcp:8766 tcp:8766
export FLUIA_ANDROID_TOOLS_TOKEN='token exibido na tela técnica'
python chat_service/server.py
```

O token é local, temporário e nunca deve ir ao Git. Reinicie o serviço após configurá-lo.
Sem token, o catálogo fica vazio e o chat com RAG continua funcionando sem executar
ferramentas. A ativação no Android deve permanecer válida. Falhas não usam mocks nem
repetem notificações automaticamente. “Aceita pelo Android” não garante que um banner
foi visto. Histórico exige pacote exato e autorização de uso; não inventamos dados.
Resultados consultados são mostrados na resposta sem uma segunda inferência.

No modo Ollama local, mensagens e resumo de sessão são enviados apenas ao computador local. Não há upload
periódico; o índice contém documentos, não telemetria. O servidor não persiste conversa
nem registra seu conteúdo. Limpar chat no app não apaga configuração ou sessão.

## Verificar

```sh
python -B -m unittest discover -s chat_service -v
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline
```

Testes de contrato usam dados sintéticos e ferramentas falsas injetadas, não coleta
real. Não adicionamos E2E. Avaliação científica de recuperação/geração e integração
contínua do agente analista/rede neural continuam pendentes; estes componentes não
foram conectados apenas por estarem em outras branches.

### Verificação em 27/11/2026

- Ambiente preparado neste Mac: Python 3.14, dependências registradas no lock,
  14 chunks indexados a partir do Markdown da revisão cb66212.
- 26 testes Python e 59 testes Android passaram. APK debug gerado; lint sem erros
  e com 17 avisos. Não executamos testes instrumentados nem coletamos uso real.
- Chamada HTTP em porta temporária → recuperação híbrida → Ollama funcionou com
  mensagem/objetivo fictícios. O teste final com qwen2.5:3b recuperou CHUNK 02,
  CHUNK 00 e CHUNK 14, citou CHUNK 02 e sugeriu limites por aplicativo; nenhuma
  ferramenta foi executada. A porta temporária foi encerrada; o servidor habitual
  do usuário precisa ser reiniciado para carregar o código novo.
- Durante a integração, apareceram string "null", confusão entre situação do
  documento e uso observado e recusa de orientar sem ferramentas. Ajustamos schema,
  normalização e instruções. O teste posterior respondeu sem execução de ferramentas,
  mas ainda usou tom técnico/terceira pessoa. Isso é verificação funcional, não uma
  avaliação de qualidade: fidelidade e naturalidade ainda precisam de revisão.
- qwen3:4b foi experimentado uma vez, mas não retornou decisão válida; mantivemos
  qwen2.5:3b. Esse caso isolado não estabelece superioridade entre modelos.
- Ferramentas reais foram verificadas por testes de contrato, sem disparar
  notificações ou consultar histórico do aparelho nesta etapa. Validar visualmente
  o APK atualizado e a ponte autorizada no emulador continua sendo uma etapa manual.


## Railway + Gemini — primeira homologação (01/12/2026)

O primeiro Dockerfile usava somente biblioteca padrão e `--without-rag`.
Esse estado foi substituído: o Dockerfile atual carrega o pack RAG hospedado;
`Dockerfile.without-rag` preserva o diagnóstico sem recuperação.
Isso permite testar hospedagem e contrato antes de medir o RAG no limite de 1 GB;
não representa o MVP completo nem cumprimento do requisito de RAG.

Configuração manual no Railway, após disponibilizar este código na branch do fork:

| Campo | Valor |
| --- | --- |
| Source | `nkborba/Residencia_IA_CPS_FluIA`, branch `androidAPI` |
| Root Directory | vazio (raiz do repositório) |
| Builder | Dockerfile da raiz, detectado automaticamente |
| Custom Build / Start Command | vazios; usar Dockerfile |
| Healthcheck Path | `/health` |
| Réplicas | 1 |
| `GEMINI_API_KEY` | chave já cadastrada, somente no servidor |
| `FLUIA_LLM_PROVIDER` | `gemini` |
| `FLUIA_LLM_MODEL` | `gemini-3.1-flash-lite` (default; ver nota de modelos e fallback) |
| `FLUIA_LLM_FALLBACK_MODEL` | opcional; default implícito `gemini-3.5-flash-lite` só quando o primário é `gemini-3.1-flash-lite`. Vazio desativa. |
| `FLUIA_CHAT_TOKEN` | segredo aleatório com pelo menos 32 caracteres |
| `FLUIA_CORS_ORIGINS` | opcional; origens HTTPS explícitas separadas por vírgula (nunca `*`) |

O usuário confirmou em 01/12/2026 que cadastrou o token no Railway; seu valor não
foi inspecionado. Para substituir, gere com `openssl rand -hex 32` ou em um
gerenciador de senhas. Ele é diferente da chave Gemini.
`HOST=0.0.0.0` vem da imagem e `PORT` é fornecida pelo Railway. O processo não
carrega `.env` automaticamente. Não copie `.env` para a imagem nem para o Git.
Após revisar as mudanças pendentes, aplicar deployment e usar Generate Domain.
`GET /health` deve retornar provider `gemini` e rag `true` no deployment atual; isso comprova apenas
inicialização, não uma chamada bem-sucedida ao Google. `/chat` exige o header
`Authorization: Bearer <FLUIA_CHAT_TOKEN>`; sem ele retorna 401.

O token compartilhado (`FLUIA_CHAT_TOKEN`) serve somente à homologação/diagnóstico
controlado. Não embutir em APK ou URL. No Android, o fluxo normal é login Firebase;
o token temporário em memória aparece só na área técnica (tela secreta), com texto
explicativo — ver “Autenticação do chat HTTPS” no README da raiz do produto.
Flutter e frontend web estão fora do escopo. CORS é uma restrição de navegadores
para chamadas entre origens diferentes e não é necessário para o Android nativo.

No modo Gemini, mensagens e resumo enviados ao chat saem do Railway e chegam à
API do Google. Usar contexto sintético nesta homologação; coleta real e envio de
telemetria exigem consentimento e revisão de retenção/termos do provedor. O backend
não persiste conversas nem registra conteúdo. Ferramentas Android ficam desativadas.

Há limite global de 30 requisições/minuto e duas inferências simultâneas por processo,
sem fila persistente. Isso não é teto financeiro: configurar quotas e alertas no
provedor. O servidor HTTP padrão é uma etapa de homologação; endurecimento operacional,
monitoramento e avaliação MLOps permanecem pendentes. Autenticação individual e
RAG hospedado já foram implementados. Persistência de conversas não é requisito.

### Histórico: primeira homologação pública sem RAG — 02/12/2026

- Domínio: `https://residenciaiacpsfluia-production.up.railway.app`
- `GET /health` → `200` com `provider=gemini`, `rag=false`, `protocol_version=3`
- `POST /chat` sem Bearer e com Bearer inválido → `401`
- Status determinístico autenticado (“Como estou?”) → `200`, sem chamada Gemini
- Contexto fictício autenticado → `200` com `gemini-3.1-flash-lite`
- `ListModels` nesta conta listou `gemini-2.5-flash-lite` e `gemini-3.1-flash-lite`.
  O `generateContent` de `gemini-2.5-flash-lite` retornou `http_404:NOT_FOUND` com o
  adaptador anterior (incl. `thinkingConfig.thinkingBudget=0`). Não afirmar que o
  ID “não existe”; o padrão validado e o default do código passaram a
  `gemini-3.1-flash-lite`. Troca de modelo: variável `FLUIA_LLM_MODEL` no Railway.

### Logs operacionais sanitizados — 07/12/2026

O deploy Railway antes só mostrava boot/healthcheck: falhas de recomendação
voltavam HTTP 200 com `reason_code` e **não** geravam linha em stderr.

Agora o stderr recebe linhas `fluia_*` (módulo `ops_log.py`), sem chave, Bearer,
prompt, perfil, uso ou UID:

| Prefixo | Quando |
| --- | --- |
| `fluia_gemini` | generate/embed: `outcome=ok\|error\|retry\|fallback`, `model`, `reason`, `ms` |
| `fluia_rec` | `/recommendations/*`: `status`, `reason`, `suggestions`, `subject`, `ms` |
| `fluia_chat` | `/chat`: sucesso ou 503 sanitizado |
| `fluia_http` | 400/401/429 de contrato/auth/orçamento |

No painel Logs do Railway, filtre por `fluia_gemini` ou `fluia_rec` após pedir
sugestão. Valores inseguros viram `-`.

### Fallback de capacidade 3.1 → 3.5 — 07/12/2026

Em homologação, `gemini-3.1-flash-lite` passou a responder com frequência
`http_503:UNAVAILABLE` (“high demand”). `gemini-2.5-flash-lite` não ficou
disponível para novas contas nesta chave. Diagnóstico direto à API Google
confirmou o 503 no modelo; o FluIA só propagava o `reason_code`.

Comportamento atual do adaptador (`gemini_client.py`):

1. Mantém uma repetição HTTP 502/503/504 no **mesmo** modelo.
2. Se o modelo pedido for `gemini-3.1-flash-lite` e a falha continuar sendo de
   capacidade (502/503/504), tenta **uma vez** `gemini-3.5-flash-lite`.
3. Não troca provedor, não pula RAG/revisão e não faz fallback em 401/403/429
   nem em resposta inválida.
4. Em stderr: `fluia_gemini fallback primary=… secondary=… reason=…` (sem chave
   nem corpo upstream). `/health` pode expor `model_fallback` quando aplicável.
5. `FLUIA_LLM_FALLBACK_MODEL` sobrescreve o secundário; string vazia desativa.

Isso é mitigação operacional transitória, não garantia de disponibilidade do
Google. Se o 3.5 também falhar, o app continua recebendo `http_503:UNAVAILABLE`.

### Auth individual (passo 6) — Firebase, sem persistência de chat

O Railway **não** guarda conversas nem senhas. Contas ficam no **Firebase Authentication**.
O backend valida o ID token com Identity Toolkit `accounts:lookup` quando
`FLUIA_FIREBASE_PROJECT_ID` **e** `FLUIA_FIREBASE_WEB_API_KEY` estão definidos.
Só o project id (via `tokeninfo` GET) é frágil com JWT longos e pode gerar 401
mesmo com login correto no app. Opcional: `FLUIA_FIREBASE_ALLOWED_EMAILS`.
O `FLUIA_CHAT_TOKEN` continua como fallback de diagnóstico.

No Android, Firebase Auth só compila se existir `android/app/google-services.json`
(gitignored; use `google-services.json.example` como referência). Sem esse arquivo,
o APK mantém só o token em memória. Com o JSON:

1. Firebase Console → Authentication → e-mail/senha → criar os 6 usuários.
2. Baixar `google-services.json` do app `com.fluia.fluiagent`.
3. Railway Variables:
   - `FLUIA_FIREBASE_PROJECT_ID=fluia-aaac3` (ou o ID do projeto)
   - `FLUIA_FIREBASE_WEB_API_KEY=` chave em Configurações do projeto → Geral
     (“Chave de API da Web” / `current_key` do JSON — não commitá-la)
   - opcional: `FLUIA_FIREBASE_ALLOWED_EMAILS=a@…,b@…`
4. Rebuild/install do APK com a URL HTTPS; login no Assistente com e-mail/senha.
5. App Distribution: distribuir esse APK; cada tester usa a própria conta.

`/health` anuncia `auth_modes` (`shared_bearer`, `firebase`) sem expor segredos.
CORS web permanece desligado até `FLUIA_CORS_ORIGINS`.

### RAG hospedado + MLOps incremental (passo 7)

Torch+Chroma+MiniLM (~1,6 GB no venv local) é desproporcional ao Railway Hobby.
A adaptação: **pack versionado** com embeddings Gemini (`gemini-embedding-001`,
768 dims) + BM25 + RRF em runtime leve (`requirements-hosted.txt`).

- Pack: `rag_agente_acao/data/hosted_pack/` (gerado por `prepare_hosted_pack.py`)
- Dockerfile padrão sobe **com RAG** (`FLUIA_RETRIEVAL_BACKEND=hosted`)
- Rollback de transporte puro: `Dockerfile.without-rag`
- `/health` expõe `rag`, `retrieval_backend`, `embedding_model`, `chunks`, `source_sha256`
- MLOps mínimo: `chat_service/mlops/` (manifesto + `eval_retrieval.py`); sem MLflow
  nem treino automatizado nesta etapa

Após o deploy do novo Dockerfile, `GET /health` deve mostrar `"rag": true`.
Perguntas abertas no Assistente passam a recuperar chunks; “Como estou?” continua
determinístico. Avaliação de geração/fidelidade permanece pendente.

Avaliação corrigida e limitações: [mlops/README.md](mlops/README.md). Os resultados
antigos com vetor fixo não validam a recuperação semântica.

### Diagnosticar recomendações indisponíveis (07/12/2026)

No Railway, abra o serviço → deployment ativo → **Deploy Logs** (ou
**Observability → Logs**). Procure `fluia_recommendation` e repita uma solicitação no
app. Logs de build só mostram a compilação; não mostram a chamada ao Gemini.

O backend registra JSON por etapa:

- `retrieval`: recuperação RAG, incluindo embedding da consulta;
- `generation`: geração da proposta;
- `review`: inferência da revisão semântica.

As etapas compartilham `diagnostic_id` aleatório gerado no servidor (também devolvido
como `diagnosticId` no JSON). Campos: etapa, modelo, resultado, duração e código de
erro sanitizado. Não são registrados perfil, conta, apps usados, prompts, respostas,
chaves ou corpo do erro do provedor. `unknown` no modelo significa indisponível no
objeto de configuração, não que houve troca automática de modelo.

Exemplo fictício: `stage=retrieval`, `outcome=error`, `reason=http_503:UNAVAILABLE`
indica indisponibilidade no provedor durante a recuperação; trocar o modelo de geração
não corrigiria necessariamente o embedding. `stage=generation` ou `review` localiza a
falha na inferência correspondente. `outcome=ok` significa que a chamada retornou,
não que uma proposta foi aprovada: consulte `review`/`reason_code` na resposta para
recusa por falta de evidência/perfil. Uma falha de inferência pode aparecer num HTTP
200 do nosso endpoint com `status=unavailable`; não filtre apenas HTTP 503 do Railway.

`/health` expõe `recommendation_diagnostics: 1` e `deployment_commit` (variável
`RAILWAY_GIT_COMMIT_SHA`, ou `unknown` localmente). Health confirma serviço ativo,
não consulta Gemini. Verifique a revisão implantada antes de procurar logs novos.
Ainda não houve diagnóstico de uma falha real posterior à instrumentação; reproduza
no app e preserve horário, etapa e código para investigação. Não troque provedor/modelo
ou aumente repetições sem identificar a etapa e a causa.
