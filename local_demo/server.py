"""Endpoint exclusivo da variante local. Executar com python -m local_demo.server."""

import argparse
from hmac import compare_digest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import secrets
import stat

# Estes flags também valem antes da primeira importação dos recuperadores.
os.environ.update(
    HF_HUB_OFFLINE='1', TRANSFORMERS_OFFLINE='1', HF_HUB_DISABLE_TELEMETRY='1',
    ANONYMIZED_TELEMETRY='False', DO_NOT_TRACK='1',
)

from agente_analista.agente import AgenteAnalista
from agente_analista.perfil.cadastro import BasePerfisLocal, campos_unicos, validar_id

from .focus import PedidoFoco, TentativasFoco
from .monitor import PedidoMonitor, TentativasMonitor
from .occurrence import PedidoAnalise
from .service import (
    Checkin, Configuracao, Preferencias, analisar, analisar_foco, analisar_monitor, configurar, estado,
)


PORTA = 8766
MAX_PAYLOAD = 16 * 1024


def segredo_local(diretorio: Path) -> str:
    diretorio.mkdir(mode=0o700, exist_ok=True)
    BasePerfisLocal.conferir_diretorio(diretorio)
    caminho = diretorio / 'bridge.key'
    try:
        descritor = os.open(caminho, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
    except FileExistsError:
        pass
    else:
        with os.fdopen(descritor, 'w', encoding='ascii') as arquivo:
            arquivo.write(secrets.token_hex(32) + '\n')
    descritor = os.open(caminho, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(descritor, encoding='ascii') as arquivo:
        info = os.fstat(arquivo.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
            raise PermissionError('O arquivo de pareamento deve ser privado (0600).')
        valor = arquivo.read(66).strip()
    if len(valor) != 64 or any(c not in '0123456789abcdef' for c in valor):
        raise ValueError('Arquivo de pareamento inválido.')
    return valor


def criar_servidor(
    diretorio: Path, *, porta: int = PORTA, analista=None, propor=None,
    simulado=False, teste_monitor=False, dados_redes_teste=None,
):
    chave = segredo_local(diretorio)
    base = BasePerfisLocal(diretorio / 'perfis')
    analista = analista or AgenteAnalista()
    tentativas = TentativasMonitor()
    tentativas_foco = TentativasFoco()
    opcoes = {'propor': propor} if propor is not None else {}

    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            super().setup()
            self.connection.settimeout(10)

        def log_message(self, *_args):
            pass  # Nenhum corpo, caminho, cabeçalho ou identificador vai para log.

        def resposta(self, status, dados):
            corpo = json.dumps(dados, ensure_ascii=False).encode()
            self.send_response(status)
            self.send_header('Content-Type', 'application/json; charset=utf-8')
            self.send_header('Cache-Control', 'no-store')
            self.send_header('Content-Length', str(len(corpo)))
            self.end_headers()
            self.wfile.write(corpo)

        def dispatch(self, dados):
            usuario = validar_id(dados.pop('perfilId', ''))
            if self.path == '/local/configuracao':
                configurar(base, usuario, Configuracao.model_validate(dados))
                return {'salvo': True}
            if self.path == '/local/preferencias':
                preferencias = Preferencias.model_validate(dados)
                if base.atualizar_preferencias(usuario, preferencias.campos(), preferencias.questionario) is None:
                    raise ValueError('Perfil indisponível.')
                return {'salvo': True}
            if self.path == '/local/estado' and set(dados) == {'fuso'}:
                if not isinstance(dados['fuso'], str):
                    raise ValueError('Fuso inválido.')
                return estado(base, usuario, dados['fuso'])
            if self.path == '/local/perfil/excluir' and not dados:
                base.excluir(usuario)
                return {'excluido': True}
            if self.path == '/local/checkin':
                pedido = Checkin.model_validate(dados)
                if base.registrar_checkin(usuario, pedido.fuso, pedido.respostas) is None:
                    raise ValueError('Perfil indisponível.')
                return {'salvo': True}
            if self.path == '/recommendations/local/foco':
                if dados.get('consentimento_envio') is not True:
                    raise PermissionError('Envio da rodada sem consentimento.')
                return analisar_foco(
                    base, usuario, PedidoFoco.model_validate(dados), tentativas=tentativas_foco,
                    analista=analista, simulado=simulado, teste_monitor=teste_monitor,
                    dados_redes_teste=dados_redes_teste, **opcoes,
                )
            if self.path == '/recommendations/local/monitor':
                if dados.get('consentimento_envio') is not True:
                    raise PermissionError('Envio da rodada sem consentimento.')
                pedido = PedidoMonitor.model_validate(dados)
                return analisar_monitor(
                    base, usuario, pedido, tentativas=tentativas, analista=analista,
                    simulado=simulado, teste_monitor=teste_monitor, dados_redes_teste=dados_redes_teste, **opcoes,
                )
            if self.path == '/recommendations/local':
                if dados.get('consentimento_envio') is not True:
                    raise PermissionError('Envio da rodada sem consentimento.')
                pedido = PedidoAnalise.model_validate(dados)
                return analisar(base, usuario, pedido, analista=analista, simulado=simulado, **opcoes)
            return None

        def do_POST(self):
            if self.headers.get('Host') != f'127.0.0.1:{self.server.server_port}':
                self.resposta(403, {'reason_code': 'host_invalido'})
                return
            auth = self.headers.get('Authorization', '').encode('utf-8')
            if not compare_digest(auth, f'Bearer {chave}'.encode('ascii')):
                self.resposta(401, {'reason_code': 'pareamento_necessario'})
                return
            try:
                tamanho = int(self.headers.get('Content-Length', '0'))
                if not 0 < tamanho <= MAX_PAYLOAD or self.headers.get_content_type() != 'application/json':
                    raise ValueError('Corpo inválido.')
                dados = json.loads(self.rfile.read(tamanho), object_pairs_hook=campos_unicos)
                if not isinstance(dados, dict) or not isinstance(dados.get('perfilId'), str):
                    raise ValueError('Perfil inválido.')
                saida = self.dispatch(dados)
                status, resposta = (404, {'reason_code': 'rota_invalida'}) if saida is None else (200, saida)
            except PermissionError:
                status, resposta = 403, {'reason_code': 'consentimento_necessario'}
            except (ValueError, OverflowError, RecursionError):
                status, resposta = 400, {'reason_code': 'entrada_invalida'}
            except Exception:
                status, resposta = 503, {'reason_code': 'servidor_indisponivel'}
            try:
                self.resposta(status, resposta)
            except OSError:
                pass  # A chamada pode ter sido cancelada pelo aparelho.

    return ThreadingHTTPServer(('127.0.0.1', porta), Handler)


def main():
    parser = argparse.ArgumentParser(description='FluIA Android local (127.0.0.1:8766).')
    parser.add_argument('--estado', type=Path, required=True, help='Diretório privado fora do repositório.')
    args = parser.parse_args()
    caminho = args.estado.absolute()
    if Path(__file__).resolve().parents[1] in caminho.resolve().parents:
        parser.error('Escolha um diretório de estado fora do repositório.')
    with criar_servidor(caminho) as server:
        print('FluIA Android local em http://127.0.0.1:8766', flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == '__main__':
    main()
