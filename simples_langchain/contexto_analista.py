"""Reúne as fontes consultadas pelo Analista após validar um alerta."""

from contratos_analista import PeriodoUso
from perfis_analista import ConsultaPerfis
from uso_android import ConsultaUsoAndroid, normalizar_relatorio


def consultar_contexto(
    usuario_id: str,
    periodo: PeriodoUso,
    perfis: ConsultaPerfis,
    uso_android: ConsultaUsoAndroid,
) -> dict:
    perfil = consultar_perfil(usuario_id, perfis)

    # Um erro na base de perfis não impede aproveitar o relatório de uso.
    try:
        relatorio = uso_android.consultar(usuario_id, periodo)
        uso = normalizar_relatorio(relatorio, usuario_id, periodo)
    except OSError:
        uso = {'status': 'falha'}
    except (ValueError, OverflowError):
        uso = {'status': 'dados_invalidos'}

    return {
        'perfil': perfil,
        'uso_android': uso,
    }


def consultar_perfil(usuario_id: str, perfis: ConsultaPerfis) -> dict:
    try:
        perfil = perfis.consultar(usuario_id)
    except OSError:
        return {'status': 'falha', 'status_metas': 'indisponiveis'}
    except ValueError:
        return {'status': 'dados_invalidos', 'status_metas': 'indisponiveis'}

    if perfil is None:
        return {'status': 'ausente', 'status_metas': 'indisponiveis'}
    if perfil.usuario_id != usuario_id:
        return {'status': 'dados_invalidos', 'status_metas': 'indisponiveis'}

    return {
        'status': 'disponivel',
        'status_metas': 'disponiveis' if perfil.metas else 'ausentes',
        'dados': perfil.model_dump(mode='json'),
    }
