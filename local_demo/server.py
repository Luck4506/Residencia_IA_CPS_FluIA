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
from .scenarios import (
    Cenarios, FOCO, MONITOR, PORTA_CENARIOS, PORTA_VALIDACAO, PrepararCenario,
    agora_cenarios, referencia_checkins_cenarios,
)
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
    simulado=False, teste_monitor=False, dados_redes_teste=None, cenarios=False,
):
    if cenarios and (simulado or teste_monitor or dados_redes_teste is not None or propor is not None or
                     analista is not None or porta not in (0, PORTA_CENARIOS, PORTA_VALIDACAO)):
        raise ValueError('O servidor de cenários exige o pipeline real e uma porta isolada.')
    chave = segredo_local(diretorio)
    base = BasePerfisLocal(diretorio / 'perfis')
    analista = analista or AgenteAnalista()
    tentativas = TentativasMonitor()
    tentativas_foco = TentativasFoco()
    if cenarios:
        base_cenarios = BasePerfisLocal(
            base.diretorio, relogio_cenarios=agora_cenarios,
            referencia_checkins_cenarios=referencia_checkins_cenarios,
        )
        testes = Cenarios(base)
        tentativas_cenarios = TentativasMonitor()
        tentativas_foco_cenarios = TentativasFoco()
    def limpar_tentativas_cenarios(usuario):
        tentativas_cenarios.esquecer(usuario)
        tentativas_foco_cenarios.esquecer(usuario)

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

        def dispatch_cenario(self, usuario, dados):
            if self.path == '/local/cenarios/preparar':
                return testes.preparar(usuario, PrepararCenario.model_validate(dados))
            if self.path == '/local/cenarios/reset' and not dados:
                return testes.reset(usuario, limpar_tentativas_cenarios)
            if self.path in (FOCO, MONITOR) and dados.pop('cenario', None) is True:
                def executar(cenario, relogio):
                    if cenario.rota == FOCO:
                        return analisar_foco(
                            base_cenarios, usuario, PedidoFoco.model_validate(dados),
                            tentativas=tentativas_foco_cenarios, analista=analista, simulado=True,
                            agora=relogio, cenario=True, cenario_encerrado=cenario.encerrado,
                        )
                    return analisar_monitor(
                        base_cenarios, usuario, PedidoMonitor.model_validate(dados),
                        tentativas=tentativas_cenarios, analista=analista, simulado=True,
                        agora=relogio, cenario=True,
                    )

                return testes.analisar(usuario, self.path, dados, executar)
            return None

        def dispatch(self, dados):
            usuario = validar_id(dados.pop('perfilId', ''))
            if self.path.startswith('/local/cenarios/') or 'cenario' in dados:
                return self.dispatch_cenario(usuario, dados) if cenarios else None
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
                return estado(base, usuario, dados['fuso'], incluir_cenarios=cenarios)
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
    parser.add_argument('--cenarios', action='store_true', help='Ativa os perfis e a porta da instalação Cenários.')
    parser.add_argument('--validacao-cenarios', action='store_true', help='Usa portas da segunda instalação de teste.')
    args = parser.parse_args()
    if args.validacao_cenarios and not args.cenarios:
        parser.error('--validacao-cenarios requer --cenarios.')
    caminho = args.estado.absolute()
    if Path(__file__).resolve().parents[1] in caminho.resolve().parents:
        parser.error('Escolha um diretório de estado fora do repositório.')
    porta = PORTA
    if args.cenarios:
        raiz = Path.home() / '.local' / 'state' / 'fluia-cenarios'
        if raiz.resolve() not in caminho.resolve().parents:
            parser.error('Use um subdiretório privado de ~/.local/state/fluia-cenarios.')
        os.environ['FLUIA_OLLAMA_CENARIOS'] = 'validacao' if args.validacao_cenarios else '1'
        porta = PORTA_VALIDACAO if args.validacao_cenarios else PORTA_CENARIOS
    with criar_servidor(caminho, porta=porta, cenarios=args.cenarios) as server:
        print(f'FluIA Android local em http://127.0.0.1:{porta}', flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == '__main__':
    main()
