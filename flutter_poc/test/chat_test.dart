import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:fluia_poc/chat.dart';
import 'package:fluia_poc/main.dart';

void main() {
  test('Envia contrato de foco sintético e preserva fontes', () async {
    final api = ChatApi(MockClient((request) async {
      final data = jsonDecode(request.body);
      expect(data['focus_context']['schemaVersion'], 1);
      expect(data['focus_context']['session']['outside_ms'], 120000);
      expect(data['focus_context']['configuration']['objetivo'],
          contains('simulado'));
      expect(data['messages'].last['role'], 'user');
      return http.Response(
          jsonEncode({
            'protocol_version': 3,
            'answer': 'Teste',
            'mode': 'rag',
            'sources': ['CHUNK 01'],
            'cited_sources': ['CHUNK 01']
          }),
          200);
    }), Uri.parse('http://localhost/chat'));
    final result = await api.send([
      {'role': 'user', 'content': 'Oi'}
    ]);
    expect(result.cited, ['CHUNK 01']);
    expect(result.answer, 'Teste');
  });

  test('Rejeita ponte antiga e falha sem resposta simulada', () async {
    for (final response in [
      http.Response('{"protocol_version":2,"answer":"oi"}', 200),
      http.Response('{}', 503),
      http.Response('{"protocol_version":3,"answer":""}', 200)
    ]) {
      final api = ChatApi(MockClient((_) async => response),
          Uri.parse('http://localhost/chat'));
      await expectLater(
          api.send([
            {'role': 'user', 'content': 'Oi'}
          ]),
          throwsException);
    }
  });

  testWidgets('Identifica cenário fictício e não envia ao abrir',
      (tester) async {
    await tester.pumpWidget(const FluiaApp());
    expect(find.text('Contexto simulado'), findsOneWidget);
    expect(find.text('Estudar Python'), findsOneWidget);
    expect(find.text('Resposta do backend'), findsNothing);
  });
}
