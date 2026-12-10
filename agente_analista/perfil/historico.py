"""Registros do monitor e verificação de uma pausa na demonstração."""

from dataclasses import dataclass
from datetime import date, datetime, timedelta
from typing import Annotated, Literal
from zoneinfo import ZoneInfo

from pydantic import AwareDatetime, BaseModel, BeforeValidator, ConfigDict, Field, StringConstraints, ValidationError
from pydantic import field_validator, model_validator

from agente_analista.perfil.medicoes import DiaMedido, MAX_DIAS_GUARDADOS
from agente_analista.perfil.checkins import ler_timestamp, zona_checkin
from agente_acao.contratos import MetodoEnviarNotificacao, PropostaAcao
from agente_analista.contratos import IntervaloComFuso, PeriodoUso
from agente_analista.diagnostico import TipoEvento
from agente_analista.uso_android import RelatorioAndroid, normalizar_relatorio


RETENCAO_MONITOR = timedelta(days=30)
LIMITE_EVENTOS_MONITOR = 500
JANELA_RECURRENCIA_DIAS = 7
MINIMO_DIAS_RECORRENCIA = 3
PAUSA_DEMO_MINUTOS = 10
MENSAGEM_PAUSA_DEMO = (
    f'Se quiser, passe os próximos {PAUSA_DEMO_MINUTOS} minutos sem usar este aplicativo em primeiro plano.'
)

IdAlerta = Annotated[str, StringConstraints(min_length=1, max_length=128)]
TextoLimitado = Annotated[str, StringConstraints(min_length=1, max_length=255)]
Instante = Annotated[AwareDatetime, BeforeValidator(ler_timestamp)]
Adesao = Literal['cumpriu', 'nao_cumpriu', 'nao_verificado']
EscopoMonitor = Literal['historico', 'repasse']


class DadosMonitor(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)


class AlertaObservado(DadosMonitor):
    alerta_id: IdAlerta
    ocorrido_em: Instante
    fuso: Annotated[str, StringConstraints(min_length=1, max_length=100)]
    tipo: TipoEvento | Literal['monitor_foco'] | None = None
    pacote: TextoLimitado | None = None
    origem: Literal['SIMULATED', 'ANDROID_USAGE_STATS', 'ANDROID_USAGE_EVENTS'] | None = None
    impressao_evidencia: Annotated[str, StringConstraints(pattern=r'^[0-9a-f]{64}$')] = Field(repr=False)

    @field_validator('fuso')
    @classmethod
    def validar_fuso(cls, fuso: str) -> str:
        return zona_checkin(fuso).key


class SugestaoRegistrada(DadosMonitor):
    id: Annotated[str, StringConstraints(min_length=1, max_length=140)]
    ferramenta: Annotated[str, StringConstraints(min_length=1, max_length=64)] | None
    pausa_demo_minutos: Literal[10] | None = None


class ApresentacaoSimulada(IntervaloComFuso):
    inicio: Instante
    fim: Instante
    origem: Literal['SIMULATED'] = 'SIMULATED'


class RegistroMonitor(DadosMonitor):
    alerta: AlertaObservado
    confirmado: bool
    encaminhamento: Annotated[str, StringConstraints(min_length=1, max_length=90)] | None = None
    estado_proposta: Literal['sem_proposta', 'falha', 'sugerida', 'invalida'] | None = None
    sugestao: SugestaoRegistrada | None = None
    revisao: Literal['aceita', 'recusada'] | None = None
    parecer: Literal['merece_atencao', 'sem_indicacao', 'inconclusivo'] | None = None
    apresentacao: ApresentacaoSimulada | None = None
    execucao: None = None
    adesao: Adesao = 'nao_verificado'
    verificada_em: Instante | None = None

    @model_validator(mode='after')
    def conferir_vinculos(self):
        if self.revisao == 'aceita' and self.sugestao is None:
            raise ValueError('Uma revisão aceita precisa de sugestão.')
        if self.apresentacao is not None and (
            self.alerta.origem != 'SIMULATED' or self.revisao != 'aceita'
            or self.sugestao is None or self.sugestao.pausa_demo_minutos != PAUSA_DEMO_MINUTOS
            or self.apresentacao.inicio < self.alerta.ocorrido_em
            or self.apresentacao.fim - self.apresentacao.inicio != timedelta(minutes=PAUSA_DEMO_MINUTOS)
        ):
            raise ValueError('A apresentação precisa corresponder à pausa simulada revisada.')
        if self.adesao != 'nao_verificado' and (
            self.apresentacao is None or self.verificada_em is None or self.verificada_em < self.apresentacao.fim
        ):
            raise ValueError('A adesão verificada exige uma apresentação e evidência posterior.')
        if self.adesao == 'nao_verificado' and self.verificada_em is not None:
            raise ValueError('Só registre data de verificação após confirmar a adesão.')
        return self


