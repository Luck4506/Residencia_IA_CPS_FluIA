"""Treina uma vez a rede do notebook, sem coletar nem salvar dados pessoais."""

import hashlib

import joblib
import numpy as np
from sklearn.neural_network import MLPClassifier
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler
from threadpoolctl import threadpool_limits

from rede_sobrecarga import COLUNAS, MODELO, rotulo_da_formula


def gerar_amostras():
    # Mesmo esquema, distribuições e semente do bootstrap da POC Rede_neural.
    aleatorio = np.random.RandomState(42)
    amostras = []
    for _ in range(240):
        sono = round(float(np.clip(aleatorio.normal(6.8, 1.3), 3.5, 9.5)), 1)
        divida = round(max(0, 8 - sono + aleatorio.uniform(-0.8, 1.5)), 2)
        estresse = int(aleatorio.choice([1, 2, 3, 4, 5], p=[.12, .23, .30, .22, .13]))
        humor = int(np.clip(6 - estresse + aleatorio.randint(-1, 2), 1, 5))
        distracao = round(float(np.clip(aleatorio.gamma(2.2, 22), 5, 210)), 1)
        total = distracao + round(float(aleatorio.uniform(10, 120)), 1)
        amostras.append(dict(zip(COLUNAS, [
            sono, divida, estresse, humor, distracao, round(distracao / total, 3),
            round(float(np.clip(aleatorio.gamma(2, 4.5), 1.5, 45)), 2),
            round(float(np.clip(aleatorio.normal(5.5, 2.8), .5, 16)), 2),
            round(float(np.clip(aleatorio.exponential(18), 0, 110)), 1),
            round(float(np.clip(aleatorio.normal(45, 25), 3, 180)), 1),
            int(aleatorio.choice([0, 1], p=[.45, .55])),
        ])))
    return amostras


def treinar():
    amostras = gerar_amostras()
    entradas = [[amostra[campo] for campo in COLUNAS] for amostra in amostras]
    classes = [rotulo_da_formula(amostra) for amostra in amostras]
    rede = make_pipeline(
        StandardScaler(),
        MLPClassifier(hidden_layer_sizes=(32, 16), max_iter=2000, alpha=.01,
                      learning_rate_init=.005, random_state=42),
    )
    with threadpool_limits(limits=1):
        rede.fit(entradas, classes)

    MODELO.parent.mkdir(parents=True, exist_ok=True)
    joblib.dump(rede, MODELO)
    MODELO.with_suffix('.sha256').write_text(hashlib.sha256(MODELO.read_bytes()).hexdigest() + '\n')
    print(f'Rede experimental treinada com {len(amostras)} exemplos sintéticos.')


if __name__ == '__main__':
    treinar()
