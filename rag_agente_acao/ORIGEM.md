# Origem e adaptações para o Android

Código importado seletivamente de `origin/Agente_Acao`, commit
`cb66212375efb8c42d0ea6fbd7a1d5bdbc8c1fdd` (Vicente Matheus Collin Pedroso).
Preservamos módulos Python de recuperação, decisão, contratos, catálogo e ingestão,
e a base Markdown. Não importamos banco Chroma pronto, PDF, datasets ou resultados
históricos de avaliação. O conteúdo documental continua sujeito às condições de
suas fontes; esta integração local não autoriza redistribuição externa.

Adaptações locais: MotorDecisao aceita cliente e instruções do app, fixa Ollama no
loopback e permite catálogo vazio e restringe a saída por JSON Schema; modelos.py normaliza opcionais "null"; BuscaHibrida compartilha o modelo com BM25.
O arquivo ferramentas.py preserva os exemplos upstream, mas seus mocks NÃO são
usados pelo chat. O executor real é chat_service/android_tools.py.

chat_service/rag_agent.py compõe RecuperadorAgente + MotorDecisao. Não usa o CLI
agente.py upstream, que imprime contexto/raciocínio e recorre à simulação em falhas.
Nenhum pensamento interno é enviado ao Android ou registrado em logs.

O índice é reconstruído do Markdown com os parsers/embeddings upstream após retirar
marcação de títulos/campos. IDs CHUNK 00, 01 etc. são preservados. O manifesto local
registra hash do documento, modelo e quantidade de chunks. A base precisa de revisão
científica; recuperação não prova pertinência nem fidelidade da resposta.

Para próximas atualizações: comparar os módulos com essa revisão antes de importar
alterações; preservar as adaptações acima e executar os testes do serviço. Não fazer
merge indiscriminado de bancos, ambientes e dados pessoais de outras branches.
