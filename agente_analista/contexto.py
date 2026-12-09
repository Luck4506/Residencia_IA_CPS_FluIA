"""Reúne as fontes consultadas pelo Analista após validar um alerta."""

from datetime import datetime

from agente_analista.contratos import PeriodoUso
from agente_analista.perfil.contrato import ConsultaPerfis, consentimento_ativo
from agente_analista.uso_android import ConsultaUsoAndroid, normalizar_relatorio


MENSAGENS_PERFIL = {
    'ausente': 'Perfil local não encontrado para o identificador do alerta.',
    'dados_invalidos': 'Perfil inválido ou identificador incompatível com o cadastro local.',
    'falha': 'Falha ao ler o perfil. Confira as permissões do armazenamento local.',
}


def consultar_contexto(
    usuario_id: str,
    periodo: PeriodoUso,
    perfis: ConsultaPerfis,
    uso_android: ConsultaUsoAndroid,
    *,
    referencia_checkins: datetime | None = None,
) -> dict:
    perfil = consultar_perfil(usuario_id, perfis, referencia_checkins=referencia_checkins)
    checkins = perfil.pop('checkins', None)

    if consentimento_ativo(perfil, 'analisar_uso_android'):
        uso = consultar_uso(usuario_id, periodo, uso_android)
    else:
        uso = {'status': 'sem_consentimento'}

    contexto = {'perfil': perfil, 'uso_android': uso}
    if checkins is not None:
        contexto['checkins'] = checkins
    return contexto


def consultar_uso(usuario_id: str, periodo: PeriodoUso, fonte: ConsultaUsoAndroid) -> dict:
    try:
        relatorio = fonte.consultar(usuario_id, periodo)
        return normalizar_relatorio(relatorio, usuario_id, periodo)
    except OSError:
        return {'status': 'falha'}
    except (ValueError, OverflowError):
        return {'status': 'dados_invalidos'}


def consultar_perfil(
    usuario_id: str, perfis: ConsultaPerfis, *, referencia_checkins: datetime | None = None,
) -> dict:
    consultar_checkins = getattr(perfis, 'consultar_com_checkins', None)
    resumo = None
    try:
        if referencia_checkins is not None and consultar_checkins is not None:
            perfil, resumo = consultar_checkins(usuario_id, referencia_checkins)
        else:
            perfil = perfis.consultar(usuario_id)
    except OSError:
        return {'status': 'falha', 'status_metas': 'indisponiveis'}
    except ValueError:
        return {'status': 'dados_invalidos', 'status_metas': 'indisponiveis'}

    if perfil is None:
        return {'status': 'ausente', 'status_metas': 'indisponiveis'}
    if perfil.usuario_id != usuario_id:
        return {'status': 'dados_invalidos', 'status_metas': 'indisponiveis'}

    consulta = {
        'status': 'disponivel',
        'status_metas': 'disponiveis' if perfil.metas else 'ausentes',
        'dados': perfil.model_dump(mode='json'),
    }
    if resumo is not None:
        consulta['checkins'] = resumo
    return consulta