class DiarioCenarios(DadosMonitor):
    """Somente observações simuladas. As autorizações ficam no histórico do cadastro."""

    medicoes: dict[str, DiaMedido] = Field(default_factory=dict, max_length=MAX_DIAS_GUARDADOS)
    eventos: dict[IdAlerta, RegistroMonitor] = Field(default_factory=dict, max_length=LIMITE_EVENTOS_MONITOR)
    atualizado_em: Instante | None = None

    @model_validator(mode='after')
    def conferir_origem(self):
        if any(chave != item.alerta.alerta_id or item.alerta.origem != 'SIMULATED'
               for chave, item in self.eventos.items()) or any(
            item.origem != 'SIMULATED' for item in self.medicoes.values()
        ):
            raise ValueError('O diário de cenários aceita apenas ocorrências fictícias.')
        if (self.eventos or self.medicoes) and self.atualizado_em is None:
            raise ValueError('A retenção do diário exige a data real de atualização.')
        return self

    def expirar_janelas(self, limite: datetime) -> None:
        self.eventos = {chave: item for chave, item in self.eventos.items() if item.alerta.ocorrido_em > limite}
        self.medicoes = {chave: dia for chave, dia in self.medicoes.items() if dia.primeiro_inicio > limite}


class HistoricoMonitor(DadosMonitor):
    autorizado: bool = False
    repasse_autorizado: bool = False
    medicoes_autorizadas: bool = False
    medicoes: dict[str, DiaMedido] = Field(default_factory=dict, max_length=MAX_DIAS_GUARDADOS)
    revisao_historico: Annotated[int, Field(ge=0)] = 0
    revisao_repasse: Annotated[int, Field(ge=0)] = 0
    eventos: dict[IdAlerta, RegistroMonitor] = Field(default_factory=dict, max_length=LIMITE_EVENTOS_MONITOR)

    cenarios: DiarioCenarios = Field(default_factory=DiarioCenarios, repr=False)

    @model_validator(mode='after')
    def conferir_autorizacao(self):
        if not self.autorizado and (self.repasse_autorizado or self.eventos or self.cenarios.eventos or self.medicoes_autorizadas):
            raise ValueError('O histórico de eventos do monitor exige autorização.')
        if any(chave != item.alerta.alerta_id for chave, item in self.eventos.items()):
            raise ValueError('A chave do evento precisa corresponder ao ID do alerta.')
        if not self.medicoes_autorizadas and (self.medicoes or self.cenarios.medicoes):
            raise ValueError('A guarda de medições exige autorização.')
        return self

    def definir_medicoes(self, permitir: bool) -> None:
        if self.medicoes_autorizadas != permitir:
            self.medicoes_autorizadas = permitir
            self.revisao_historico += 1
        if not permitir:
            self.medicoes.clear()
            self.cenarios.medicoes.clear()

    def definir_repasse(self, permitir: bool) -> None:
        if self.repasse_autorizado != permitir:
            self.repasse_autorizado = permitir
            self.revisao_repasse += 1

    def limpar(self) -> None:
        if self.eventos or self.medicoes or self.cenarios.atualizado_em:
            self.cenarios = DiarioCenarios()
            self.eventos.clear()
            self.medicoes.clear()
            self.revisao_historico += 1

    def definir_historico(self, permitir: bool) -> None:
        if self.autorizado != permitir:
            self.autorizado = permitir
            self.revisao_historico += 1
        if not permitir:
            self.cenarios = DiarioCenarios()
            self.eventos.clear()
            self.definir_repasse(False)
            self.definir_medicoes(False)


@dataclass(frozen=True)
class RodadaMonitor:
    registro: RegistroMonitor
    novo: bool
    revisao_historico: int
    revisao_repasse: int
    repasse_autorizado: bool


class ConfirmacaoSintetica(DadosMonitor):
    alerta_id: IdAlerta
    sugestao_id: Annotated[str, StringConstraints(min_length=1, max_length=140)]
    cobertura: IntervaloComFuso | None = None
    relatorio_uso: dict


