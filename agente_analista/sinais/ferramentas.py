"""Ferramentas de previsão chamadas pelo Analista quando há dados suficientes."""

from pydantic import ValidationError


def prever_com_pielot(entradas):
    dados = entradas.get('pielot')
    if dados is None:
        return {'status': 'sem_dados', 'motivo': 'O monitor não enviou o histórico diário.'}
    if not isinstance(dados, dict):
        return {'status': 'indisponivel', 'motivo': 'O histórico Pielot deve vir em um objeto.'}
    try:
        from agente_analista.sinais.pielot import prever_uso_dia_seguinte

        return prever_uso_dia_seguinte(dados.get('historico'))
    except ValueError as erro:
        return {'status': 'indisponivel', 'motivo': str(erro)}
    except (OSError, ImportError, TypeError, OverflowError):
        return {'status': 'indisponivel', 'motivo': 'Confira o modelo Pielot e as dependências.'}


def prever_sobrecarga(entradas):
    dados = entradas.get('sobrecarga')
    if dados is None:
        return {'status': 'sem_dados', 'motivo': 'O monitor não enviou as 11 medidas da POC.'}
    try:
        from agente_analista.sinais.sobrecarga import classificar_sobrecarga

        return classificar_sobrecarga(dados)
    except ValidationError:
        return {'status': 'indisponivel', 'motivo': 'As 11 medidas precisam estar completas e válidas.'}
    except (OSError, ImportError, ValueError, TypeError, OverflowError):
        return {'status': 'indisponivel', 'motivo': 'Confira o modelo de sobrecarga e as dependências.'}


def consultar_redes(entradas, *, permitidas: tuple[str, ...] = ('pielot', 'sobrecarga')) -> dict:
    if entradas is None:
        entradas = {}
    previsoes = {}
    for rede, prever in (('pielot', prever_com_pielot), ('sobrecarga', prever_sobrecarga)):
        if rede not in permitidas:
            previsoes[rede] = {
                'status': 'nao_autorizada',
                'motivo': 'O uso desse sinal não foi autorizado nesta análise.',
            }
        elif not isinstance(entradas, dict):
            previsoes[rede] = {
                'status': 'indisponivel', 'motivo': 'As entradas das redes devem vir em um objeto.',
            }
        else:
            previsoes[rede] = prever(entradas)
    return previsoes
