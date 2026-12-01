import 'dart:convert';
import 'package:http/http.dart' as http;

Map<String, dynamic> mockContext(DateTime now) {
  final config = {
    'objetivo': 'Estudar Python (cenário simulado)',
    'duracao_minutos': 25,
    'limite_distracao': 5
  };
  return {
    'schemaVersion': 1,
    'configuration_saved': true,
    'usage_access': true,
    'read_error': false,
    'captured_at_ms': now.millisecondsSinceEpoch,
    'configuration': config,
    'session': {
      'configuration': config,
      'status': 'ativo',
      'updated_at_ms': now.millisecondsSinceEpoch,
      'end_ms': now.add(const Duration(minutes: 15)).millisecondsSinceEpoch,
      'outside_ms': 120000,
      'event_count': 6
    }
  };
}

class ChatReply {
  final String answer;
  final String mode;
  final List<String> sources;
  final List<String> cited;
  ChatReply(this.answer, this.mode, this.sources, this.cited);
}

class ChatApi {
  final http.Client client;
  final Uri endpoint;
  ChatApi(this.client, this.endpoint);

  Future<ChatReply> send(List<Map<String, String>> history) async {
    final response = await client
        .post(endpoint,
            headers: {'Content-Type': 'application/json'},
            body: jsonEncode({
              'messages': history,
              'focus_context': mockContext(DateTime.now())
            }))
        .timeout(const Duration(seconds: 125));
    if (response.statusCode != 200) {
      throw Exception(
          'Backend indisponível (${response.statusCode}). Confira a ponte e o Ollama.');
    }
    final data =
        jsonDecode(utf8.decode(response.bodyBytes)) as Map<String, dynamic>;
    if (data['protocol_version'] is! int || data['protocol_version'] < 3) {
      throw Exception('A ponte precisa do protocolo 3 ou superior.');
    }
    final answer = data['answer'];
    if (answer is! String || answer.trim().isEmpty) {
      throw Exception('O backend retornou uma resposta inválida.');
    }
    return ChatReply(
        answer,
        data['mode'] as String? ?? 'não informado',
        List<String>.from(data['sources'] ?? []),
        List<String>.from(data['cited_sources'] ?? []));
  }
}
