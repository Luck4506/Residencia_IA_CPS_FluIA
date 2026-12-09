"""Validação, resumo e orientação local dos check-ins voluntários do FluIA."""

from collections.abc import Callable
from datetime import date, datetime, timedelta
from typing import Annotated, Literal
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import (
    AwareDatetime, BaseModel, BeforeValidator, ConfigDict, Field, FiniteFloat, StringConstraints,
    field_validator, model_validator,
)

from agente_analista.contratos import ler_horario


RETENCAO_CHECKINS = timedelta(days=30)
JANELA_CHECKINS_DIAS = 7
MINIMO_DIAS_VALIDOS = 2
LIMIAR_SONO_HORAS = 7
LIMIAR_ESTRESSE = 4
LIMITE_TEXTO_CHECKIN = 280
ORIENTACOES_SONO = {
    'episodio_isolado': (
        'Se quiser, considere o que estava acontecendo naquele dia '
        'e observe a duração do sono nos próximos registros.'
    ),
    'recorrente': (
        'Se quiser, observe sua rotina de sono ao longo dos próximos dias. '
        'Você gostaria de incluir essa rotina em uma meta pessoal?'
    ),
}
ORIENTACOES_ESTRESSE = {
    'episodio_isolado': (
        'Se quiser, observe o que estava acontecendo no dia em que você informou mais estresse.'
    ),
    'recorrente': (
        'Se quiser, observe em que momentos o estresse se repete e se alguma mudança de rotina '
        'seria útil para você.'
    ),
}

HorasSono = Annotated[FiniteFloat, Field(ge=0, le=24)]
EscalaCheckin = Annotated[int, Field(ge=1, le=5)]
TextoCheckin = Annotated[
    str, StringConstraints(strip_whitespace=True, min_length=1, max_length=LIMITE_TEXTO_CHECKIN),
]


def zona_checkin(fuso: str) -> ZoneInfo:
    try:
        return ZoneInfo(fuso)
    except (ValueError, ZoneInfoNotFoundError) as erro:
        raise ValueError('Informe um fuso IANA válido, como America/Sao_Paulo.') from erro


def horario_no_fuso(instante: datetime, zona: ZoneInfo) -> datetime:
    try:
        return instante.astimezone(zona)
    except OverflowError:
        # Um horário no limite de datetime pode não caber no fuso do monitor.
        return instante


def ler_timestamp(valor: object) -> datetime:
    return valor if isinstance(valor, datetime) else ler_horario(valor)


