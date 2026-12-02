"""Smoke da imagem no CI: apenas contexto sintético, sem inferência externa."""
import json
import os
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

BASE = os.environ.get('FLUIA_SMOKE_URL', 'http://127.0.0.1:8765')
TOKEN = 'synthetic-smoke-token-at-least-32-characters'


def main():
    for attempt in range(30):
        try:
            with urlopen(BASE + '/health', timeout=2) as response:
                health = json.load(response)
            break
        except (URLError, OSError):
            if attempt == 29:
                raise
            time.sleep(1)
    assert health['provider'] == 'gemini'
    # Passo 7: imagem padrão sobe com pack hospedado. Rollback: Dockerfile.without-rag.
    assert health['rag'] is True
    assert health.get('retrieval_backend') == 'hosted'
    data = json.dumps({'messages': [{'role': 'user', 'content': 'Como estou?'}]}).encode()
    try:
        urlopen(Request(BASE + '/chat', data=data), timeout=3)
    except HTTPError as error:
        assert error.code == 401
    else:
        raise AssertionError('Chat sem credencial foi aceito')
    request = Request(BASE + '/chat', data=data,
                      headers={'Authorization': 'Bearer ' + TOKEN,
                               'Content-Type': 'application/json'})
    with urlopen(request, timeout=3) as response:
        body = json.load(response)
    assert body['protocol_version'] == 3 and 'Ainda não recebi' in body['answer']
    print('Imagem: health, autenticação e status determinístico OK; sem chamada Gemini.')


if __name__ == '__main__':
    main()
