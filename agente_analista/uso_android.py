"""Consulta e normalização dos relatórios de uso do Android."""

from datetime import datetime, timezone
import json
from pathlib import Path
from typing import Annotated, Literal, Protocol
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from agente_analista.contratos import Horario, PeriodoUso, Texto


class ConsultaUsoAndroid(Protocol):
    def consultar(self, usuario_id: str, periodo: PeriodoUso) -> object:
        """Retorna o relatório bruto, ou None quando a fonte não tem registros da janela."""


def horario_utc(horario: datetime) -> str:
    return horario.astimezone(timezone.utc).isoformat().replace('+00:00', 'Z')


def janela_android(periodo: PeriodoUso) -> dict:
    return {'start': horario_utc(periodo.inicio), 'end': horario_utc(periodo.fim)}


class UsoAndroidMock:
    def __init__(self, arquivo: Path):
        self.arquivo = arquivo

    def consultar(self, usuario_id: str, periodo: PeriodoUso) -> object:
        relatorios = json.loads(self.arquivo.read_text(encoding='utf-8'))
        if not isinstance(relatorios, dict):
            raise ValueError('Os relatórios precisam ser indexados por usuário.')

        janelas = relatorios.get(usuario_id, {})
        if not isinstance(janelas, dict):
            raise ValueError('As janelas do usuário precisam ser indexadas por período.')

        janela = janela_android(periodo)
        chave = f"{janela['start']}/{janela['end']}"
        return janelas.get(chave)


USO_ANDROID_MOCK = UsoAndroidMock(Path(__file__).resolve().parents[1] / 'simples_langchain' / 'dados_analista' / 'uso_android.json')


