"""Servidor LOCAL da PoC: arquivos web + proxy de mesmo domínio para a ponte.
Não usar em produção. O destino é fixo; não encaminha tokens ou ferramentas.
"""
import argparse
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.request import Request, urlopen
from urllib.error import HTTPError, URLError

ROOT = Path(__file__).resolve().parents[1] / 'build/web'

class Handler(SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(ROOT), **kwargs)

    def log_message(self, *_):
        pass

    def do_POST(self):
        if self.path != '/chat':
            self.send_error(404)
            return
        # Impede que outra origem web use esta ponte local sem consentimento.
        expected = f'http://127.0.0.1:{self.server.server_port}'
        if self.headers.get('Origin') not in (None, expected):
            self.send_error(403)
            return
        try:
            size = int(self.headers.get('Content-Length', '0'))
            if not 0 < size <= 262144:
                raise ValueError()
            self.connection.settimeout(10)
            body = self.rfile.read(size)
            req = Request('http://127.0.0.1:8765/chat', data=body,
                          headers={'Content-Type': 'application/json'})
            with urlopen(req, timeout=120) as response:
                status, data = response.status, response.read()
        except HTTPError as error:
            status, data = error.code, error.read()
        except (URLError, TimeoutError, OSError):
            status, data = 503, b'{"error":"Ponte local indisponivel"}'
        except ValueError:
            status, data = 400, b'{"error":"Tamanho invalido"}'
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=8080)
    args = parser.parse_args()
    if not (ROOT / 'index.html').exists():
        parser.error('Execute flutter build web na pasta flutter_poc primeiro.')
    server = ThreadingHTTPServer(('127.0.0.1', args.port), Handler)
    print(f'FluIA: http://127.0.0.1:{args.port}', flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
