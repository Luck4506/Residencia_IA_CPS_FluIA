# MLOps incremental (passo 7)

Rastreio mínimo, sem MLflow obrigatório nesta etapa.

## O que versionar

| Artefato | Onde |
|---|---|
| Hash da base Markdown | `hosted_pack/manifest.json` → `source_sha256` |
| Modelo de embedding | `embedding_model` no manifesto e `/health` |
| Backend de retrieval | `retrieval_backend` em `/health` (`hosted` / `local`) |
| Revisão do agente | `agent_revision` em `/health` |
| Modelo LLM | `FLUIA_LLM_MODEL` / `/health` |
| Avaliação de recuperação | `chat_service/mlops/runs/*.json` (gerados, não secrets) |

## Comandos

```sh
# Pack hospedado (precisa GEMINI_API_KEY; não commitá-la)
python chat_service/prepare_hosted_pack.py

# Avaliação só de recuperação (mock de embeddings nos testes; real no comando abaixo)
python chat_service/mlops/eval_retrieval.py --record
```

`runs/` fica no `.gitignore` exceto o README. Não declarar treinamento, MLflow
ou rede neural como implementados só por existir esta pasta.
