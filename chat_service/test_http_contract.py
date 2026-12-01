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
