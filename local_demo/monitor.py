"""Contrato de resumos periódicos, sem eventos brutos nem meta obrigatória."""

from datetime import datetime, timedelta
from threading import Lock
from typing import Literal
from uuid import UUID
from zoneinfo import ZoneInfo

from pydantic import BaseModel, ConfigDict, Field

from agente_analista.contratos import Horario
from agente_analista.integracao_android import EntradaMonitor, conferir_fuso
from agente_analista.perfil.cadastro import PacoteAndroid
from agente_analista.uso_android import horario_utc


from .signals import PielotAndroid


TIPO_MONITOR = 'resumo_uso_janela'
PRECISAO = 'android_events_estimated'
INTERVALO_TESTE = timedelta(seconds=30)


class AppObservado(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    pacote: PacoteAndroid
    primeiro_plano_ms: int = Field(gt=0)
    maior_continuo_ms: int = Field(gt=0, le=86_400_000)
    trechos_observados: int = Field(gt=0)
    em_curso_no_fim: bool


class PedidoMonitor(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    requestId: str = Field(pattern=r'^[a-f0-9-]{36}$')
    consentimento_envio: Literal[True]
    fuso: str = Field(max_length=100)
    observado_de: Horario
    observado_ate: Horario
    apps: list[AppObservado] = Field(min_length=1, max_length=3)
    cobertura: Literal['desconhecida']
    fonte: Literal['ANDROID_USAGE_EVENTS', 'SIMULATED']
    precisao: Literal['android_events_estimated']
    modo_teste: bool = False
    pielot_android: PielotAndroid | None = None

    def para_ocorrencia(
        self, usuario: str, agora: datetime, *, minutos: int, teste: bool, simulado: bool,
    ) -> EntradaMonitor:
        if self.modo_teste != teste or (self.fonte == 'SIMULATED') != simulado:
            raise ValueError('A origem e o modo precisam corresponder à ponte.')
        if UUID(self.requestId).version != 4:
            raise ValueError('Identificador de ocorrência inválido.')
        zona = ZoneInfo(conferir_fuso(self.fuso))
        inicio, fim = self.observado_de, self.observado_ate
        if not agora - timedelta(minutes=5) <= fim <= agora + timedelta(seconds=30):
            raise ValueError('A observação precisa ser recente.')
        duracao = INTERVALO_TESTE if teste else timedelta(minutes=minutos)
        total = sum(app.primeiro_plano_ms for app in self.apps)
        if (
            fim - inicio != duracao or total > duracao / timedelta(milliseconds=1)
            or len({app.pacote for app in self.apps}) != len(self.apps)
            or sum(app.em_curso_no_fim for app in self.apps) > 1
            or any(app.trechos_observados > app.primeiro_plano_ms for app in self.apps)
        ):
            raise ValueError('Resumo incompatível com a cadência ou os aplicativos da janela.')

        periodo = {'inicio': horario_utc(inicio), 'fim': horario_utc(fim)}
        principal = max(self.apps, key=lambda app: app.primeiro_plano_ms)
        return EntradaMonitor.model_validate({
            'alerta_id': self.requestId,
            'fuso': zona.key,
            'alerta': {
                'usuario_id': usuario,
                'script_origem': 'android_local_monitor',
                'motivo': 'Resumo periódico de uma janela com uso em primeiro plano observado.',
                'horario_alerta': fim.astimezone(zona).isoformat(),
                'periodo_uso': periodo,
                'evento_aplicativo': {'tipo': TIPO_MONITOR, 'pacote': principal.pacote},
            },
            'relatorio_uso': {
                'status': 'success', 'source': self.fonte, 'precision': PRECISAO,
                'userId': usuario, 'collectedAt': horario_utc(fim),
                'requestedPeriod': {'start': periodo['inicio'], 'end': periodo['fim']},
                'apps': [{
                    'packageName': app.pacote, 'appName': app.pacote,
                    'foregroundTimeMs': app.primeiro_plano_ms,
                    'longestContinuousMs': app.maior_continuo_ms,
                    'observedStretches': app.trechos_observados,
                    'ongoingAtWindowEnd': app.em_curso_no_fim,
                } for app in self.apps],
            },
        })


class TentativasMonitor:
    """Rejeita sobreposição e reenvio sem depender do histórico retido pelo perfil."""

    def __init__(self):
        self._lock = Lock()
        self._ultimos_fins: dict[str, datetime] = {}

    def esquecer(self, usuario: str) -> None:
        with self._lock:
            self._ultimos_fins.pop(usuario, None)

    def reservar(self, usuario: str, entrada: EntradaMonitor, agora: datetime) -> bool:
        periodo = entrada.alerta.periodo_uso
        with self._lock:
            expiracao = agora - timedelta(days=2)
            self._ultimos_fins = {perfil: fim for perfil, fim in self._ultimos_fins.items() if fim >= expiracao}
            ultimo_fim = self._ultimos_fins.get(usuario)
            if ultimo_fim is not None and periodo.inicio < ultimo_fim:
                return False
            self._ultimos_fins[usuario] = periodo.fim
            return True
