# Avaliação de recuperação e rastreio mínimo

O avaliador usa **embeddings reais Gemini** para cada pergunta sintética, com o
mesmo `HostedRecuperadorAgente` do backend: embeddings + BM25 + RRF, k=3.
O antigo vetor médio fixo foi removido do avaliador; resultados antigos não são
avaliação semântica válida. Testes offline continuam isolados da avaliação real.

## Executar uma avaliação pontual

Na raiz do produto, com dependências de `chat_service/requirements-hosted.txt`:

```sh
python chat_service/mlops/eval_retrieval.py --live --record
# Alternativa: ler apenas GEMINI_API_KEY de um arquivo local ignorado pelo Git
python chat_service/mlops/eval_retrieval.py --live --env-file .env --record
```

`--live` explicita que dez perguntas sintéticas serão enviadas ao Google (pode
consumir quota/cobrança). Não há servidor local permanente, coleta Android ou
chamada de geração. Em CI, usar job manual com secret, nunca secret em PR externo.
A CI atual executa somente testes offline; não executa essa avaliação real.

`retrieval_cases.json` contém oito casos respondíveis e dois sem evidência, incluindo
paráfrase e preferência contrária a uma estratégia. Rótulos foram propostos a partir
dos chunks e **aguardam revisão humana**. São desenvolvimento, não teste final nem
validação das pesquisas citadas. Não ajustar parâmetros e depois reportar estes
mesmos exemplos como teste independente. Acrescentar conjunto final separado após
revisar critérios, corpus e rótulos.

Métricas nos casos respondíveis: Hit@3, Precision@3, Recall@3 e MRR@3. Casos sem
evidência são reportados separadamente: o RRF atual sempre retorna candidatos.
Isso expõe ausência de abstenção no retrieval, não mede alucinação da geração.
Não interpretar score RRF/similaridade como probabilidade.

## Registros e gates

`--record` grava JSON em `chat_service/mlops/runs/` (ignorado pelo Git). Inclui casos
recuperados, métricas, commit/árvore dirty, Python, hashes do corpus/pack/casos/código/
requirements, modelo, dimensão e parâmetros. Para colaboração, guardar esses JSONs
sintéticos como artefatos de CI; execução local sozinha não compartilha resultados.
Modelo remoto pode mudar: identificação de modelo não garante reprodução bit a bit.

Sem limiar definido, gate fica `not_configured`; saída zero significa execução
concluída, não modelo aprovado. Para um gate técnico escolhido explicitamente:

```sh
python chat_service/mlops/eval_retrieval.py --live --record --min-hit-rate 0.8
```

0.8 é exemplo, não critério científico aprovado. Falha no gate retorna 1; erro de
API/configuração retorna 2. Nunca há fallback para vetor falso. Corpus diferente
do manifesto ou rótulo de chunk inexistente bloqueiam avaliação antes das chamadas.

## Validação e pendências

Testes: `python -B -m unittest discover -s chat_service -v`.
Não confundir métricas com testes de contrato. Ainda faltam revisão dos rótulos e
fontes, teste final independente, avaliação humana de fidelidade/citações/abstenção,
contradições e prompt injection na geração, comparações de baselines e integração da
rede neural/analista. Não há MLflow ou treinamento automatizado; não são necessários
para corrigir esta avaliação. Flutter/web fora do escopo; sem persistência de chat.

## Execução real — 02/12/2026

Comando executado: `chat_service/.venv/bin/python -B chat_service/mlops/eval_retrieval.py --live --env-file .env --record`.
Python 3.14.7; `gemini-embedding-001`, 768 dimensões; k=3. Dez consultas sintéticas,
nenhuma geração ou coleta. Registro local:
`runs/retrieval_20261202T145315504335Z.json` (não versionado).
HEAD `76da247`, árvore com alterações; hashes exatos registrados no JSON.

- Oito casos respondíveis: Hit@3=1, Recall@3=1, Precision@3=0,375 e MRR@3=0,875.
- Dois casos sem evidência: ambos retornaram candidatos; nenhum crédito de acerto.
- A paráfrase sobre alertas recuperou o esperado na segunda posição.
- O caso que rejeita escala de cinza recuperou CHUNK 00 primeiro e o esperado
  CHUNK 02 em segundo. Hit@3 sozinho oculta essa limitação; não alteramos o ranking
  para otimizar estes casos. Avaliar respeito às restrições na decisão/geração.