class RespostasCheckin(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    sono_horas: HorasSono | None = None
    humor: EscalaCheckin | None = None
    estresse: EscalaCheckin | None = None
    janela_foco_ativa: Annotated[int, Field(ge=0, le=1)] | None = None
    relato_usuario: TextoCheckin | None = Field(default=None, repr=False)
    meta_usuario: TextoCheckin | None = Field(default=None, repr=False)

    @field_validator('relato_usuario', 'meta_usuario')
    @classmethod
    def validar_texto(cls, texto: str | None) -> str | None:
        if texto is not None and not texto.isprintable():
            raise ValueError('Use texto de uma linha, sem caracteres de controle.')
        return texto

    @model_validator(mode='after')
    def exigir_resposta(self):
        if all(valor is None for valor in self.model_dump().values()):
            raise ValueError('Informe pelo menos uma resposta para registrar o check-in.')
        return self


class CheckinDiario(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    registrado_em: Annotated[AwareDatetime, BeforeValidator(ler_timestamp)]
    fuso: Annotated[str, StringConstraints(min_length=1, max_length=100)]
    respostas: RespostasCheckin

    @model_validator(mode='after')
    def conferir_deslocamento(self):
        local = self.registrado_em.astimezone(zona_checkin(self.fuso))
        if local.utcoffset() != self.registrado_em.utcoffset():
            raise ValueError('O deslocamento do timestamp precisa corresponder ao fuso informado.')
        return self


def _resumir_indicador(valores: list[float], ocorre: Callable[[float], bool]) -> dict:
    dias_validos = len(valores)
    ocorrencias = sum(ocorre(valor) for valor in valores)
    status: Literal['dados_ausentes', 'dados_insuficientes', 'sem_ocorrencias', 'episodio_isolado', 'recorrente']
    if dias_validos == 0:
        status = 'dados_ausentes'
    elif dias_validos < MINIMO_DIAS_VALIDOS:
        status = 'dados_insuficientes'
    elif ocorrencias == 0:
        status = 'sem_ocorrencias'
    elif ocorrencias == 1:
        status = 'episodio_isolado'
    else:
        status = 'recorrente'

    return {'status': status, 'dias_validos': dias_validos, 'ocorrencias': ocorrencias}


def resumir_checkins(
    checkins: list[CheckinDiario], referencia: datetime, *, personalizar: bool = False, repassar: bool = False,
) -> dict:
    """Conta dias com respostas válidas para cada indicador, na mesma janela civil."""
    fim = referencia.date()
    inicio = date.fromordinal(max(1, fim.toordinal() - JANELA_CHECKINS_DIAS + 1))
    corte = referencia.timestamp()
    respostas = [
        item.respostas for item in checkins
        if inicio <= item.registrado_em.date() <= fim and item.registrado_em.timestamp() <= corte
    ]
    sono = _resumir_indicador(
        [resposta.sono_horas for resposta in respostas if resposta.sono_horas is not None],
        lambda horas: horas < LIMIAR_SONO_HORAS,
    )
    estresse = _resumir_indicador(
        [resposta.estresse for resposta in respostas if resposta.estresse is not None],
        lambda nivel: nivel >= LIMIAR_ESTRESSE,
    )
    if personalizar:
        orientacao_sono = ORIENTACOES_SONO.get(sono['status'])
        orientacao_estresse = ORIENTACOES_ESTRESSE.get(estresse['status'])
        if orientacao_sono:
            sono['orientacao'] = orientacao_sono
        if orientacao_estresse:
            estresse['orientacao'] = orientacao_estresse

    return {
        **sono,
        'inicio': inicio.isoformat(),
        'fim': fim.isoformat(),
        'dias_com_sono_curto': sono['ocorrencias'],
        'limiar_horas': LIMIAR_SONO_HORAS,
        'estresse': {**estresse, 'limiar': LIMIAR_ESTRESSE},
        'personalizacao_autorizada': personalizar,
        'repasse_autorizado': repassar,
    }


def resumo_exibivel(resumo: dict, *, incluir_orientacao: bool = True) -> dict:
    exibivel = {campo: valor for campo, valor in resumo.items() if not campo.startswith('_')}
    if not incluir_orientacao:
        exibivel.pop('orientacao', None)
        if 'estresse' in exibivel:
            exibivel['estresse'] = {
                campo: valor for campo, valor in exibivel['estresse'].items() if campo != 'orientacao'
            }
    return exibivel


def sinais_para_parecer(resumo: dict) -> dict:
    """Seleciona somente indicadores com padrão observado e autorização para personalizar."""
    if not resumo.get('personalizacao_autorizada'):
        return {}

    return {
        indicador: {campo: dados[campo] for campo in ('status', 'dias_validos', 'ocorrencias')}
        for indicador, dados in (('sono', resumo), ('estresse', resumo['estresse']))
        if dados['status'] in {'episodio_isolado', 'recorrente'}
    }


def formatar_sinais_para_acao(sinais: dict) -> str:
    nomes = {
        'sono': f'Duração de sono informada abaixo de {LIMIAR_SONO_HORAS} h',
        'estresse': f'Estresse informado em {LIMIAR_ESTRESSE} ou 5 na escala do check-in',
    }
    frequencias = {'episodio_isolado': 'episódio pontual', 'recorrente': 'ocorrência recorrente'}
    linhas = [
        f"- {nomes[indicador]}: {frequencias[dados['status']]} "
        f"em {dados['ocorrencias']} de {dados['dias_validos']} dias com resposta."
        for indicador, dados in sinais.items()
    ]
    return '\n'.join([
        '[CONTEXTO LONGITUDINAL AUTORIZADO]',
        'Autorreporte agregado dos últimos sete dias. Contexto para adaptar uma proposta sobre o evento observado.',
        *linhas,
        'Para um episódio pontual, considere o contexto daquele dia. Na recorrência, considere uma opção de rotina '
        'a observar, se pertinente à meta e às evidências da proposta.',
        'Os sinais são descritivos. Eles não estabelecem causa, diagnóstico ou autorização de ferramenta.',
        '[/CONTEXTO LONGITUDINAL AUTORIZADO]',
    ])


def formatar_resumo_checkins(resumo: dict) -> str:
    if resumo['status'] == 'sem_consentimento':
        return 'Check-ins locais. O histórico de check-ins está desativado.'

    mensagens = {
        'dados_ausentes': 'Sem respostas neste período.',
        'dados_insuficientes': f'São necessários {MINIMO_DIAS_VALIDOS} dias com resposta para avaliar a frequência.',
        'sem_ocorrencias': 'Nenhuma ocorrência nos dias com resposta.',
        'episodio_isolado': 'Episódio pontual.',
        'recorrente': 'Ocorrência recorrente.',
    }
    estresse = resumo['estresse']
    linhas = [
        f"Check-ins locais de {resumo['inicio']} a {resumo['fim']}.",
        f"Sono. {mensagens[resumo['status']]} {resumo['dias_validos']} dias com resposta. "
        f"{resumo['dias_com_sono_curto']} abaixo de {resumo['limiar_horas']} h.",
        f"Estresse. {mensagens[estresse['status']]} {estresse['dias_validos']} dias com resposta. "
        f"{estresse['ocorrencias']} com valor de {estresse['limiar']} ou 5.",
    ]
    orientacoes = [dados['orientacao'] for dados in (resumo, estresse) if 'orientacao' in dados]
    if orientacoes:
        linhas.extend(['', 'Orientação sobre os check-ins', *orientacoes])
    return '\n'.join(linhas)
