"""Executa o handler HTTP com socket em memória, sem abrir porta local."""
import io
import json
import unittest
from server import Agent, handler_for


class MemorySocket:
    def __init__(self, request):
        self.input = io.BytesIO(request)
        self.output = bytearray()
    def makefile(self, *_): return self.input
    def sendall(self, data): self.output.extend(data)
    def settimeout(self, _): pass


class HttpContractTest(unittest.TestCase):
    def test_health_announces_current_protocol(self):
        sock = MemorySocket(b'GET /health HTTP/1.1\r\nHost: localhost\r\n\r\n')
        handler_for(Agent())(sock, ('127.0.0.1', 0), object())
        body = json.loads(bytes(sock.output).split(b'\r\n\r\n', 1)[1])
        self.assertEqual(3, body['protocol_version'])
        self.assertEqual('ok', body['status'])

    def test_chat_status_route_is_served_by_current_protocol(self):
        data = json.dumps({'messages': [{'role': 'user', 'content': 'Como estou?'}]}).encode()
        sock = MemorySocket(b'POST /chat HTTP/1.1\r\nContent-Length: ' + str(len(data)).encode() + b'\r\n\r\n' + data)
        handler_for(Agent(generate=lambda _: self.fail('Status não chama LLM')))(sock, ('127.0.0.1', 0), object())
        body = json.loads(bytes(sock.output).split(b'\r\n\r\n', 1)[1])
        self.assertEqual(3, body['protocol_version'])
        self.assertIn('Ainda não recebi', body['answer'])


class HostedContractTest(unittest.TestCase):
    def request(self, agent, token=None, body=None, budget=None, path='/chat'):
        headers = f'Authorization: Bearer {token}\r\n' if token else ''
        data = json.dumps(body or {'messages': [{'role': 'user', 'content': 'Como estou?'}]}).encode()
        request = f'POST {path} HTTP/1.1\r\n{headers}Content-Length: {len(data)}\r\n\r\n'.encode() + data
        sock = MemorySocket(request)
        handler_for(agent, access_token='segredo-de-teste', budget=budget)(sock, ('127.0.0.1', 0), object())
        return bytes(sock.output)

    def test_unauthorized_request_never_calls_agent(self):
        from unittest.mock import Mock
        agent = Mock()
        self.assertIn(b'401', self.request(agent))
        self.assertIn(b'401', self.request(agent, token='incorreto'))
        agent.reply.assert_not_called()

    def test_authorized_request_and_global_budget(self):
        from server import RequestBudget
        agent = Agent(generate=lambda _: self.fail('Status não chama LLM'))
        budget = RequestBudget(per_minute=1)
        self.assertIn(b'200', self.request(agent, token='segredo-de-teste', budget=budget))
        self.assertIn(b'429', self.request(agent, token='segredo-de-teste', budget=budget))

    def test_health_is_public_but_does_not_expose_keys(self):
        sock = MemorySocket(b'GET /health HTTP/1.1\r\nHost: localhost\r\n\r\n')
        handler_for(Agent(), access_token='segredo-de-teste')(sock, ('127.0.0.1', 0), object())
        self.assertIn(b'200', bytes(sock.output))
        self.assertNotIn(b'segredo-de-teste', bytes(sock.output))

    def test_oversized_combined_history_rejected(self):
        from server import validate
        with self.assertRaises(ValueError):
            validate({'messages': [{'role': 'assistant', 'content': 'x' * 16000},
                {'role': 'assistant', 'content': 'x' * 16000}, {'role': 'user', 'content': 'oi'}]})

    def test_authenticated_503_includes_sanitized_reason_code(self):
        from gemini_client import GeminiError
        from unittest.mock import Mock
        agent = Mock()
        agent.reply.side_effect = GeminiError('http_429:RESOURCE_EXHAUSTED')
        raw = self.request(agent, token='segredo-de-teste',
                           body={'messages': [{'role': 'user', 'content': 'Preciso focar'}]})
        self.assertIn(b'503', raw)
        body = json.loads(raw.split(b'\r\n\r\n', 1)[1])
        self.assertEqual('http_429:RESOURCE_EXHAUSTED', body['reason_code'])
