# Organização dos agentes da demo local

```text
agente_analista/
  agente.py, fluxo.py        Parecer, encaminhamento e revisão
  perfil/, sinais/           Cadastro, histórico e modelos de sinais
  rag/                      Consultas, busca híbrida, catálogo e PDFs licenciados
agente_acao/
  integracao_analista.py     Contrato de entrada e execução em subprocesso
  orientacoes.py             Proposta de orientação local
  rag/                      Recuperação, fontes e pacote hospedado
local_demo/                 Ponte e contrato com o Android
chat_service/               Servidor, preparação do índice e testes do contrato
```

O código da demo usa os dois pacotes acima. Os imports e comandos antigos continuam disponíveis por módulos de compatibilidade. Os caminhos antigos dos recursos apontam para os arquivos canônicos. O comando de preparação grava o Chroma em `agente_acao/rag/base_conhecimento`. A leitura ainda encontra o índice já preparado em `rag_agente_acao/data/base_conhecimento` se o novo estiver ausente. Ambos são ignorados pelo Git.

## Reproduzir em uma cópia de teste

Na raiz da cópia, com o Python e o SDK indicados no [guia da demo](README.md):

```sh
export HF_HUB_OFFLINE=1 HF_HUB_DISABLE_TELEMETRY=1 TRANSFORMERS_OFFLINE=1
export ANONYMIZED_TELEMETRY=False
"$FLUIA_PYTHON" -B -m agente_analista.rag.ingestao
"$FLUIA_PYTHON" -B chat_service/prepare_rag.py
"$FLUIA_PYTHON" -B -m unittest discover -s chat_service -q
"$FLUIA_PYTHON" -B -m unittest -v local_demo.test_monitor local_demo.test_http
"$FLUIA_PYTHON" -B -m local_demo.server --help
"$FLUIA_PYTHON" -B chat_service/server.py --help
(cd android && ./gradlew --offline -PfluiaLocalDemo=true :app:assembleDebug :app:testDebugUnitTest)
```

Para repetir o teste Android com dados separados, selecione um emulador descartável e siga o [roteiro da prévia](MONITOR.md#prévia-com-emulador-isolado), usando o build `-PfluiaMonitorCheck=true` e a ponte de teste na porta 18766. O teste usou um cadastro fictício, autorização de uso no emulador e o app Relógio para gerar eventos reais.

## Resultado desta reorganização

- 107 testes Python aprovados e 1 opcional de Ollama ignorado. O smoke de compatibilidade confirmou 9 imports antigos e as entradas de linha de comando.
- 90 testes Kotlin aprovados. Os APKs local e de prévia compilaram na cópia isolada. A prévia pareou por ADB reverse, ativou o serviço e registrou revisão aceita com resposta fictícia e adesão não verificada. O card fictício apareceu em Início. O Android publicou a notificação de serviço 1866 e a de orientação de teste 1867.
- As consultas de teste devolveram os mesmos resultados antes e depois. O Analista carregou 25 registros científicos. A Ação reconstruiu os 14 trechos do índice, consultou também pelo caminho antigo e leu o pacote hospedado com embedding de teste.
- Ollama ponta a ponta, Gemini, build da imagem Docker e aparelho físico ficaram fora desta validação.
