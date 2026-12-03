# Roteiro de apresentação do FluIA

## Abertura

> Neste protótipo, um script simulado envia um relatório de uso do Android e um alerta. O Agente Analista interpreta os dados com base nas metas e limitações do perfil. O Agente de Ação consulta a base de conhecimento, propõe uma intervenção e devolve a proposta. O Analista toma a decisão final de aceitar ou recusar a proposta.

## 1. Mostrar a entrada

Abra [monitor_tiktok.json](dados_analista/monitor_tiktok.json). Mostre `alerta` e `relatorio_uso`. O primeiro vem do script de monitoramento e indica o motivo, o usuário e o período. O segundo simula o relatório da `UsageStatsManager`, com `requestedPeriod`, `collectedAt`, `source` e `apps`.

> Neste exemplo, o TikTok tem 3.480.000 milissegundos em primeiro plano entre 14h e 16h. Isso dá 58 minutos. A meta de 40 minutos por dia vem do perfil, em [perfis_integracao.json](dados_analista/perfis_integracao.json). O mesmo perfil declara horário de silêncio do FluIA das 13h às 18h nos dias úteis.

A precisão `simulated_exact_window` permite confirmar a comparação no exemplo. Um relatório agregado do Android tem cobertura aproximada e, para esse tipo de alerta, deixa o diagnóstico inconclusivo. O fluxo atual lê um JSON local.

## 2. Mostrar quem gera e encaminha o diagnóstico

Abra [demo_integracao.py](demo_integracao.py) e comece em `main()`. Ele carrega o JSON e chama `executar_fluxo()`. A partir daí, [integracao_android.py](integracao_android.py) recebe a entrada em `EntradaMonitor` e, em `analisar_entrada()`, entrega o alerta e seu relatório a `receber_alerta()`, de [analista.py](analista.py).

> A decisão de que 58 minutos ultrapassam a meta de 40 é calculada em Python, em `avaliar_limite_diario()`. O Ollama redige a síntese sobre os fatos calculados. O Analista também verifica o horário de silêncio para decidir se pode consultar a Ação.

- [uso_android.py](uso_android.py), `normalizar_relatorio()` verifica o usuário, o período, a origem e a precisão dos dados.
- [diagnostico.py](diagnostico.py), `gerar_diagnostico()` monta as seções do diagnóstico e chama `avaliar_limite_diario()` no caso do TikTok.
- [prompts_analista.py](prompts_analista.py) define `SYSTEM_PROMPT_DIAGNOSTICO`. [prototipo_analista.py](prototipo_analista.py) usa esse prompt em `completar_diagnostico()`. A chamada ao serviço local fica em [analista_ollama.py](analista_ollama.py), `responder_ollama()`.
- [integracao_android.py](integracao_android.py), `limitacao_vigente()` compara o horário do encaminhamento com a regra do perfil em seu fuso.

## 3. Mostrar o que mudou na Ação

Abra [ponte_acao.py](ponte_acao.py). `montar_entrada_acao()` reúne `diagnostico_id`, o texto do diagnóstico, o evento, as metas e as restrições. `propor_com_rag()` usa duas partes da nova versão da Ação em sequência.

| O que mostrar | Arquivo e ponto do código |
| --- | --- |
| Onde a Ação lê o diagnóstico | [modelos.py](../rag_agente_acao/agente/modelos.py), `DiagnosticoEntrada.from_dict()` |
| Onde o diagnóstico vira uma consulta | [recuperador.py](../rag_agente_acao/agente/recuperador.py), `RecuperadorAgente.construir_consulta()` e `recuperar()` |
| Onde a RAG combina os rankings | [busca_hibrida.py](../rag_agente_acao/util/busca_hibrida.py), `BuscaHibrida.buscar()` combina busca semântica com BM25 |
| Onde está o prompt da Ação | [prompts.py](../rag_agente_acao/agente/prompts.py), `SYSTEM_PROMPT_DECISAO` e `montar_prompt_decisao()` |
| Onde a Ação chama o Ollama | [decisor.py](../rag_agente_acao/agente/decisor.py), `MotorDecisao.decidir()` monta as mensagens e interpreta o JSON como `DecisaoAgente` |
| Onde estão as ferramentas simuladas | [ferramentas.py](../rag_agente_acao/agente/ferramentas.py), `CATALOGO_FERRAMENTAS` e `executar_ferramenta()` |

> A RAG recupera trechos por significado e por palavras. O prompt recebe os trechos, as regras do perfil e o catálogo de ferramentas. O modelo devolve uma estratégia, uma ferramenta com parâmetros e o ID do trecho que fundamenta a escolha. Ele também pode decidir que não cabe ação.

## 4. Mostrar a volta e a validação

Volte para [ponte_acao.py](ponte_acao.py). Mostre a conversão do retorno para `metodo_acao` e `justificativa`. Na demonstração, o catálogo permite uma proposta como `enviar_notificacao`, que traz o texto exato, a prioridade e o aplicativo. Depois a ponte devolve a proposta e os trechos recuperados ao orquestrador.

> O Analista revisa a mesma análise que gerou o diagnóstico. Ele verifica se a ferramenta e os parâmetros fazem sentido, se as referências vieram daquela consulta e se a proposta respeita o perfil. A decisão e a proposta carregam o mesmo ID do diagnóstico. Neste protótipo, a rodada termina nessa decisão.

- [contrato_acao.py](contrato_acao.py), `PropostaAcao` valida o formato e os parâmetros.
- [prototipo_analista.py](prototipo_analista.py), `avaliar_analise()` executa as verificações e usa `SYSTEM_PROMPT_AVALIACAO`, definido em [prompts_analista.py](prompts_analista.py), para avaliar pertinência, fundamentação e respeito ao perfil.
- [agente.py](../rag_agente_acao/agente/agente.py), `AgenteAcao.executar()` é o fluxo isolado do colega, que inclui a execução de ferramentas simuladas. A ponte chama `RecuperadorAgente` e `MotorDecisao` separadamente para reservar a revisão ao Analista.

## 5. Rodar no terminal

Com o ambiente do projeto e o Ollama prontos, execute na raiz da branch `integracao/agentes`.

```bash
python simples_langchain/demo_integracao.py
```

O padrão processa o caso às 18h05, fora do expediente. Mostre as três etapas do terminal e leia a decisão. A proposta depende da saída da LLM. Um trecho sobre limite por sessão pode motivar uma proposta que o Analista recusa, porque a meta do caso é o total diário.

Para mostrar a regra de silêncio, rode com o mesmo mock às 16h:

```bash
python simples_langchain/demo_integracao.py --em 2026-10-29T16:00:00-03:00
```

Mostre `confirmado` e `bloqueado_por_limitacao_do_usuario`. O diagnóstico continua válido e o encaminhamento termina nessa etapa. Acrescente `--json` quando quiser exibir o objeto de cada rodada.