- Esses rótulos não são exaustivos: outros chunks podem ser parcialmente pertinentes.
  Precision/Recall são relativas aos rótulos provisórios, não relevância definitiva.
- Sem gate configurado e sem aprovação científica. 53 testes offline passaram,
  incluindo métricas, negativos, rótulos inválidos e falha de gate com saída não zero.

Próximo incremento: revisar rótulos com o time, ampliar/separar casos de desenvolvimento
 e teste final, avaliar geração com rubrica de fonte, fidelidade, restrições e ausência
de evidência. Manter testes de injeção separados de simples matching de IDs.

## Continuidade — 03/12/2026

O time informou testes com usuários adicionados e dispositivos reais. Isso valida
o fluxo experimentado, não a eficácia das recomendações ou do modelo. Botões de
cadastro/recuperação de senha permanecem no fim do backlog por decisão do produto.

Incremento isolado: `chat_service/analyst_input.py`, função
`prepare_analyst_input(context, now_ms=...)`, prepara fatos do contrato de foco v1.
Não é chamado por endpoints nem pela UI; não executa analista, MLP ou agente de ação.
Preserva milissegundos e a meta da própria sessão, distingue meta alterada e rejeita
ausência de objetivo salvo, sessão inativa, leitura indisponível, ausência de eventos,
relógios inconsistentes e dados com mais de 45 s (mesma janela de `focus_summary`).
O horário do consumidor também impede que um snapshot antigo pareça atual.
O início é inferido de fim menos duração, conforme construção de `FocusSession`
no monitor atual; não adicionar pausas/extensões sem revisar esse contrato.
Relógios cliente/servidor divergentes podem causar abstenção. A fonte é relato do
cliente, não telemetria autenticada. `prediction` permanece `None`; uso estimado
não mede atenção, saúde ou aprendizado. Nenhum dado é salvo/enviado pelo módulo.

Validação atual: `chat_service/.venv/bin/python -B -m unittest discover -s chat_service -v`:
59 testes passaram, seis novos com fixtures sintéticas. Não houve treinamento,
coleta, inferência externa, deployment nem alteração Android.

Reaproveitamento inspecionado (não integrado):
- `origin/feature/integracao-analista-acao`, commit `a2021c62b02c0504bae86ee083fb1351702d6d86`:
  contratos, diagnóstico, ponte para ação e verificações de restrições; protótipo
  contém perfis simulados e dependências locais. Adaptar seletivamente ao backend.
- `origin/Rede_neural`, commit `efec3e96a59623cfcb5c29fd3c0e5f05bfdabf73`:
  notebook de classificação com rótulos por regras e variáveis como sono, humor e
  estresse, ausentes no contrato Android. Não preencher com valores inventados nem
  apresentar classificação como diagnóstico clínico ou validação com pessoas.

Próximos passos propostos, ainda não implementados:
1. Analista recebe fatos com janela/origem, distingue evidências e hipóteses; agente
   de ação recupera fontes e propõe uma estratégia respeitando restrições. Validar
   proposta e fontes antes do cartão. Sem dados/evidências, abster-se. Notificações
   continuam determinísticas; não autorizar ações no dispositivo só por texto LLM.
2. Definir alvo preditivo e features disponíveis antes de adaptar a MLP. Comparar
   regra, classe majoritária e regressão logística; separar participantes/tempo de
   acordo com o objetivo. Dados sintéticos servem à demonstração, não à eficácia.
3. Revisar exemplos de recuperação e, separadamente, geração: números fiéis à
   entrada, suporte de cada afirmação pela fonte, respeito às restrições, abstenção
   e resistência a instruções dentro de documentos. Registrar revisão humana e
   falhas, mantendo desenvolvimento e teste final separados.

GitHub Actions, Firebase App Distribution e Railway formam a base de CI/CD e
operação. Pack versionado e avaliações registradas acrescentam MLOps inicial,
mas não completam treinamento, registro/promoção de modelos e monitoramento de
qualidade. MLflow é ferramenta opcional para rastrear experimentos/artefatos;
MLP é uma arquitetura neural; fidelidade é um critério de avaliação das respostas.
Por enquanto, manter registros JSON versionáveis/artefatos de CI e revisão humana
é suficiente; não adicionar um servidor MLflow antes de haver necessidade real.
