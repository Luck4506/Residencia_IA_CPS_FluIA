"""Inferência da MLP de uso diário treinada no protótipo Pielot do FluIA."""

from datetime import date, timedelta
from functools import lru_cache
import hashlib
import math
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
from threadpoolctl import threadpool_limits


MODELO = Path(__file__).with_name('modelos') / 'pielot.joblib'
SHA256 = '7bf798556c73e9f9ac41479a6ba99ef43ad87e0f7770327ac2db559521602209'
TOTAL = 'uso_total_minutos'


@lru_cache(maxsize=1)
def carregar_modelo():
    # Joblib só deve abrir o artefato confiável do projeto. O alerta não escolhe o arquivo.
    if hashlib.sha256(MODELO.read_bytes()).hexdigest() != SHA256:
        raise ValueError('O arquivo Pielot não corresponde ao modelo de referência.')
    pacote = joblib.load(MODELO)
    if pacote['relatorio']['selecionado']['conjunto_entradas'] != 'apenas_total':
        raise ValueError('O modelo Pielot não usa o esquema de total diário.')
    return pacote


class HistoricoInsuficiente(ValueError):
    pass


def ler_historico(historico):
    if not isinstance(historico, list) or len(historico) != 7:
        raise ValueError('Envie sete dias consecutivos, do mais antigo ao mais recente.')

    datas = []
    totais = []
    for item in historico:
        if not isinstance(item, dict) or set(item) != {'data', TOTAL}:
            raise ValueError(f'Cada dia precisa conter data e {TOTAL}.')
        try:
            dia = date.fromisoformat(item['data'])
        except (TypeError, ValueError) as erro:
            raise ValueError('As datas precisam estar em AAAA-MM-DD.') from erro
        if dia.isoformat() != item['data'] or (datas and dia - datas[-1] != timedelta(days=1)):
            raise ValueError('As datas precisam estar em ordem, sem saltos.')
        valor = item[TOTAL]
        if valor is not None and (type(valor) not in (int, float) or not 0 <= valor <= 1440):
            raise ValueError('O total precisa estar entre 0 e 1440 minutos, ou ser nulo.')
        datas.append(dia)
        totais.append(valor)

    if totais[-1] is None or sum(valor is not None for valor in totais) < 5:
        raise HistoricoInsuficiente('A rede precisa de pelo menos cinco dias observados, incluindo o último.')
    if datas[-1] == date.max:
        raise ValueError('A última data precisa permitir prever o dia seguinte.')
    return datas[-1] + timedelta(days=1), totais


def montar_variaveis(totais, dia_previsto):
    # Repete as transformações do treino. Um dia sem coleta não equivale a zero:
    # ele sai das médias e entra como NaN quando o modelo precisa daquele dia.
    validos = [valor for valor in totais if valor is not None]
    recentes = [valor for valor in totais[-3:] if valor is not None]
    angulo = 2 * math.pi * dia_previsto.weekday() / 7
    return {
        f'{TOTAL}_ultimo': np.log1p(totais[-1]),
        f'{TOTAL}_media7': np.log1p(np.mean(validos)),
        f'{TOTAL}_dias_validos': len(validos),
        'total_media3': np.log1p(np.mean(recentes)),
        'total_desvio7': np.log1p(np.std(validos)),
        'total_variacao7': np.log1p(validos[-1]) - np.log1p(validos[0]),
        'total_mesmo_dia_semana': np.log1p(totais[0]) if totais[0] is not None else np.nan,
        'dia_previsto_sin': math.sin(angulo),
        'dia_previsto_cos': math.cos(angulo),
    }


def prever_uso_dia_seguinte(historico):
    dia, totais = ler_historico(historico)
    pacote = carregar_modelo()
    entrada = pd.DataFrame([montar_variaveis(totais, dia)])

    with threadpool_limits(limits=1):
        minutos = float(pacote['modelo'].predict(entrada)[0])

    if not math.isfinite(minutos):
        raise ValueError('A rede retornou uma previsão inválida.')

    return {
        'status': 'estimativa',
        'modelo': 'Pielot · MLPRegressor',
        'data_prevista': dia.isoformat(),
        'previsao_minutos': round(min(1440, max(0, minutos)), 3),
        'baseline_media7_minutos': round(float(np.mean([valor for valor in totais if valor is not None])), 3),
        'mae_baseline_teste_minutos': round(
            pacote['relatorio']['baselines_teste']['media_historica_7_dias']['mae_minutos'], 2,
        ),
        'mae_teste_minutos': round(pacote['relatorio']['mlp_teste']['mae_minutos'], 2),
        'escopo': 'Minutos totais do aparelho entre desbloqueio e tela desligada.',
        'limite': 'A rede não superou a média de sete dias no teste original.',
    }
