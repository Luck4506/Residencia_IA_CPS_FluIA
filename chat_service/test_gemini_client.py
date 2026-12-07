import io
import json
import unittest
from unittest.mock import Mock, patch
from gemini_client import GeminiClient, NoRedirect
from server import build_agent


def response(text='Resposta sintética', reason='STOP'):
    return io.BytesIO(json.dumps({'candidates': [{'finishReason': reason,
        'content': {'parts': [{'text': 'interno', 'thought': True}, {'text': text}]}}]}).encode())


class GeminiTest(unittest.TestCase):
    def test_maps_history_and_keeps_key_out_of_url_and_payload(self):
        transport = Mock(return_value=response())
        client = GeminiClient('segredo-sintetico', transport)
        result = client.chat(model='gemini-2.5-flash-lite', messages=[
            {'role': 'system', 'content': 'Regra'},
            {'role': 'user', 'content': 'Oi'}, {'role': 'assistant', 'content': 'Olá'},
            {'role': 'user', 'content': 'Continuar'}])
        request = transport.call_args.args[0]
        payload = json.loads(request.data)
        self.assertNotIn('segredo-sintetico', request.full_url + request.data.decode())
        self.assertEqual('segredo-sintetico', request.get_header('X-goog-api-key'))
        self.assertEqual(['user', 'model', 'user'], [m['role'] for m in payload['contents']])
        self.assertEqual('Regra', payload['systemInstruction']['parts'][0]['text'])
        self.assertEqual('Resposta sintética', result['message']['content'])

    def test_rejects_truncation_blocking_empty_and_malformed_response(self):
        for raw in (response(reason='MAX_TOKENS'), response(''), io.BytesIO(b'{}'), io.BytesIO(b'not json')):
            with self.subTest(raw=raw), self.assertRaises(RuntimeError):
                GeminiClient('test', Mock(return_value=raw)).generate('gemini-2.5-flash-lite', [])

    def test_rejects_invalid_structured_output(self):
        schema = {'type': 'object', 'properties': {'id': {'enum': ['CHUNK 01', None]}},
                  'required': ['id'], 'additionalProperties': False}
        for text in ('{"id":"CHUNK 99"}', '{}', '{"id":null,"extra":1}'):
            with self.assertRaises(RuntimeError):
                GeminiClient('test', Mock(return_value=response(text))).chat(
                    model='gemini-2.5-flash-lite', messages=[], format=schema)
        self.assertIn('message', GeminiClient('test', Mock(return_value=response('{"id":null}'))).chat(
            model='gemini-2.5-flash-lite', messages=[], format=schema))

    def test_review_booleans_are_strict(self):
        schema = {"type": "object", "properties": {"ok": {"type": "boolean"}},
                  "required": ["ok"], "additionalProperties": False}
        for value in (True, False):
            result = GeminiClient("test", Mock(return_value=response(json.dumps({"ok": value})))).chat(
                model="gemini-test", messages=[], format=schema)
            self.assertIs(value, json.loads(result["message"]["content"])["ok"])
        for value in ("true", "false", 1, 0, None):
            with self.subTest(value=value), self.assertRaises(RuntimeError):
                GeminiClient("test", Mock(return_value=response(json.dumps({"ok": value})))).chat(
                    model="gemini-test", messages=[], format=schema)

    def test_normalizes_const_fields_filled_by_gemini(self):
        schema = {
            'type': 'object',
            'properties': {
                'pensamento': {'type': 'string', 'const': ''},
                'justificativa': {'type': 'string'},
            },
            'required': ['pensamento', 'justificativa'],
            'additionalProperties': False,
        }
        raw = response(json.dumps({
            'pensamento': 'raciocinio interno que nao deve aparecer',
            'justificativa': 'Sugestao concreta para voce.',
        }, ensure_ascii=False))
        result = GeminiClient('test', Mock(return_value=raw)).chat(
            model='gemini-3.1-flash-lite', messages=[], format=schema)
        parsed = json.loads(result['message']['content'])
        self.assertEqual('', parsed['pensamento'])
        self.assertEqual('Sugestao concreta para voce.', parsed['justificativa'])

    def test_error_never_exposes_upstream_body_or_key(self):
        client = GeminiClient('test', Mock(side_effect=RuntimeError('segredo confidencial')))
        with self.assertRaises(RuntimeError) as error:
            client.generate('gemini-2.5-flash-lite', [])
        self.assertNotIn('confidencial', str(error.exception))
        self.assertEqual('upstream_error', error.exception.reason_code)

    def test_classifies_http_errors_with_closed_allowlist_and_strips_key_whitespace(self):
        from urllib.error import HTTPError
        transport = Mock(return_value=response())
        GeminiClient('  segredo-com-espaco\n', transport).generate('gemini-2.5-flash-lite',
            [{'role': 'user', 'content': 'Oi'}])
        self.assertEqual('segredo-com-espaco', transport.call_args.args[0].get_header('X-goog-api-key'))

        body = io.BytesIO(json.dumps({'error': {'code': 429, 'status': 'RESOURCE_EXHAUSTED',
            'message': 'Quota exceeded for segredo-confidencial',
            'details': [{'reason': 'VALOR_ARBITRARIO_NAO_LISTADO'}]}}).encode())
        err_429 = HTTPError('https://example.invalid?key=segredo', 429, 'Too Many Requests', {}, body)
        with self.assertRaises(RuntimeError) as ctx:
            GeminiClient('test', Mock(side_effect=err_429)).generate('gemini-2.5-flash-lite', [])
        self.assertEqual('http_429:RESOURCE_EXHAUSTED', ctx.exception.reason_code)
        self.assertNotIn('segredo', str(ctx.exception) + ctx.exception.reason_code)

    @patch("gemini_client.time.sleep")
    def test_transient_503_retries_once_and_recovers(self, sleep):
        from urllib.error import HTTPError
        first = HTTPError("https://example.invalid", 503, "unavailable", {},
                          io.BytesIO(b'{"error":{"status":"UNAVAILABLE"}}'))
        transport = Mock(side_effect=[first, response("Recuperado")])
        result = GeminiClient("test", transport).generate("gemini-test", [])
        self.assertEqual("Recuperado", result)
        self.assertEqual(2, transport.call_count)
        self.assertIs(transport.call_args_list[0].args[0], transport.call_args_list[1].args[0])
        self.assertLessEqual(transport.call_args_list[1].kwargs["timeout"], 90)
        sleep.assert_called_once_with(1)

    @patch("gemini_client.time.sleep")
    def test_persistent_503_is_bounded_and_sanitized(self, sleep):
        from urllib.error import HTTPError
        errors = [HTTPError("https://example.invalid", 503, "secret", {},
                  io.BytesIO(b'{"error":{"status":"UNAVAILABLE","message":"secret"}}')) for _ in range(2)]
        transport = Mock(side_effect=errors)
        with self.assertRaises(RuntimeError) as ctx:
            GeminiClient("test", transport).generate("gemini-test", [])
        self.assertEqual(2, transport.call_count)
        self.assertEqual("http_503:UNAVAILABLE", ctx.exception.reason_code)
        self.assertNotIn("secret", str(ctx.exception))

    @patch("gemini_client.time.sleep")
    def test_capacity_fallback_from_31_to_35(self, sleep):
        from urllib.error import HTTPError
        primary_errors = [
            HTTPError("https://example.invalid", 503, "unavailable", {},
                      io.BytesIO(b'{"error":{"status":"UNAVAILABLE"}}'))
            for _ in range(2)
        ]
        transport = Mock(side_effect=[*primary_errors, response("via-3.5")])
        result = GeminiClient("test", transport).generate("gemini-3.1-flash-lite", [])
        self.assertEqual("via-3.5", result)
        self.assertEqual(3, transport.call_count)
        primary_url = transport.call_args_list[0].args[0].full_url
        fallback_url = transport.call_args_list[2].args[0].full_url
        self.assertIn("/models/gemini-3.1-flash-lite:", primary_url)
        self.assertIn("/models/gemini-3.5-flash-lite:", fallback_url)

    @patch("gemini_client.time.sleep")
    def test_capacity_fallback_skipped_for_other_models_and_auth(self, sleep):
        from urllib.error import HTTPError
        transport = Mock(side_effect=[
            HTTPError("https://example.invalid", 503, "unavailable", {},
                      io.BytesIO(b'{"error":{"status":"UNAVAILABLE"}}')),
            HTTPError("https://example.invalid", 503, "unavailable", {},
                      io.BytesIO(b'{"error":{"status":"UNAVAILABLE"}}')),
        ])
        with self.assertRaises(RuntimeError) as ctx:
            GeminiClient("test", transport).generate("gemini-test", [])
        self.assertEqual(2, transport.call_count)
        self.assertEqual("http_503:UNAVAILABLE", ctx.exception.reason_code)

        auth = HTTPError("https://example.invalid", 401, "auth", {}, io.BytesIO(b"{}"))
        auth_transport = Mock(side_effect=auth)
        with self.assertRaises(RuntimeError):
            GeminiClient("test", auth_transport).generate("gemini-3.1-flash-lite", [])
        self.assertEqual(1, auth_transport.call_count)

    @patch.dict("os.environ", {"FLUIA_LLM_FALLBACK_MODEL": ""})
    @patch("gemini_client.time.sleep")
    def test_empty_env_disables_model_fallback(self, sleep):
        from urllib.error import HTTPError
        errors = [
            HTTPError("https://example.invalid", 503, "unavailable", {},
                      io.BytesIO(b'{"error":{"status":"UNAVAILABLE"}}'))
            for _ in range(2)
        ]
        transport = Mock(side_effect=errors)
        with self.assertRaises(RuntimeError) as ctx:
            GeminiClient("test", transport).generate("gemini-3.1-flash-lite", [])
        self.assertEqual(2, transport.call_count)
        self.assertEqual("http_503:UNAVAILABLE", ctx.exception.reason_code)

    @patch("gemini_client.time.sleep")
    def test_quota_auth_and_timeout_do_not_retry(self, sleep):
        from urllib.error import HTTPError
        for error in [HTTPError("https://example.invalid", code, "error", {}, io.BytesIO(b"{}"))
                      for code in (400, 401, 403, 429)] + [TimeoutError()]:
            transport = Mock(side_effect=error)
            with self.assertRaises(RuntimeError):
                GeminiClient("test", transport).generate("gemini-test", [])
            self.assertEqual(1, transport.call_count)
        sleep.assert_not_called()

    @patch("gemini_client.time.sleep")
    def test_embedding_also_recovers_from_503(self, sleep):
        from urllib.error import HTTPError
        error = HTTPError("https://example.invalid", 503, "error", {}, io.BytesIO(b"{}"))
        transport = Mock(side_effect=[error, io.BytesIO(b'{"embedding":{"values":[0.1,0.2]}}')])
        result = GeminiClient("test", transport).embed("texto sintetico", output_dimensionality=2)
        self.assertEqual([0.1, 0.2], result)
        self.assertEqual(2, transport.call_count)

    def test_requires_key_and_valid_model_and_disables_redirect(self):
        with self.assertRaises(ValueError):
            GeminiClient('')
        transport = Mock()
        with self.assertRaises(ValueError):
            GeminiClient('test', transport).generate('../outro?key=x', [])
        transport.assert_not_called()
        self.assertIsNone(NoRedirect().redirect_request(None, None, 302, '', {}, 'https://outro'))

    @patch.dict('os.environ', {'GEMINI_API_KEY': 'sintetica'})
    def test_diagnostic_build_is_explicit_and_does_not_load_rag(self):
        agent = build_agent('gemini', 'gemini-2.5-flash-lite', True)
        self.assertFalse(agent.health['rag'])
        self.assertFalse(agent.health['tools_configured'])
        self.assertEqual('gemini', agent.health['provider'])
        with patch.object(agent, 'generate', side_effect=AssertionError('Não deveria chamar API')):
            self.assertIn('Ainda não recebi', agent.reply({'messages': [
                {'role': 'user', 'content': 'Como estou?'}]})['answer'])
