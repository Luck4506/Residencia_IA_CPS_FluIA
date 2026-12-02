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