def dias_confirmados(historico: HistoricoMonitor | DiarioCenarios, registro: RegistroMonitor) -> int:
    if not registro.confirmado or not registro.alerta.pacote or not registro.alerta.origem:
        return 0
    alerta = registro.alerta
    zona = ZoneInfo(alerta.fuso)
    ultimo_dia = alerta.ocorrido_em.astimezone(zona).date()
    primeiro_dia = date.fromordinal(max(1, ultimo_dia.toordinal() - JANELA_RECURRENCIA_DIAS + 1))

    dias = set()
    for anterior in historico.eventos.values():
        item = anterior.alerta
        if (
            anterior.confirmado and item.tipo == alerta.tipo and item.pacote == alerta.pacote
            and item.origem == alerta.origem and item.ocorrido_em <= alerta.ocorrido_em
        ):
            dia = item.ocorrido_em.astimezone(zona).date()
            if primeiro_dia <= dia <= ultimo_dia:
                dias.add(dia)
    return len(dias)


def texto_recorrencia(dias: int) -> str:
    return (
        '[RECORRÊNCIA OBSERVADA NO MONITOR]\n'
        f'O mesmo tipo de alerta deste aplicativo foi confirmado em {dias} dias distintos '
        f'na janela de {JANELA_RECURRENCIA_DIAS} dias. '
        'A contagem descreve os alertas observados e pode contextualizar a proposta sobre este evento.\n'
        '[/RECORRÊNCIA OBSERVADA NO MONITOR]'
    )


def registrar_resultado_interno(registro: RegistroMonitor, resultado: dict) -> None:
    registro.encaminhamento = resultado['diagnostico']['encaminhamento']
    registro.parecer = resultado['diagnostico'].get('avaliacao_uso')
    registro.revisao = resultado.get('avaliacao', {}).get('decisao')
    proposta = resultado.get('proposta')
    if proposta is None:
        if 'sem_acao' in resultado:
            registro.estado_proposta = 'sem_proposta'
        elif 'erro_acao' in resultado:
            registro.estado_proposta = 'falha'
        return

    if 'orientacao' in proposta:
        registro.estado_proposta = 'sugerida'
        # Para cards, o histórico guarda o aceite sem gravar o texto nem uma ferramenta.
        if registro.revisao == 'aceita':
            registro.sugestao = SugestaoRegistrada(
                id=f'{registro.alerta.alerta_id}:sugestao', ferramenta=None,
            )
        return

    try:
        validada = PropostaAcao.model_validate({
            campo: proposta[campo] for campo in ('metodo_acao', 'justificativa') if campo in proposta
        })
    except ValidationError:
        # Uma proposta recusada por dados inválidos não é elegível para verificação.
        registro.estado_proposta = 'invalida'
        return

    metodo = validada.metodo_acao
    pausa = (
        registro.alerta.origem == 'SIMULATED' and registro.revisao == 'aceita'
        and isinstance(metodo, MetodoEnviarNotificacao) and metodo.parametros.aplicativo
        and metodo.parametros.mensagem == MENSAGEM_PAUSA_DEMO
    )
    registro.estado_proposta = 'sugerida'
    registro.sugestao = SugestaoRegistrada(
        id=f'{registro.alerta.alerta_id}:sugestao', ferramenta=metodo.tool,
        pausa_demo_minutos=PAUSA_DEMO_MINUTOS if pausa else None,
    )


def medir_adesao(
    registro: RegistroMonitor, confirmacao: ConfirmacaoSintetica, usuario_id: str, agora: datetime,
) -> Adesao:
    janela = registro.apresentacao
    if (
        janela is None or registro.sugestao is None or registro.alerta.origem != 'SIMULATED'
        or registro.alerta.alerta_id != confirmacao.alerta_id or registro.sugestao.id != confirmacao.sugestao_id
        or confirmacao.cobertura is None
    ):
        return 'nao_verificado'

    cobertura = confirmacao.cobertura
    if cobertura.inicio > janela.inicio or cobertura.fim < janela.fim:
        return 'nao_verificado'

    try:
        bruto = confirmacao.relatorio_uso
        relatorio = RelatorioAndroid.model_validate(bruto)
        if (
            relatorio.source != 'SIMULATED' or relatorio.precision != 'simulated_exact_window'
            or relatorio.userId != usuario_id or not cobertura.fim <= relatorio.collectedAt <= agora
        ):
            return 'nao_verificado'
        periodo = PeriodoUso.model_validate({'inicio': janela.inicio.isoformat(), 'fim': janela.fim.isoformat()})
        uso = normalizar_relatorio(bruto, usuario_id, periodo)
    except (ValueError, OverflowError):
        return 'nao_verificado'

    if uso['status'] != 'disponivel' or uso['registros_duplicados']:
        return 'nao_verificado'

    for app in uso['aplicativos']:
        if app['pacote'] == registro.alerta.pacote:
            return 'cumpriu' if app['duracao_ms'] == 0 else 'nao_cumpriu'
    return 'nao_verificado'
