"""Ferramenta experimental baseada na POC da branch Rede_neural do FluIA."""

from functools import lru_cache
import hashlib
from math import isfinite
from pathlib import Path
from typing import Annotated

import joblib
from pydantic import BaseModel, ConfigDict, Field
from threadpoolctl import threadpool_limits


MODELO = Path(__file__).with_name('modelos') / 'sobrecarga.joblib'


class MedidasSobrecarga(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True, allow_inf_nan=False)

    sono_horas: float = Field(ge=0, le=24)
    divida_sono_3d: float = Field(ge=0, le=24)
    estresse: int = Field(ge=1, le=5)
    humor: int = Field(ge=1, le=5)
    tempo_distracao_min: float = Field(ge=0, le=1440)
    ratio_distracao: float = Field(ge=0, le=1)
    media_sessao_min: float = Field(ge=0, le=1440)
    taxa_fragmentacao_h: float = Field(ge=0)
    uso_noturno_min: float = Field(ge=0, le=1440)
    maior_pausa_min: float = Field(ge=0, le=1440)
    janela_foco_ativa: Annotated[int, Field(ge=0, le=1)]


COLUNAS = list(MedidasSobrecarga.model_fields)


def rotulo_da_formula(f):
    # Os pesos e os limiares vieram da POC, não de uma escala clínica.
    pontos = 20 if f['sono_horas'] < 6 else 10 if f['sono_horas'] < 7 else 0
    pontos += min(f['divida_sono_3d'] * 2.5, 10)
    pontos += (f['estresse'] - 1) * 5
    if f['humor'] <= 2:
        pontos += 5

    pontos += min(f['tempo_distracao_min'] / 6, 15)
    pontos += f['ratio_distracao'] * 10
    pontos += min(f['taxa_fragmentacao_h'] * 1.2, 8)
    pontos += min(f['uso_noturno_min'] / 5, 7)
    if f['janela_foco_ativa'] == 1 and f['tempo_distracao_min'] > 15:
        pontos += 5

    if pontos >= 58:
        return 'Alto'
    if pontos <= 30:
        return 'Baixo'
    return 'Moderado'


@lru_cache(maxsize=1)
def carregar_modelo():
    digest = MODELO.with_suffix('.sha256').read_text().strip()
    if hashlib.sha256(MODELO.read_bytes()).hexdigest() != digest:
        raise ValueError('O artefato de sobrecarga não corresponde ao hash do projeto.')
    return joblib.load(MODELO)


def classificar_sobrecarga(dados):
    medidas = MedidasSobrecarga.model_validate(dados).model_dump()
    linha = [[medidas[campo] for campo in COLUNAS]]

    modelo = carregar_modelo()
    with threadpool_limits(limits=1):
        probabilidades = modelo.predict_proba(linha)[0]
    if not all(map(isfinite, probabilidades)):
        raise ValueError('A rede de sobrecarga retornou valores não finitos.')
    classe = str(modelo.classes_[probabilidades.argmax()])

    return {
        'status': 'estimativa',
        'modelo': 'Sobrecarga digital · MLPClassifier',
        'classe_heuristica': classe,
        'limite': 'Reproduz rótulos de uma fórmula em dados sintéticos; não mede dano ou risco clínico.',
    }
