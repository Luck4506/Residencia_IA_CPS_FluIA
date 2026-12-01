import 'package:flutter/material.dart';
import 'package:http/http.dart' as http;
import 'chat.dart';

void main() => runApp(const FluiaApp());

class FluiaApp extends StatelessWidget {
  const FluiaApp({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
      title: 'FluIA',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
          useMaterial3: true,
          colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xff51349a)),
          inputDecorationTheme:
              const InputDecorationTheme(border: OutlineInputBorder())),
      home: const FocusPage());
}

class FocusPage extends StatefulWidget {
  const FocusPage({super.key});
  @override
  State<FocusPage> createState() => _FocusPageState();
}

class _FocusPageState extends State<FocusPage> {
  final input = TextEditingController();
  final client = http.Client();
  final List<Map<String, String>> history = [];
  ChatReply? reply;
  String? error;
  bool busy = false;

  Future<void> send() async {
    final text = input.text.trim();
    if (busy || text.isEmpty) return;
    setState(() {
      busy = true;
      error = null;
    });
    // Histórico só é confirmado após sucesso: falhas não duplicam envios.
    final pending = [
      ...history,
      {'role': 'user', 'content': text}
    ];
    final recent =
        pending.length > 19 ? pending.sublist(pending.length - 19) : pending;
    try {
      const configured = String.fromEnvironment('API_BASE_URL');
      final base = configured.isEmpty ? Uri.base : Uri.parse(configured);
      final result = await ChatApi(client, base.resolve('/chat')).send(recent);
      if (!mounted) return;
      setState(() {
        history
          ..clear()
          ..addAll(recent)
          ..add({'role': 'assistant', 'content': result.answer});
        reply = result;
        input.clear();
      });
    } catch (_) {
      if (mounted)
        setState(() {
          error =
              'Não foi possível obter uma resposta. Confira a ponte, o modelo e a base RAG. Sua mensagem foi mantida; tente novamente.';
        });
    } finally {
      if (mounted)
        setState(() {
          busy = false;
        });
    }
  }

  @override
  void dispose() {
    input.dispose();
    client.close();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
        appBar: AppBar(title: const Text('FluIA'), actions: [
          IconButton(
              tooltip: 'Limpar conversa local',
              onPressed: busy
                  ? null
                  : () {
                      setState(() {
                        history.clear();
                        reply = null;
                        error = null;
                        input.clear();
                      });
                    },
              icon: const Icon(Icons.delete_outline)),
        ]),
        body: Align(
            alignment: Alignment.topCenter,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 520),
              child: ListView(padding: const EdgeInsets.all(24), children: [
                const Chip(
                    avatar: Icon(Icons.science_outlined),
                    label: Text('Contexto simulado')),
                const SizedBox(height: 20),
                Text('Um passo de cada vez',
                    style: Theme.of(context).textTheme.headlineMedium),
                const SizedBox(height: 8),
                const Text('Reserve um momento para o que importa para você.'),
                const SizedBox(height: 24),
                Card(
                    child: Padding(
                        padding: const EdgeInsets.all(20),
                        child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text('Estudar Python',
                                  style:
                                      Theme.of(context).textTheme.titleLarge),
                              const SizedBox(height: 12),
                              const Text('Sessão de 25 minutos'),
                              const SizedBox(height: 8),
                              const Text(
                                  '2 de 5 minutos fora dos apps de foco'),
                              const SizedBox(height: 12),
                              const LinearProgressIndicator(
                                  value: 0.4,
                                  semanticsLabel: 'Uso simulado fora do foco',
                                  semanticsValue: '40'),
                            ]))),
                const SizedBox(height: 16),
                const Text(
                    'Nenhum uso do aparelho é coletado. Ao enviar, sua mensagem e este cenário fictício seguem para o backend configurado.'),
                const SizedBox(height: 24),
                Text('Vamos conversar?',
                    style: Theme.of(context).textTheme.titleLarge),
                const SizedBox(height: 12),
                OutlinedButton(
                    onPressed: busy
                        ? null
                        : () {
                            input.text = 'Como estou?';
                          },
                    child: const Text('Perguntar sobre o cenário')),
                const SizedBox(height: 12),
                TextField(
                    controller: input,
                    enabled: !busy,
                    minLines: 1,
                    maxLines: 4,
                    maxLength: 4000,
                    decoration: const InputDecoration(
                        labelText: 'Sua mensagem',
                        hintText: 'Como posso retomar meu estudo?')),
                const SizedBox(height: 8),
                FilledButton(
                    onPressed: busy ? null : send,
                    child: Padding(
                        padding: const EdgeInsets.all(12),
                        child: Text(busy
                            ? 'Aguardando resposta…'
                            : 'Enviar ao assistente'))),
                if (busy)
                  const Padding(
                      padding: EdgeInsets.all(16),
                      child: LinearProgressIndicator(
                          semanticsLabel: 'Aguardando resposta')),
                if (error != null)
                  Padding(
                      padding: const EdgeInsets.only(top: 16),
                      child: Semantics(
                          liveRegion: true,
                          child: Text(error!,
                              style: TextStyle(
                                  color:
                                      Theme.of(context).colorScheme.error)))),
                if (reply != null)
                  Card(
                      child: Padding(
                          padding: const EdgeInsets.all(20),
                          child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text('Resposta do backend',
                                    style:
                                        TextStyle(fontWeight: FontWeight.bold)),
                                const SizedBox(height: 12),
                                SelectableText(reply!.answer),
                                ExpansionTile(
                                    title: const Text('Sobre esta resposta'),
                                    children: [
                                      Text('Modo: ${reply!.mode}'),
                                      Text(
                                          'Recuperados: ${reply!.sources.join(', ')}'),
                                      Text(
                                          'Citados: ${reply!.cited.join(', ')}'),
                                      const Text(
                                          'Base experimental. Citações não garantem fidelidade. O contexto permanece simulado.'),
                                    ]),
                              ]))),
              ]),
            )),
      );
}
