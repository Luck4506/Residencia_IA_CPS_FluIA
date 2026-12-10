"""Resumos fictícios da instalação Cenários. A análise recebe os contratos usuais."""

from contextvars import ContextVar
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta, timezone
from threading import Lock
from time import monotonic
from uuid import uuid4

from pydantic import BaseModel, ConfigDict, Field

from agente_analista.perfil.cadastro import CadastroPerfil, PacoteAndroid
from agente_analista.perfil.checkins import zona_checkin


PORTA_CENARIOS = 28766
PORTA_VALIDACAO = 28767
MINUTO = 60_000
APP = 'teste.fluia.videos'
MONITOR = '/recommendations/local/monitor'
FOCO = '/recommendations/local/foco'

# Datas fechadas, do dia mais antigo até ontem. None é ausência de coleta.
PIELOT_COMPLETO = (145, None, 172, 161, None, 218, 251)
PIELOT_INSUFICIENTE = (145, None, 172, 161, None, None, None)


class FocoCenario(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')

    duracao: int = Field(ge=1, le=240)
    limite: int = Field(ge=0, le=240)


class PrepararCenario(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')

    nome: str
    fuso: str = Field(max_length=100)
    pacote: PacoteAndroid | None = None
    foco: FocoCenario | None = None


_relogio: ContextVar = ContextVar('relogio_cenarios', default=None)
_referencia_perfil: ContextVar = ContextVar('referencia_perfil_cenarios', default=None)


def agora_cenarios():
    relogio = _relogio.get()
    return relogio() if relogio else datetime.now(timezone.utc)


def referencia_checkins_cenarios():
    return _referencia_perfil.get() or datetime.now(timezone.utc)


@dataclass(frozen=True)
class Cenario:
    rota: str
    pedido: dict
    observado: datetime
    descricao: str
    duracao_entrega_ms: int
    encerrado: bool

    def manifesto(self) -> dict:
        return {
            'rota': self.rota, 'pedido': self.pedido, 'descricao': self.descricao,
            'validade_ms': self.duracao_entrega_ms, 'encerrado': self.encerrado,
        }


def construir(preparo: PrepararCenario, dia: date, cadastro: CadastroPerfil) -> Cenario:
    nome = preparo.nome
    if nome not in {'rotina', 'madrugada', 'diurno', 'foco', 'pos_foco', 'fim_durante'}:
        raise ValueError('Cenário desconhecido.')
    zona = zona_checkin(preparo.fuso)
    observado = datetime.combine(dia, time(4 if nome == 'madrugada' else 15), tzinfo=zona)
    if nome == 'madrugada':
        # O roteiro específico dura quatro horas de relógio e também de tempo decorrido.
        while observado.timestamp() - datetime.combine(dia, time(0), tzinfo=zona).timestamp() != 14_400:
            dia += timedelta(days=1)
            observado = datetime.combine(dia, time(4), tzinfo=zona)
    foco = nome in {'foco', 'pos_foco', 'fim_durante'}
    instante = observado.astimezone(timezone.utc)
    # A primeira data corresponde a sete dias atrás, a última a ontem no fuso do relógio.
    totais = PIELOT_COMPLETO if nome == 'madrugada' else PIELOT_INSUFICIENTE
    pedido = {
        'requestId': str(uuid4()), 'consentimento_envio': True, 'fuso': zona.key,
        'observado_ate': observado.isoformat(),
        'pielot_android': {'historico': [
            {'data': (dia - timedelta(days=7 - i)).isoformat(), 'uso_total_minutos': total}
            for i, total in enumerate(totais)
        ]},
    }
    if foco:
        config = preparo.foco
        if config is None or config.limite >= config.duracao:
            raise ValueError('Salve uma duração de foco maior que o limite de distração em Metas.')
        minutos_observados = min(config.duracao - 0.1, max(25, config.limite + 0.5))
        minutos_fora = min(minutos_observados, max(10, config.limite + 0.25))
        inicio = instante - timedelta(minutes=minutos_observados)
        # O primeiro trecho fictício termina antes de a meta iniciar.
        uso_fora = (
            (inicio - timedelta(minutes=30), inicio - timedelta(minutes=2)),
            (instante - timedelta(minutes=minutos_fora), instante),
        )
        fora_ms = sum(
            int((min(fim, instante) - max(inicio, inicio_app)).total_seconds() * 1000)
            for inicio_app, fim in uso_fora if max(inicio, inicio_app) < min(fim, instante)
        )
        prazo = {'foco': 300_000, 'pos_foco': 0, 'fim_durante': 1_000}[nome]
        fim_planejado = inicio + timedelta(minutes=config.duracao)
        pedido.update(inicio=inicio.isoformat(), fim_planejado=fim_planejado.isoformat(),
                      fora_do_foco_ms=fora_ms, limite_min=config.limite, eventos=3)
        descricao = (f'Foco · {fora_ms / MINUTO:g} min fora durante a meta, limite cadastrado de '
                     f'{config.limite} min. Os 28 min anteriores ficaram fora do recorte.')
        prazo = min(prazo, int((fim_planejado - instante).total_seconds() * 1000))
        return Cenario(FOCO, pedido, observado, descricao, prazo, nome == 'pos_foco')

    intervalo = cadastro.monitor_intervalo_min
    parcial, continuo, trechos, ativo = {
        'rotina': (4, 2, 3, False),
        'madrugada': (intervalo, 240, 1, True),
        'diurno': (min(14, intervalo), 5, 4, True),
    }[nome]
    descricao = {
        'rotina': 'Uso fictício · 4 min em três trechos, já encerrado.',
        'madrugada': f'Uso fictício contínuo das 00:00 às 04:00, em curso; {intervalo} min na janela do monitor.',
        'diurno': f'Uso fictício · {parcial} min intermitentes às 15:00, com trecho de até 5 min.',
    }[nome]
    pedido.update(
        observado_de=(instante - timedelta(minutes=intervalo)).isoformat(), fonte='SIMULATED',
        precisao='android_events_estimated', cobertura='desconhecida', modo_teste=False,
        apps=[{'pacote': preparo.pacote or APP, 'primeiro_plano_ms': parcial * MINUTO, 'maior_continuo_ms': continuo * MINUTO,
               'trechos_observados': trechos, 'em_curso_no_fim': ativo}],
    )
    return Cenario(MONITOR, pedido, observado, descricao, 300_000 if ativo else 0, False)


class Cenarios:
    def __init__(self, base, *, agora=lambda: datetime.now(timezone.utc)):
        self.base = base
        self.agora = agora
        self._lock = Lock()
        self._pendentes = {}
        self._em_analise = set()
        self._ultima_observacao = {}

    def preparar(self, usuario, preparo: PrepararCenario):
        with self._lock:
            if usuario in self._em_analise:
                raise ValueError('Aguarde a análise atual.')
            cadastro = self.base.ler(usuario)
            self.validar_consentimento(cadastro, monitor=preparo.nome in {'rotina', 'madrugada', 'diurno'})
            zona = zona_checkin(preparo.fuso)
            diario = cadastro.monitor.cenarios
            # O próximo dia fictício é posterior às rodadas retidas, inclusive se o fuso mudar.
            datas = [item.alerta.ocorrido_em.astimezone(zona).date() + timedelta(days=1)
                     for item in diario.eventos.values()]
            instantes = [dia.ultimo_fim for dia in diario.medicoes.values()]
            ultima = self._ultima_observacao.get(usuario)
            if ultima is not None:
                instantes.append(ultima)
            datas.extend(fim.astimezone(zona).date() + timedelta(days=1) for fim in instantes)
            dia = max([self.agora().astimezone(zona).date(), *datas])
            cenario = construir(preparo, dia, cadastro)
            self._pendentes[usuario] = cenario
            return cenario.manifesto()

    @staticmethod
    def validar_consentimento(cadastro, *, monitor):
        if cadastro is None or not cadastro.consentimentos.analisar_uso_android or (
            monitor and not cadastro.consentimentos.monitorar_uso_android
        ):
            raise PermissionError('Cadastre e autorize a análise e o gatilho correspondente em Privacidade.')

    def analisar(self, usuario, rota, pedido, executar):
        self.validar_consentimento(self.base.ler(usuario), monitor=rota == MONITOR)
        with self._lock:
            cenario = self._pendentes.get(usuario)
            if cenario is None or rota != cenario.rota or pedido != cenario.pedido:
                raise ValueError('O resumo deve corresponder ao cenário preparado.')
            self._pendentes.pop(usuario)
            self._em_analise.add(usuario)
            self._ultima_observacao[usuario] = cenario.observado
        inicio = monotonic()
        referencia = cenario.observado.astimezone(timezone.utc) + timedelta(seconds=1)
        if cenario.encerrado:
            referencia = datetime.fromisoformat(cenario.pedido['fim_planejado']) + timedelta(seconds=1)
        relogio = lambda: referencia + timedelta(seconds=monotonic() - inicio)
        contexto = _relogio.set(relogio)
        contexto_real = _referencia_perfil.set(self.agora())
        try:
            resultado = executar(cenario, relogio)
            perfil = self.base.ler(usuario)
            diario = perfil.monitor.cenarios if perfil else None
            registro = diario.eventos.get(pedido['requestId']) if diario else None
            return {
                **resultado, 'cenario': True, 'observado_em': cenario.observado.isoformat(),
                'historico': {'registro_salvo': bool(registro and registro.encaminhamento),
                              'total': len(diario.eventos) if diario else 0},
            }
        finally:
            _referencia_perfil.reset(contexto_real)
            _relogio.reset(contexto)
            with self._lock:
                self._em_analise.remove(usuario)

    def reset(self, usuario, limpar_tentativas):
        with self._lock:
            if usuario in self._em_analise:
                raise ValueError('Aguarde a análise atual antes de limpar o perfil.')
            self._pendentes.pop(usuario, None)
            self._ultima_observacao.pop(usuario, None)
            self.base.limpar_cenarios(usuario)
            limpar_tentativas(usuario)
            return {'historico_limpo': True}
