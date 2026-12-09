"""Caminhos comuns aos modos local e hospedado da RAG da Ação."""

from pathlib import Path


RAG = Path(__file__).resolve().parent
ACAO_LEGADA = RAG.parents[1] / "rag_agente_acao"
FONTES = RAG / "fontes"
CORPUS = FONTES / "Base de Conhecimento - Estratégias Bem-Estar Digital.md"
PACOTE_HOSPEDADO = RAG / "pacote_hospedado"
INDICE_LOCAL = RAG / "base_conhecimento"
INDICE_LEGADO = ACAO_LEGADA / "data" / "base_conhecimento"


def localizar_indice_local() -> Path:
    # Instalações em uso podem ter reconstruído o índice antes da reorganização.
    for pasta in (INDICE_LOCAL, INDICE_LEGADO):
        if (pasta / "chroma.sqlite3").is_file():
            return pasta
    return INDICE_LOCAL
