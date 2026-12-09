"""Entrada restrita a um pacote autorizado e ao formato UsageJson v1."""

from datetime import datetime, timedelta
from typing import Literal
from zoneinfo import ZoneInfo

from pydantic import BaseModel, ConfigDict, Field

from agente_analista.contratos import Horario
from agente_analista.integracao_android import EntradaMonitor, conferir_fuso
from agente_analista.entrada_android import UsoDisponivel, UsoIndisponivel, UsoNegado
from agente_analista.perfil.cadastro import CadastroPerfil
from agente_analista.uso_android import horario_utc


class PedidoAnalise(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    requestId: str = Field(pattern=r'^[a-f0-9-]{36}$')
    consentimento_envio: Literal[True]
    fuso: str = Field(max_length=100)
    solicitado_em: Horario
    tipo: Literal['interrupcoes_estudo', 'limite_diario_app']
    uso: UsoDisponivel | UsoIndisponivel | UsoNegado


def ocorrencia(
    pedido: PedidoAnalise, perfil: CadastroPerfil, agora: datetime, *, simulado: bool,
) -> EntradaMonitor:
    zona = ZoneInfo(conferir_fuso(pedido.fuso))
    estudo = pedido.tipo == 'interrupcoes_estudo'
    configurados = perfil.aplicativos_estudo if estudo else perfil.aplicativos_meta
    if len(configurados) != 1:
        raise ValueError('Configure o aplicativo e a meta antes da análise.')
    pacote = configurados[0]
    uso = pedido.uso
    relatorio = {'status': uso.status}
    retomadas = None
    instante = pedido.solicitado_em
    if not agora - timedelta(minutes=5) <= instante <= agora + timedelta(seconds=30):
        raise ValueError('A solicitação deve ter horário recente.')
    fim = instante
    inicio_dia = instante.astimezone(zona).replace(hour=0, minute=0, second=0, microsecond=0)
    inicio = fim - timedelta(minutes=30) if estudo else inicio_dia

    if isinstance(uso, UsoDisponivel):
        origem = 'SIMULATED' if simulado else 'ANDROID_USAGE_STATS'
        if uso.source != origem or len(uso.apps) > 1 or any(app.packageName != pacote for app in uso.apps):
            raise ValueError('Origem ou aplicativo fora do escopo autorizado.')

        inicio, fim = uso.requestedPeriod.start, uso.requestedPeriod.end
        if fim != instante or not fim <= uso.collectedAt <= agora + timedelta(seconds=30):
            raise ValueError('A coleta deve ser recente e respeitar a ordem dos horários.')
        if estudo and fim - inicio != timedelta(minutes=30):
            raise ValueError('A declaração de estudo cobre os últimos 30 minutos.')
        inicio_do_relatorio = fim.astimezone(zona).replace(hour=0, minute=0, second=0, microsecond=0)
        if not estudo and inicio != inicio_do_relatorio:
            raise ValueError('O limite diário exige a janela que começa à meia-noite local.')

        if estudo and uso.apps:
            # O contrato do Analista usa "aberturas". A fonte só registra retomadas observadas.
            retomadas = uso.apps[0].observedForegroundEntries
        relatorio.update(
            source=uso.source, precision=uso.precision, userId=perfil.usuario_id,
            requestedPeriod={'start': horario_utc(inicio), 'end': horario_utc(fim)},
            collectedAt=horario_utc(uso.collectedAt),
            apps=[app.model_dump(include={'packageName', 'appName', 'foregroundTimeMs', 'category'})
                  for app in uso.apps],
        )

    return EntradaMonitor.model_validate({
        'alerta_id': pedido.requestId,
        'fuso': zona.key,
        'relatorio_uso': relatorio,
        'alerta': {
            'usuario_id': perfil.usuario_id,
            'script_origem': 'android_local_estudo' if estudo else 'android_local_meta_diaria',
            'motivo': 'Consulta solicitada no aplicativo.',
            'horario_alerta': instante.isoformat(),
            'periodo_uso': {'inicio': horario_utc(inicio), 'fim': horario_utc(fim)},
            'evento_aplicativo': {'tipo': pedido.tipo, 'pacote': pacote, 'aberturas': retomadas},
        },
    })
