"""Ordenação BM25 e vetorial em memória para os recortes do Analista."""

from __future__ import annotations

from collections import Counter
from functools import lru_cache
from math import log1p
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from numpy import ndarray


MODELO_EMBEDDING = 'sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2'
SIMILARIDADE_MINIMA = 0.35
K1_BM25 = 1.5
B_BM25 = 0.75
CONSTANTE_RRF = 60


class BuscaHibridaIndisponivel(RuntimeError):
    """O modelo local ou seu índice não pôde ser usado nesta consulta."""


def ranking_bm25(documentos: list[list[str]], consulta: set[str], minimo_termos: int) -> list[int]:
    if not documentos:
        return []
    total_documentos = len(documentos)
    contagens = [Counter(documento) for documento in documentos]
    frequencia_documental = Counter(termo for contagem in contagens for termo in contagem)
    tamanho_medio = sum(map(len, documentos)) / total_documentos
    if not tamanho_medio:
        return []

    pontuados = []
    for posicao, (documento, contagem) in enumerate(zip(documentos, contagens)):
        comuns = consulta & contagem.keys()
        if len(comuns) < minimo_termos:
            continue
        ajuste_tamanho = K1_BM25 * (1 - B_BM25 + B_BM25 * len(documento) / tamanho_medio)
        pesos_dos_termos = []
        for termo in sorted(comuns):
            # A forma log1p mantém o peso positivo mesmo em um corpus pequeno.
            documentos_com_termo = frequencia_documental[termo]
            idf = log1p((total_documentos - documentos_com_termo + 0.5) / (documentos_com_termo + 0.5))
            ocorrencias = contagem[termo]
            peso = idf * ((K1_BM25 + 1) * ocorrencias) / (ocorrencias + ajuste_tamanho)
            pesos_dos_termos.append(peso)
        pontuados.append((sum(pesos_dos_termos), posicao))
    return [posicao for _, posicao in sorted(pontuados, key=lambda item: (-item[0], item[1]))]


def fundir_rankings(*rankings: list[int]) -> list[int]:
    """Combina posições dos rankings com RRF, usando a constante 60."""
    pontos = Counter()
    for ranking in rankings:
        for posicao, item in enumerate(ranking, start=1):
            pontos[item] += 1 / (CONSTANTE_RRF + posicao)
    return sorted(pontos, key=lambda item: (-pontos[item], item))


@lru_cache(maxsize=1)
def modelo_local():
    from huggingface_hub import snapshot_download
    from sentence_transformers import SentenceTransformer

    # Resolve a edição no disco e fornece somente esse caminho à biblioteca.
    snapshot = snapshot_download(MODELO_EMBEDDING, local_files_only=True)
    return SentenceTransformer(snapshot, local_files_only=True, trust_remote_code=False, device='cpu')


def codificar(textos: list[str]) -> ndarray:
    import numpy as np

    vetores = np.asarray(modelo_local().encode(
        textos, normalize_embeddings=True, show_progress_bar=False,
    ))
    if vetores.ndim != 2 or len(vetores) != len(textos) or not vetores.shape[1]:
        raise ValueError('O modelo devolveu vetores com dimensões inválidas.')
    if not np.isfinite(vetores).all() or not np.allclose(np.linalg.norm(vetores, axis=1), 1, atol=1e-3):
        raise ValueError('O modelo devolveu vetores sem normalização válida.')
    return vetores


@lru_cache(maxsize=12)
def vetores_do_acervo(recortes: tuple[str, ...]) -> ndarray:
    # A base revalida os PDFs antes da busca. O cache acompanha os textos efetivamente disponíveis.
    return codificar(list(recortes))


def ranking_semantico(recortes: tuple[str, ...], consulta_tecnica: str) -> list[int]:
    try:
        acervo = vetores_do_acervo(recortes)
        consulta = codificar([consulta_tecnica])[0]
        similaridades = acervo @ consulta
    except Exception as erro:
        # Dependências opcionais, pesos ausentes ou vetores inválidos têm a mesma saída lexical.
        raise BuscaHibridaIndisponivel('Embeddings locais indisponíveis.') from erro

    return sorted(
        (posicao for posicao, valor in enumerate(similaridades) if valor >= SIMILARIDADE_MINIMA),
        key=lambda posicao: (-similaridades[posicao], posicao),
    )
