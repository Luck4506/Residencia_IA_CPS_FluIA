# FluIA — Residência em IA

Aplicativo Android experimental e serviço de conversa do projeto FluIA.

## Agente RAG integrado — 27/11/2026

A ponte agora usa a recuperação híbrida e o motor de decisão de **Agente_Acao@cb66212**,
com ferramentas reais do Android quando a ponte técnica estiver ativada. RAG é o modo
padrão; não há fallback para dados simulados. Prepare o ambiente/índice e reinicie o
servidor conforme [chat_service/README.md](chat_service/README.md). A origem dos módulos
está em [rag_agente_acao/ORIGEM.md](rag_agente_acao/ORIGEM.md). A meta diária da interface
e a sessão de foco continuam separadas; analista e rede neural ainda não estão ligados.

## Interface Android — 26/11/2026

O design exportado do Stitch em `android/fluia_ui_design_system/` foi adaptado para Jetpack Compose, sem WebView ou dependências novas de interface. Os HTMLs originais foram preservados como referência.

No primeiro uso, a boas-vindas explica o app e pede, nesta ordem, acesso ao uso, notificações e, no Android que exige, rede local. A demonstração fica ativa por padrão. Um círculo roxo depois de FluIA indica esse modo; ele some quando a tela secreta troca para os dados do aparelho. A sugestão usa a consulta real quando ela existe e, sem isso, o exemplo da demonstração. Cores claras/escuras, cartões, espaçamento e hierarquia tipográfica seguem o export. As fontes remotas Red Hat Display/Commissioner não vieram no pacote: usamos a fonte sans-serif local do Android, sem requisições de fontes durante o uso.

### Comportamento e limites

- No modo Demonstração, resumo e gráficos são explicitamente fictícios (200 minutos no dia; média semanal inteira de 185 minutos). No modo Dados do aparelho, Início e Hábitos exibem somente relatórios Android, depois da autorização e do toque em **Consultar uso**. Trocar modo ou período não coleta dados; a troca de modo descarta a consulta anterior. Ausência de registros, falha ou recusa não são substituídas por exemplos nem apresentadas como uso zero.
- Objetivo, duração diária e pausa da meta atualizam a comparação. A meta demonstrativa permanece temporária. A **meta pessoal** é independente, começa sem configuração e pode ser salva, pausada ou excluída; usa escrita atômica em `noBackupFilesDir/daily-goal.json`. Todas as metas diárias se aplicam a todos os dias; lembretes e seleção de dias não foram ativados. O total real é uma soma de tempo em primeiro plano por aplicativo, com limitações de agregação do Android, e a comparação é aproximada. Não é uma medição exata de tempo de tela ou de uma sessão de foco.
- A aba Assistente no modo Dados do aparelho abre o chat existente diretamente. A consulta diária permanece local e não é anexada ao chat. O assistente demonstrativo usa texto ilustrativo, sem fingir uma resposta de LLM. A ação “Abrir assistente conectado” mantém o chat existente, seu tratamento de erro/permissão e o painel de foco. Ao enviar nesse chat, mensagens e contexto disponível da sessão seguem para a ponte no computador. Não foi realizada inferência como parte desta mudança visual.
- Privacidade permite limpar os dados consultados em memória, excluir a meta pessoal e acessar os controles de permissão e sessão de foco. Estatísticas diárias e sessão permanecem separadas. A confirmação de exclusão limpa somente as conversas locais em memória e a conversa ilustrativa; não promete apagar logs do servidor. O relatório de foco continua gerenciado no painel existente.
- A tela de fontes explica a falta de evidências na demonstração, sem inventar documento clicável ou referências. Integração de fontes reais no novo resumo permanece futura. A conexão de chat segue com o endereço do emulador: acesso ao agente a partir de um celular físico ainda requer configurar o transporte; consultar uso e salvar metas não dependem dele.
- Os estados técnicos de permissão, dados indisponíveis, carregamento e falha continuam nos componentes existentes. A prancha “Estados importantes” do export é referência de equipe, não uma aba do produto.

### Executar e verificar

Abra `android/` no Android Studio e execute a configuração `app`. O APK de desenvolvimento é gerado em `android/app/build/outputs/apk/debug/app-debug.apk`.

Na pasta `android/`:

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest --no-configuration-cache
```

O segundo comando exige um emulador ou dispositivo de teste. O Gradle usa a configuração de toolchain do projeto (Java 25). Foram usados o SDK/API 37, Gradle 9.6.0 e as dependências já declaradas. O teste `FluiaDesignTest` percorre a demonstração. `FluiaModesTest` usa relatórios sintéticos injetados para verificar consulta explícita, permissão/revogação, falha, ausência de dados, isolamento dos modos/metas e limites da barra inferior. Nenhum desses testes envia mensagens ou consulta estatísticas reais. Os testes unitários `DemoPresentationTest` verificam coerência dos totais e comparação com metas pausadas/alteradas.

Consulte também `android/INTEGRACAO_AGENTES.md`, `android/PLANO_USAGE_STATS.md` e `chat_service/README.md` para os componentes anteriores. Esta interface funcional não comprova eficácia comportamental nem qualidade dos modelos.

### Verificação executada

Em 26/11/2026: compilação debug concluída; 54 testes unitários aprovados; lint sem erros e com 19 avisos (dependências, recursos e sugestões de limpeza); dois testes instrumentados aprovados no Pixel 10 Pro/API 37, incluindo navegação, edição/pausa de meta, privacidade e restauração de estado. Boas-vindas, transparência e resumo também foram inspecionados visualmente no emulador. Sem consulta a estatísticas, início de monitor ou envio ao Ollama durante a validação.

### Correção da barra inferior

A `NavigationBar` ocupa o inset inferior do Android: o fundo dela chega até a borda e os rótulos ficam acima dos botões do sistema. O `Scaffold` não reserva esse espaço de novo. Nas telas sem essa barra, o conteúdo usa o mesmo inset uma única vez.
