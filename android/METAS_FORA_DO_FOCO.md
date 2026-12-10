# Metas fora da sessão de foco

## O que entrou nesta versão

- A tela **Metas** mantém a referência diária de uso e agora permite informar um horário planejado de descanso e uma tolerância de 1 a 60 minutos.
- A pessoa ativa **Avisos automáticos das metas** separadamente. A configuração e a marca de aviso já enviado ficam em arquivos privados sem backup. Não há envio automático desses dados ao backend.
- Um serviço Android em primeiro plano consulta `UsageStatsManager` pelo repositório de uso já existente. Ele compara o uso observado com a referência diária e, na janela de oito horas após o horário planejado, com a tolerância noturna. Apps do próprio FluIA, do sistema e o launcher são ignorados.
- O serviço só verifica com acesso ao uso e notificações autorizados. Os avisos ficam em um canal de importância alta e saem no máximo uma vez por meta e dia civil. A sessão de foco continua independente.

## Relação com `trabalho/fluia-cenarios`

O cenário **Quatro horas de madrugada** da branch usa uma janela e totais fictícios para testar Analista, Ação e revisão. Sua configuração `horario_habitual_dormir` é declarativa: o cenário não observa o sono nem garante uma notificação. Nesta integração, a ideia do horário declarado virou uma meta local verificada com eventos reais. O simulador, a ponte para o Mac e as mudanças de cadastro/backend dessa branch continuam separados: misturá-los ao APK principal exigiria trazer também os contratos e consentimentos de `local_demo/`. Eles não foram copiados parcialmente para evitar uma análise remota sem as autorizações correspondentes.

## Como demonstrar

1. Abra **Metas**, salve uma meta diária ou configure **22:00** e uma tolerância de **5 min**.
2. Autorize o acesso ao uso e as notificações. Ative **Avisos automáticos das metas**.
3. A notificação persistente indica que o monitor está ligado. Depois do horário planejado, use outro app por pelo menos a tolerância escolhida e aguarde a próxima leitura, feita aproximadamente a cada minuto enquanto o Android mantiver o serviço ativo.
4. Veja o canal **Avisos de metas** nas configurações do sistema se o aviso não aparecer como popup. O sistema e o usuário controlam a apresentação final.

Uso depois de 22:00 não prova que a pessoa deixou de dormir. O aviso afirma somente que houve uso do aparelho após a referência declarada. Eventos ausentes, multijanela, economia de bateria, fuso alterado e encerramento do processo podem atrasar ou impedir leituras. O serviço retoma quando o app é aberto; não há reinício automático após boot nem garantia de execução exata no horário escolhido.

Em 10/12/2026, `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline` passou. Os dois testes da regra noturna passaram. Não havia emulador conectado ao ADB nesta execução, então a apresentação de notificações em um dispositivo ainda precisa ser conferida manualmente.

## Próximas integrações

- Se o grupo decidir enviar ocorrências ao Analista, criar um contrato para **meta noturna** com consentimento específico, horário, fuso, recorte e cobertura. O endpoint de foco atual não representa essa meta.
- Expor no app o status da última leitura/aviso e um botão de diagnóstico para facilitar demonstrações sem esperar a noite.
- Medir custo de bateria e comportamento em aparelhos reais antes de prometer monitoramento contínuo.
