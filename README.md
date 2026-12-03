# FluIA · Agente Analista e Agente de Ação

O Analista recebe um alerta do monitor, cruza o uso do dispositivo com o perfil e gera o diagnóstico. Quando o caso pede uma intervenção, a Ação consulta a base de conhecimento e devolve uma proposta para o Analista revisar.

| Branch | Responsável | Escopo |
| --- | --- | --- |
| `integracao/agentes` | Lucas e Vicente | Base comum com a demonstração integrada dos dois agentes |
| `trabalho/agente-analista` | Lucas | Diagnóstico, perfil, prompts e revisão de propostas em `simples_langchain/` |
| `trabalho/agente-acao` | Vicente | Busca RAG, decisão e ferramentas em `rag_agente_acao/` |

As branches de trabalho partem de `integracao/agentes`. Abra os PRs com essa branch como destino. Se uma mudança afetar o formato do diagnóstico ou da proposta, revise com os dois responsáveis o contrato em [`contrato_acao.py`](simples_langchain/contrato_acao.py) e a adaptação em [`ponte_acao.py`](simples_langchain/ponte_acao.py).

## Demonstração e testes

Siga o [guia de preparação](simples_langchain/README.md#preparar-o-ambiente) e execute na raiz do repositório.

```bash
python simples_langchain/demo_integracao.py --menu
```

Para rodar os testes de diagnóstico e integração com respostas simuladas dos modelos, use o mesmo ambiente Python.

```bash
python -m pip install pytest
PYTHONPATH=simples_langchain python -m pytest simples_langchain/tests
```

O [roteiro da apresentação](simples_langchain/ROTEIRO_APRESENTACAO.md) indica onde estão os prompts e quais funções recebem e devolvem os dados de cada etapa.
