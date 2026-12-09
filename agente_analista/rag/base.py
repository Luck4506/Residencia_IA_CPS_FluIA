"""Recupera evidências científicas do acervo local do Analista."""

from collections import Counter
from datetime import datetime
from collections.abc import Iterable
from math import log
import os

# Mantém os nomes de consulta também acessíveis por este módulo.
from agente_analista.rag.consultas import (
    CONECTORES_BUSCA, CONSULTAS_EVENTO, EQUIVALENCIAS, EXPRESSOES_COM_TEMA, EXPRESSOES_TEMATICAS,
    INDICIOS_TEMA, PALAVRAS_COMUNS, TERMOS_DE_USO, TERMOS_DIGITAIS, TERMOS_PUBLICOS,
    consulta_para_embeddings, palavras, texto_normalizado, tokens_lexicais,
)
from agente_analista.rag.ingestao import CATALOGO, carregar_base


def classificar_trechos(trechos: list[dict], consulta: set[str], minimo_termos: int) -> list[dict]:
    passagens = [trecho for trecho in trechos if trecho['origem'] == 'trecho_pdf']
    palavras_trechos = [palavras(trecho['texto']) for trecho in passagens]
    frequencias = Counter(termo for termos in palavras_trechos for termo in termos)
    candidatos = []
    for trecho, termos in zip(passagens, palavras_trechos):
        comuns = termos & consulta
        if len(comuns) >= minimo_termos:
            peso = sum(log(1 + len(passagens) / frequencias[termo]) for termo in sorted(comuns))
            candidatos.append((peso, trecho))
    candidatos.sort(key=lambda item: (-item[0], item[1]['id']))

    return um_trecho_por_doi(trecho for _, trecho in candidatos)


def um_trecho_por_doi(trechos: Iterable[dict]) -> list[dict]:
    # Um trecho por artigo dá espaço a resultados diferentes na mesma consulta.
    por_doi = {}
    for trecho in trechos:
        por_doi.setdefault(trecho['doi'], trecho)
    return list(por_doi.values())


def selecionar_recortes(passagens: list[dict], documentos: list[list[str]], termos: set[str],
                        ordem: list[int]) -> list[dict]:
    # A fusão define a ordem dos artigos. Dentro de um DOI, um recorte com mais
    # termos da consulta pode substituir seu representante se cobrir a maioria.
    cobertura = [len(termos.intersection(documento)) for documento in documentos]
    minimo_literal = max(3, len(termos) // 2 + 1)
    melhores = {}
    for posicao in ordem:
        doi = passagens[posicao]['doi']
        anterior = melhores.setdefault(doi, posicao)
        if cobertura[posicao] >= minimo_literal and cobertura[posicao] > cobertura[anterior]:
            melhores[doi] = posicao
    return [passagens[posicao] for posicao in melhores.values()]


def recuperar_passagens(trechos: list[dict], consulta: str, termos: set[str], minimo_termos: int,
                        tema: str | None) -> tuple[list[dict], str]:
    temas, consulta_tecnica = consulta_para_embeddings(consulta, tema)
    passagens = sorted(
        (trecho for trecho in trechos
         if trecho['origem'] == 'trecho_pdf' and temas.intersection(trecho['temas'])),
        key=lambda trecho: trecho['id'],
    )
    if not passagens:
        return [], 'sem_escopo'

    # As dependências vetoriais só são carregadas quando há consulta técnica e recortes elegíveis.
    from agente_analista.rag.busca_hibrida import (
        BuscaHibridaIndisponivel, fundir_rankings, ranking_bm25, ranking_semantico,
    )

    recortes = tuple(trecho['texto'] for trecho in passagens)
    try:
        ordem_vetorial = ranking_semantico(recortes, consulta_tecnica)
    except BuscaHibridaIndisponivel:
        return classificar_trechos(trechos, termos, minimo_termos), 'lexical_fallback'

    documentos = [tokens_lexicais(texto) for texto in recortes]
    ordem_bm25 = ranking_bm25(documentos, termos, minimo_termos)
    ordem = fundir_rankings(ordem_bm25, ordem_vetorial)
    return selecionar_recortes(passagens, documentos, termos, ordem), 'hibrida'


def prefixo_cientifico(trecho: dict) -> str:
    return 'No modelo, ' if trecho.get('natureza') == 'modelo_conceitual' else 'Na pesquisa, '


def _referencias_pertinentes(trechos: list[dict], termos: set[str]) -> list[dict]:
    # Cada referência exige que todos os termos de pelo menos um grupo curado estejam na consulta.
    return [
        {campo: valor for campo, valor in trecho.items() if campo != 'consultas'}
        for trecho in trechos
        if any(grupo and grupo <= termos for grupo in map(palavras, trecho.get('consultas', ())))
    ]


def recuperar(consulta: str, limite: int, minimo_termos: int, tema: str | None,
              *, modo: str | None = None) -> dict:
    minimo_termos = max(1, minimo_termos)
    termos = palavras(consulta)
    if not termos or limite < 1:
        return {'simulado': False, 'status': 'sem_trechos', 'trechos': [], 'estrategia_busca': 'nao_executada'}
    try:
        trechos, falhas = carregar_base(CATALOGO, tema)
    except (OSError, ValueError):
        return {'simulado': False, 'status': 'base_indisponivel', 'trechos': [], 'estrategia_busca': 'nao_executada'}

    referencias = _referencias_pertinentes(trechos, termos)
    principais = [ref for ref in referencias if ref['papel'] == 'principal']
    complementares = [ref for ref in referencias if ref['papel'] == 'complementar']
    modo = modo or os.environ.get('FLUIA_BUSCA_ANALISTA') or 'hibrida'
    if modo == 'hibrida':
        passagens, estrategia = recuperar_passagens(trechos, consulta, termos, minimo_termos, tema)
    else:
        passagens = classificar_trechos(trechos, termos, minimo_termos)
        estrategia = 'lexical'
    resultados = (principais + passagens + complementares)[:limite]
    # As etiquetas de tema são usadas na seleção e o formato das citações permanece o mesmo.
    resultados = [{campo: valor for campo, valor in trecho.items() if campo != 'temas'} for trecho in resultados]
    if resultados:
        status = 'recuperado_parcial' if falhas else 'recuperado'
    else:
        status = 'base_indisponivel' if falhas else 'sem_trechos'
    return {'simulado': False, 'status': status, 'trechos': resultados, 'estrategia_busca': estrategia}


def buscar_evidencias(consulta: str, limite: int = 3, minimo_termos: int = 2,
                      *, tema: str | None = None, modo: str | None = None) -> list[dict]:
    return recuperar(consulta, limite, minimo_termos, tema, modo=modo)['trechos']


def contexto_cientifico(
    evento: dict, script_origem: str | None = None, *, modo: str | None = None, horario_alerta: str | None = None,
) -> dict:
    # Só sinais com escopo definido formam consultas. O horário avulso não informa sono.
    tipo = evento.get('tipo') or ('interrupcoes_estudo' if script_origem == 'monitor_foco' else '')
    tema, consulta = CONSULTAS_EVENTO.get(tipo, (None, ''))
    if tipo == 'resumo_uso_janela' and horario_alerta and datetime.fromisoformat(horario_alerta).hour < 5:
        tema = 'sono'
        consulta = 'smartphone phone usage night bedtime sleep latency association screen time'
    return recuperar(consulta, limite=3, minimo_termos=2, tema=tema, modo=modo)
