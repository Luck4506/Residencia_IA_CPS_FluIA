"""Prepara explicitamente os embeddings da base Markdown importada da branch."""
import hashlib
import json
import os
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1] / "rag_agente_acao"


def normalize_markdown(text):
    # Mantém conteúdo e IDs upstream; só retira marcas que o parser de PDF não conhece.
    text = re.sub(r"(?m)^## (CHUNK \d+)\s*$", r"\1", text)
    return re.sub(r"\*\*([^*\n]+:)\*\*", r"\1", text)


def main():
    os.environ["ANONYMIZED_TELEMETRY"] = "False"
    sys.path.insert(0, str(ROOT))
    from util.ingestao import (separar_chunks, extrair_metadados, gerar_embeddings,
                              persistir_chroma, DB_DIR, MODELO_EMBEDDING)
    source = ROOT / "data/raw/Base de Conhecimento - Estratégias Bem-Estar Digital.md"
    text = source.read_text()
    chunks = separar_chunks(normalize_markdown(text))
    for chunk in chunks:
        chunk["metadados"] = extrair_metadados(chunk["texto"])
    # Download é permitido nesta etapa explícita; o servidor opera com cache offline.
    embeddings = gerar_embeddings(chunks)
    collection = persistir_chroma(chunks, embeddings, source.name)
    expected = {chunk["id"] for chunk in chunks}
    stale = set(collection.get()["ids"]) - expected
    if stale:
        collection.delete(ids=sorted(stale))
    manifest = {"source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
                "embedding": MODELO_EMBEDDING, "chunks": len(chunks)}
    (DB_DIR / "manifest.json").write_text(json.dumps(manifest, indent=2))
    print("RAG preparado. Inicie python chat_service/server.py.")


if __name__ == "__main__":
    main()
