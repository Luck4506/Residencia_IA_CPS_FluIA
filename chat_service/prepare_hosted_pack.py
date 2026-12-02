"""Gera o pack RAG hospedado (textos + embeddings Gemini), sem Torch no runtime.

Uso (com GEMINI_API_KEY no ambiente ou .env local, nunca commitado):
  python chat_service/prepare_hosted_pack.py
"""
import hashlib
import json
import os
import re
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "chat_service"))
sys.path.insert(0, str(ROOT / "rag_agente_acao"))

from util.ingestao import extrair_metadados, separar_chunks  # noqa: E402


def normalize_markdown(text):
    text = re.sub(r"(?m)^## (CHUNK \d+)\s*$", r"\1", text)
    return re.sub(r"\*\*([^*\n]+:)\*\*", r"\1", text)


def load_dotenv(path):
    if not path.is_file():
        return
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, _, value = line.partition("=")
        key = key.strip()
        value = value.strip().strip("'").strip('"')
        if key and key not in os.environ:
            os.environ[key] = value


def main():
    load_dotenv(ROOT / ".env")
    from gemini_client import GeminiClient

    source = ROOT / "rag_agente_acao/data/raw/Base de Conhecimento - Estratégias Bem-Estar Digital.md"
    pack_dir = ROOT / "rag_agente_acao/data/hosted_pack"
    model = os.environ.get("FLUIA_EMBEDDING_MODEL", "gemini-embedding-001").strip()
    text = source.read_text()
    chunks = separar_chunks(normalize_markdown(text))
    client = GeminiClient()
    packed = []
    for chunk in chunks:
        metadados = extrair_metadados(chunk["texto"])
        # Pausa curta para reduzir risco de rate limit na preparação pontual.
        embedding = client.embed(
            chunk["texto"][:12000],
            model=model,
            task_type="RETRIEVAL_DOCUMENT",
            output_dimensionality=768,
        )
        packed.append({
            "id": chunk["id"],
            "texto": chunk["texto"],
            "metadados": metadados,
            "embedding": embedding,
        })
        time.sleep(0.15)
    if not packed:
        raise SystemExit("Nenhum chunk gerado.")
    pack_dir.mkdir(parents=True, exist_ok=True)
    manifest = {
        "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
        "embedding_model": model,
        "embedding_provider": "gemini",
        "dimensions": len(packed[0]["embedding"]),
        "chunks": len(packed),
        "retrieval": "gemini-embeddings + BM25 + RRF",
    }
    (pack_dir / "chunks.json").write_text(json.dumps(packed, ensure_ascii=False))
    (pack_dir / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False))
    print(f"Pack hospedado pronto: {manifest['chunks']} chunks, dim={manifest['dimensions']}.")


if __name__ == "__main__":
    main()
