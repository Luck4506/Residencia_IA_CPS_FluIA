# FluIA — prova de conceito Flutter

Branch `codex/flutter-web-poc`. Experimento incremental, não migração aprovada.
Interface Material com foco, contexto sintético e chat HTTP real. Python/RAG/Ollama
são reaproveitados. Sem sensores, permissões, notificações ou API Android.

## Executar

Instale Flutter stable conforme https://docs.flutter.dev/install/manual.
Use a versão registrada na seção de validação abaixo e o `pubspec.lock`.

```sh
cd flutter_poc
flutter pub get
flutter test
flutter analyze --no-fatal-infos
flutter build web --no-web-resources-cdn
python3 tool/serve.py
```

Abra http://127.0.0.1:8080. O servidor só escuta loopback e encaminha `/chat` para
`127.0.0.1:8765`, evitando CORS e mudanças na ponte existente. Não é servidor de
produção. O build sem CDN evita buscar CanvasKit externamente durante a abertura.

Em outro terminal, na raiz do repositório, siga `chat_service/README.md` para
preparar e iniciar o backend real com RAG/Ollama. Não exporte
`FLUIA_ANDROID_TOOLS_TOKEN` nesta PoC: ferramentas Android devem ficar desativadas.
Não é necessário preparar Android Studio ou conectar aparelho.

Para apenas verificar o contrato sem modelos, inicie:

```sh
python3 chat_service/server.py --without-rag
```

Envie **Como estou?**: essa rota responde deterministicamente ao cenário sintético,
sem inferência. Outras perguntas nesse modo precisam de Ollama e não usam RAG.
O botão de sugestão preenche a mensagem; enviar continua sendo ação explícita.
Falhas do backend são erros visíveis, nunca respostas fictícias de sucesso.

Para servidor externo, `--dart-define=API_BASE_URL=https://...` configura a origem
na compilação; não inclua credenciais. O servidor externo precisa de HTTPS e CORS
restrito, ou proxy de mesma origem. Isso muda o destino das mensagens; informar
usuários e configurar autenticação antes de dados reais. O token da ponte Android
não pertence ao navegador. Não há persistência de conversa nesta PoC.

## Plano de paridade com Kotlin

| Ordem | Funcionalidade existente | Trabalho / aceite |
|---|---|---|
| 1 | Chat e evidências | Preservar histórico visível, detalhes das fontes, erros e timeout; testes de contrato e RAG real; revisão humana de fidelidade |
| 2 | Navegação, início e hábitos | Portar telas essenciais, estados sem dados/erro e períodos; manter indicação de demonstração, sem confundir exemplo com telemetria |
| 3 | Metas diárias | Criar domínio Dart e armazenamento local por plataforma; salvar/pausar/excluir; testes de isolamento entre meta diária e sessão |
| 4 | Uso Android | Plugin/MethodChannel com Kotlin existente: UsageStatsManager, permissão/revogação e consulta explícita; web informa indisponibilidade; nunca simula sucesso |
| 5 | Monitor de foco | Reutilizar serviço Kotlin, lifecycle, eventos e persistência; validar background, interrupção, reinício e expiração em dispositivo; Flutter não mantém serviço via timer de UI |
| 6 | Ferramentas autorizadas | Reutilizar executor Kotlin; retornar propostas pela API, autorização local, idempotência; descontinuar dependência ADB somente com substituto testado |
| 7 | Privacidade e boas-vindas | Explicar coleta/destino; exclusão por escopo, retenção e consentimento; não prometer apagar logs remotos com botão local |
| 8 | Distribuição | Gerar scaffold Android em pasta própria, configurar SDK/manifest/assinatura; APK CI, testes instrumentados e homologação. Não sobrescrever android/ atual |
| 9 | Revamp final | Reduzir densidade textual; tokens claro/escuro, WCAG 2.2 AA, teclado, leitor de tela, zoom e contraste medido; revisão por tela |

Acessibilidade básica começa agora (rótulos, Material, estado de carregamento,
rolagem); isso não equivale a auditoria WCAG. A interface é compartilhável, mas
web não acessa estatísticas de outros apps. No desktop a coluna é limitada a 520
pixels; no celular adapta-se à largura. A barra do navegador continua presente.

Critério para decidir migração: todos executam a web, contrato backend passa,
usabilidade é revisada e uma fatia do plugin Android é validada antes de reescrever
as demais telas. MLOps segue o plano no README principal e independe dessa decisão.

## Validação executada — 01/12/2026

- SDK temporário `/tmp/fluia-flutter-sdk`: Flutter 3.50.1, revisão ae9b586f34,
  Dart 3.14.0; dependências resolvidas em `pubspec.lock`.
- `flutter test`: 3 testes aprovados (contrato, rejeição de erro/protocolo e widget).
- `flutter analyze --no-fatal-infos`: sem erros, um aviso informativo de depreciação
  de `package:flutter/material.dart` nessa versão. Mantido nesta PoC; avaliar
  migração para material_ui ao consolidar a versão do SDK, antes da paridade completa.
- `flutter build web --no-web-resources-cdn`: aprovado, resultado em `build/web`
  (ignorado pelo Git); dry run Wasm aprovado, mas o artefato entregue é build web padrão.
- `python3 -B -m unittest discover -s flutter_poc/tool -v`, na raiz: 4 aprovados.
- `chat_service/.venv/bin/python -B -m unittest discover -s chat_service -q`:
  26 aprovados. Python do sistema também executou a suíte, mas ignorou um teste
  por ausência de dependência; o ambiente virtual executou todos.
- Navegador: carregamento, preenchimento e envio de “Como estou?” via proxy
  para a ponte existente, protocolo 3. Resposta mostrou 2 min de limite 5 min
  e objetivo sintético. Rolagem e apresentação visual inspecionadas.
- A ponte existente anunciou RAG ativo, 14 chunks, qwen2.5:3b e ferramentas
  desativadas. A pergunta de estado usa regra determinística: esta verificação
  NÃO executou inferência LLM nem avaliou qualidade RAG. O serviço não foi reiniciado.
- Não houve coleta Android, treinamento, publicação externa ou configuração de
  contas. APK, TalkBack, zoom/reflow em múltiplos tamanhos e auditoria WCAG ficam pendentes.

O SDK em `/tmp` pode ser removido pelo sistema. Para uso contínuo instale a versão
indicada em local próprio; não versione SDK, build nem caches. O servidor da PoC
usa a porta 8080; encerre-o com Ctrl+C no terminal quando não precisar mais.
