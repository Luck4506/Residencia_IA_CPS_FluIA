"""Contrato e ponto de entrada dos alertas no Agente Analista."""

from pydantic import BaseModel, ConfigDict, Field, FiniteFloat, ValidationError

from agente_analista.perfil.checkins import resumo_exibivel
from agente_analista.contexto import consultar_contexto
from agente_analista.contratos import Horario, PeriodoUso, Texto
from agente_analista.diagnostico import EventoAplicativo, gerar_diagnostico
from agente_analista.perfil.contrato import PERFIS_MOCK, ConsultaPerfis
from agente_analista.uso_android import USO_ANDROID_MOCK, ConsultaUsoAndroid


class AlertaUso(BaseModel):
    """Dados que o Analista espera receber dos scripts de monitoramento."""

    model_config = ConfigDict(extra='forbid', strict=True)

    usuario_id: Texto
    script_origem: Texto
    motivo: Texto
    horario_alerta: Horario
    periodo_uso: PeriodoUso
    indicadores: dict[Texto, FiniteFloat] = Field(default_factory=dict)
    evento_aplicativo: EventoAplicativo | None = None


MENSAGENS_VALIDACAO = {
    'missing': 'Campo obrigatório ausente.',
    'extra_forbidden': 'Campo fora do contrato.',
    'string_type': 'Informe um texto.',
    'string_too_short': 'Informe um texto não vazio.',
    'timezone_aware': 'Informe o fuso horário com Z ou um deslocamento como -03:00.',
    'model_type': 'Informe um objeto.',
    'dict_type': 'Informe um objeto de indicadores.',
    'float_type': 'Informe um valor numérico.',
    'finite_number': 'Informe um valor numérico finito.',
}


def iniciar_analise(
    alerta: AlertaUso,
    perfis: ConsultaPerfis = PERFIS_MOCK,
    uso_android: ConsultaUsoAndroid = USO_ANDROID_MOCK,
) -> dict:
    """Reúne perfil, metas e dados de uso associados ao alerta."""
    contexto = consultar_contexto(
        alerta.usuario_id, alerta.periodo_uso, perfis, uso_android, referencia_checkins=alerta.horario_alerta,
    )

    return {
        'etapa': 'consulta_contexto',
        **alerta.model_dump(mode='json', exclude_unset=True),
        'indicadores': alerta.indicadores,
        'contexto': contexto,
    }


def receber_alerta(
    dados: object,
    *,
    perfis: ConsultaPerfis = PERFIS_MOCK,
    uso_android: ConsultaUsoAndroid = USO_ANDROID_MOCK,
) -> dict:
    """Valida o objeto enviado pelo script antes de iniciar a análise."""
    try:
        alerta = AlertaUso.model_validate(dados)
    except ValidationError as erro:
        # O script recebe o nome do campo e o motivo, sem os valores recusados.
        erros_de_validacao = erro.errors(
            include_url=False,
            include_input=False,
            include_context=False,
        )
        erros = []

        for item in erros_de_validacao:
            # Usa pontos para indicar campos internos, como periodo_uso.inicio.
            campo = '.'.join(map(str, item['loc'])) or 'alerta'
            codigo = item['type']
            mensagem = MENSAGENS_VALIDACAO.get(codigo, item['msg'])

            erros.append({
                'campo': campo,
                'codigo': codigo,
                'mensagem': mensagem,
            })

        return {'status': 'rejeitado', 'erros': erros}

    analise = iniciar_analise(alerta, perfis, uso_android)
    diagnostico = gerar_diagnostico(analise)
    if 'checkins' in analise['contexto']:
        diagnostico['checkins'] = resumo_exibivel(analise['contexto']['checkins'])

    return {
        'status': 'analise_iniciada',
        'analise': analise,
        'diagnostico': diagnostico,
    }
