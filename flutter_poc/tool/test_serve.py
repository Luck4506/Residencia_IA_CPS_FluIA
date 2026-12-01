import io
import unittest
from unittest.mock import patch
from types import SimpleNamespace
from serve import Handler

class MemorySocket:
    def __init__(self, request):
        self.input = io.BytesIO(request)
        self.output = bytearray()
    def makefile(self, *_): return self.input
    def sendall(self, data): self.output.extend(data)
    def settimeout(self, _): pass

class ProxyTest(unittest.TestCase):
    def request(self, path='/chat', origin='http://127.0.0.1:8080'):
        sock = MemorySocket(f'POST {path} HTTP/1.1\r\nOrigin: {origin}\r\nContent-Length: 2\r\n\r\n{{}}'.encode())
        Handler(sock, ('127.0.0.1', 0), SimpleNamespace(server_port=8080))
        return bytes(sock.output)

    @patch('serve.urlopen')
    def test_cross_origin_cannot_forward(self, upstream):
        self.assertIn(b'403', self.request(origin='https://unrelated.example'))
        upstream.assert_not_called()

    @patch('serve.urlopen')
    def test_only_chat_is_forwarded(self, upstream):
        self.assertIn(b'404', self.request(path='/tools/execute'))
        upstream.assert_not_called()

    @patch('serve.urlopen', side_effect=OSError('offline'))
    def test_failure_is_explicit(self, upstream):
        self.assertIn(b'503', self.request())

    @patch('serve.urlopen')
    def test_fixed_destination_preserves_response(self, upstream):
        response = upstream.return_value.__enter__.return_value
        response.status = 200
        response.read.return_value = b'{"protocol_version":3,"answer":"ok"}'
        self.assertIn(b'"answer":"ok"', self.request())
        self.assertEqual('http://127.0.0.1:8765/chat', upstream.call_args.args[0].full_url)
