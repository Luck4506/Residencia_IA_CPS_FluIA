"""Adapta o resumo mínimo do serviço de foco à mesma entrada do monitor periódico."""

from datetime import datetime, timedelta
from threading import Lock
from typing import Literal
from uuid import UUID
from zoneinfo import ZoneInfo

from pydantic import BaseModel, ConfigDict, Field

from agente_analista.contratos import Horario
from agente_analista.integracao_android import EntradaMonitor, conferir_fuso
from agente_analista.uso_android import horario_utc

from .signals import PielotAndroid


TIPO_FOCO = 'monitor_foco'
DURACAO_MAXIMA = timedelta(hours=4)


class PedidoFoco(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    requestId: str = Field(pattern=r'^[a-f0-9-]{36}$')
    consentimento_envio: Literal[True]
    fuso: str = Field(max_length=100)
    inicio: Horario
    observado_ate: Horario
    fim_planejado: Horario
    fora_do_foco_ms: int = Field(ge=0)
    limite_min: int = Field(ge=0, le=240)
    eventos: int = Field(gt=0)
    pielot_android: PielotAndroid | None = None

    def para_ocorrencia(
        self, usuario: str, agora: datetime, *, simulado: bool = False, cenario_encerrado: bool = False,
    ) -> EntradaMonitor:
        zona = ZoneInfo(conferir_fuso(self.fuso))
        if (
            UUID(self.requestId).version != 4
            or (not cenario_encerrado and not agora - timedelta(minutes=1)
                <= self.observado_ate <= agora + timedelta(seconds=30))
            or not self.inicio < self.observado_ate < self.fim_planejado
            or (self.fim_planejado <= agora) != cenario_encerrado
            or self.fim_planejado - self.inicio > DURACAO_MAXIMA
            or timedelta(minutes=self.limite_min) > self.fim_planejado - self.inicio
            or timedelta(milliseconds=self.fora_do_foco_ms) > self.observado_ate - self.inicio
        ):
            raise ValueError('A sessão precisa estar ativa e a leitura deve caber no período autorizado.')

        inicio, fim = horario_utc(self.inicio), horario_utc(self.observado_ate)
        return EntradaMonitor.model_validate({
            'alerta_id': self.requestId,
            'fuso': zona.key,
            'alerta': {
                'usuario_id': usuario,
                'script_origem': TIPO_FOCO,
                'motivo': 'Leitura estimada do tempo fora dos apps permitidos na sessão de foco.',
                'horario_alerta': self.observado_ate.astimezone(zona).isoformat(),
                'periodo_uso': {'inicio': inicio, 'fim': fim},
                'indicadores': {
                    'minutos_distraidos': self.fora_do_foco_ms / 60_000,
                    'limite_distracao': self.limite_min,
                },
            },
            'relatorio_uso': {
                'status': 'success', 'userId': usuario,
                'source': 'SIMULATED' if simulado else 'ANDROID_USAGE_EVENTS',
                'precision': 'android_events_estimated', 'collectedAt': fim,
                'requestedPeriod': {'start': inicio, 'end': fim}, 'apps': [],
            },
        })


class TentativasFoco:
    """Reserva a sessão antes da análise, inclusive quando o histórico é desativado."""

    def __init__(self):
        self._lock = Lock()
        self._sessoes: dict[tuple[str, str], datetime] = {}

    def esquecer(self, usuario: str) -> None:
        with self._lock:
            self._sessoes = {chave: fim for chave, fim in self._sessoes.items() if chave[0] != usuario}

    def reservar(self, usuario: str, pedido: PedidoFoco, agora: datetime) -> bool:
        with self._lock:
            self._sessoes = {chave: fim for chave, fim in self._sessoes.items() if fim > agora}
            chave = (usuario, pedido.requestId)
            if chave in self._sessoes:
                return False
            self._sessoes[chave] = pedido.fim_planejado
            return True