class SemRedirecionamentos(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        # O token da integração só deve ir ao endereço configurado.
        return None


class UsoAndroidHTTP:
    def __init__(self, url: str, token: str, usuario_id: str):
        destino = urlsplit(url)
        local = destino.hostname in {'localhost', '127.0.0.1', '::1'}
        seguro = destino.scheme == 'https' or (local and destino.scheme == 'http')

        if (
            not seguro
            or not destino.hostname
            or destino.username is not None
            or destino.query
            or destino.fragment
        ):
            raise ValueError('Use uma URL HTTPS para a ponte Android, ou HTTP em localhost.')
        if not token.strip() or not usuario_id.strip():
            raise ValueError('Informe o token e o usuário autorizado da ponte Android.')

        self.endpoint = url.rstrip('/') + '/v1/usage/query'
        self.token = token
        self.usuario_id = usuario_id.strip()

    def consultar(self, usuario_id: str, periodo: PeriodoUso) -> object:
        # O contrato identifica o aparelho pelo token. A janela é o único dado do alerta enviado.
        if usuario_id != self.usuario_id:
            return {'status': 'access_denied'}

        pedido = Request(
            self.endpoint,
            data=json.dumps(janela_android(periodo)).encode('utf-8'),
            headers={
                'Authorization': f'Bearer {self.token}',
                'Content-Type': 'application/json',
            },
            method='POST',
        )

        try:
            with build_opener(SemRedirecionamentos()).open(pedido, timeout=15) as resposta:
                dados = json.load(resposta)
        except HTTPError as erro:
            codigo = erro.code
            erro.close()
            if codigo in {401, 403}:
                return {'status': 'access_denied'}
            if codigo in {404, 408, 502, 503, 504}:
                return {'status': 'unavailable'}
            return {'status': 'error'}
        except (URLError, TimeoutError):
            return {'status': 'unavailable'}

        if not isinstance(dados, dict):
            raise ValueError('A ponte Android deve retornar um objeto com o status da consulta.')

        return dados


class IntervaloAndroid(BaseModel):
    start: Horario
    end: Horario


class RelatorioAndroid(BaseModel):
    model_config = ConfigDict(strict=True)

    requestedPeriod: IntervaloAndroid
    collectedAt: Horario
    source: Literal['SIMULATED', 'ANDROID_USAGE_STATS', 'ANDROID_USAGE_EVENTS']
    apps: list[object]
    userId: Texto | None = None
    precision: Literal['simulated_exact_window', 'simulated', 'android_aggregated_not_exact', 'android_events_estimated'] | None = None


class UsoAplicativo(BaseModel):
    model_config = ConfigDict(strict=True)

    packageName: Texto
    appName: Texto
    foregroundTimeMs: Annotated[int, Field(ge=0)]
    longestContinuousMs: Annotated[int, Field(gt=0, le=86_400_000)] | None = None
    observedStretches: Annotated[int, Field(gt=0)] | None = None
    ongoingAtWindowEnd: bool | None = None
    category: Texto | None = None


STATUS_ANDROID = {
    'access_denied': 'acesso_negado',
    'unavailable': 'indisponivel',
    'error': 'falha',
}


def normalizar_relatorio(dados: object, usuario_id: str, periodo: PeriodoUso) -> dict:
    if dados is None:
        return {'status': 'sem_dados'}
    if not isinstance(dados, dict) or not isinstance(dados.get('status'), str):
        return {'status': 'dados_invalidos'}

    status = dados['status']
    if status != 'success':
        return {'status': STATUS_ANDROID.get(status, 'dados_invalidos')}

    relatorio = RelatorioAndroid.model_validate(dados)
    if relatorio.userId is not None and relatorio.userId != usuario_id:
        return {'status': 'dados_invalidos', 'motivo': 'usuario_divergente'}
    janela_recebida = (relatorio.requestedPeriod.start, relatorio.requestedPeriod.end)
    if janela_recebida != (periodo.inicio, periodo.fim):
        return {'status': 'dados_invalidos', 'motivo': 'periodo_divergente'}

    agregado = relatorio.source == 'ANDROID_USAGE_STATS' or relatorio.precision == 'android_aggregated_not_exact'
    duracao_janela_ms = (periodo.fim - periodo.inicio).total_seconds() * 1000
    aplicativos = {}
    conflitos = set()
    invalidos = duplicados = 0

    for registro in relatorio.apps:
        try:
            app = UsoAplicativo.model_validate(registro)
        except ValidationError:
            invalidos += 1
            continue

        if not agregado and app.foregroundTimeMs > duracao_janela_ms:
            invalidos += 1
            continue

        pacote = app.packageName
        if pacote in conflitos:
            continue

        anterior = aplicativos.get(pacote)
        if anterior is None:
            aplicativos[pacote] = app
        elif anterior == app:
            duplicados += 1
        else:
            # Duas versões do total do mesmo pacote não podem ser somadas.
            del aplicativos[pacote]
            conflitos.add(pacote)

    if not relatorio.apps:
        status = 'sem_dados'
    elif not aplicativos:
        status = 'dados_invalidos'
    elif invalidos or conflitos:
        status = 'parcial'
    else:
        status = 'disponivel'

    # UsageJson marca a origem sintética, sem garantir a cobertura da janela.
    if agregado:
        precisao = 'android_aggregated_not_exact'
    elif relatorio.precision == 'android_events_estimated':
        precisao = relatorio.precision
    elif relatorio.precision == 'simulated':
        precisao = 'simulated'
    else:
        precisao = 'simulado'

    return {
        'status': status,
        'usuario_id': usuario_id,
        'periodo_uso': {'inicio': horario_utc(periodo.inicio), 'fim': horario_utc(periodo.fim)},
        'consultado_em': horario_utc(relatorio.collectedAt),
        'origem': relatorio.source,
        'precisao': precisao,
        'aplicativos': [
            {
                'pacote': app.packageName,
                'nome': app.appName,
                'duracao_ms': app.foregroundTimeMs,
                'categoria': app.category,
                **({
                    'maior_continuo_ms': app.longestContinuousMs,
                    'trechos_observados': app.observedStretches,
                    'em_curso_no_fim': app.ongoingAtWindowEnd,
                } if precisao == 'android_events_estimated' else {}),
            }
            for app in aplicativos.values()
        ],
        'registros_invalidos': invalidos,
        'registros_duplicados': duplicados,
        'pacotes_conflitantes': sorted(conflitos),
    }
