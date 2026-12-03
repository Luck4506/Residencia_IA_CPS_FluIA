# Protótipo integrado do FluIA

A branch `integracao/agentes` demonstra uma rodada completa. O monitor simulado entrega um alerta e o relatório de uso. O Analista compara os dados com as metas do perfil e decide o encaminhamento. Quando o caso pode seguir, o Agente de Ação consulta a RAG, propõe uma estratégia e devolve a recomendação para o Analista aprovar ou recusar.

## Preparar o ambiente

Use Python 3.12 e deixe o Ollama local aberto com o modelo `qwen2.5:3b` instalado. Execute na raiz do repositório.

```bash
python3.12 -m venv venv
source venv/bin/activate
python -m pip install 'pydantic>=2,<3' -r rag_agente_acao/requirements.txt
```

A busca híbrida combina busca semântica no ChromaDB com busca lexical BM25. A busca semântica usa o modelo de embeddings `sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2`. Se precisar criar o índice Chroma a partir do PDF com a base da Ação, rode a ingestão fornecida pela própria branch.

```bash
python rag_agente_acao/util/ingestao.py
```

## Executar

Para escolher um cenário e voltar ao menu depois de cada rodada, use:

```bash
python simples_langchain/demo_integracao.py --menu
```

| Opção | JSON | O que demonstra |
| --- | --- | --- |
| 1 | [monitor_tiktok.json](dados_analista/monitor_tiktok.json) | Excesso da meta às 18h05, fora do horário de silêncio |
| 2 | [monitor_tiktok.json](dados_analista/monitor_tiktok.json) | O mesmo relatório, avaliado às 16h, com encaminhamento bloqueado |
| 3 | [monitor_instagram.json](dados_analista/monitor_instagram.json) | Oito aberturas do Instagram durante o estudo |
| 4 | [monitor_whatsapp.json](dados_analista/monitor_whatsapp.json) | WhatsApp previsto no perfil como ferramenta de trabalho, sem evidência de prejuízo |
| 5 | Caminho informado no menu | Outro relatório no contrato do monitor. As regras de horário usam a hora atual |
| 0 | | Sai do menu |

Para rodar uma vez com o mock padrão, use:

```bash
python simples_langchain/demo_integracao.py
```

O caso usa 58 minutos de TikTok entre 14h e 16h, com meta diária de 40 minutos. O processamento simulado às 18h05 acontece fora do horário de silêncio. O terminal mostra o diagnóstico, os IDs recuperados da RAG, a proposta gerada e a decisão do Analista. A decisão depende da pertinência da proposta, das regras do perfil e da fundamentação nos trechos recuperados. A rodada termina na decisão de revisão.

Para repetir o mesmo caso durante o horário de silêncio, use:

```bash
python simples_langchain/demo_integracao.py --em 2026-10-29T16:00:00-03:00
```

Nesse horário, o diagnóstico fica confirmado, com encaminhamento bloqueado pela limitação do perfil. A Ação só é chamada quando o diagnóstico sustenta uma proposta e o encaminhamento é permitido.

## Contrato de entrada do monitor

O exemplo completo está em [monitor_tiktok.json](dados_analista/monitor_tiktok.json). A opção `--entrada caminho.json` lê outro arquivo com o mesmo formato e avalia as regras do perfil na hora atual. A opção `--json` disponibiliza as etapas em JSON.

| Campo | Quem fornece | Conteúdo |
| --- | --- | --- |
| `alerta_id` e `fuso` | Script de monitoramento | Identificador do alerta e fuso do dia local |
| `alerta` | Script de monitoramento | Usuário, origem, motivo, instante, período e pacote do app associado |
| `relatorio_uso` | Adaptação do relatório Android | Status de acesso, `requestedPeriod`, `collectedAt`, `source`, `precision` e lista `apps` |
| `apps[]` | Relatório Android | `packageName`, `appName`, `foregroundTimeMs` em milissegundos e `category` opcional |

No Android, o `UsageRepository` consulta a `UsageStatsManager` e entrega totais agregados em primeiro plano. O transporte até o Analista está representado pelo arquivo JSON do monitor. A variante `simulated_exact_window` permite exercitar o fluxo completo com dados fictícios exatos. Relatórios reais da `UsageStatsManager` ou simulados com `android_aggregated_not_exact` preservam a ressalva de agregação. Nessa condição, o protótipo deixa inconclusiva a comparação com o limite diário. Se o monitor obtiver contagens de abertura de outra fonte válida, ele as envia no alerta.

O Analista consulta metas e limitações em [perfis_integracao.json](dados_analista/perfis_integracao.json). A adaptação em [ponte_acao.py](ponte_acao.py) envia o diagnóstico, o evento, os objetivos e as regras no formato `DiagnosticoEntrada`. Ela chama o recuperador híbrido e o motor de decisão da Ação, que retorna estratégia, tool, parâmetros e a referência usada. Os trechos recuperados seguem com a proposta para a revisão. Diagnóstico, proposta e decisão usam o mesmo `diagnostico_id`.

O protótipo termina na avaliação do Analista. A função `AgenteAcao.executar()`, disponível na Ação isolada, também invoca ferramentas simuladas. No fluxo integrado, `ponte_acao.py` chama as etapas de recuperação e decisão separadamente para que a revisão venha antes de qualquer execução.

Para a futura API, o monitor poderá entregar o mesmo objeto a `analisar_entrada()`, depois de vincular a identidade ao dispositivo autenticado.

Veja a [ordem da demonstração e o mapa do código](ROTEIRO_APRESENTACAO.md).

Referências para os campos e a precisão da coleta. [Integração do Android no FluIA](https://github.com/Luck4506/Residencia_IA_CPS_FluIA/blob/androidAPI/android/INTEGRACAO_AGENTES.md) · [UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager)
