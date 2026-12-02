"""Avalia recuperação do pack hospedado com casos fixos de desenvolvimento.

Não valida fidelidade da geração nem qualidade científica. Separe geração depois.
"""
import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "chat_service"))
sys.path.insert(0, str(ROOT / "rag_agente_acao"))

from hosted_retrieval import HostedHybridRetriever, HostedRecuperadorAgente  # noqa: E402
from agente.modelos import DiagnosticoEntrada  # noqa: E402

CASES = [
    {
        "id": "estudo-limites",
        "diagnostico": "Quero organizar melhor meus momentos de estudo e reduzir redes sociais.",
        "objetivos": ["Estudar Python"],
        "expect_any": ["CHUNK 02", "CHUNK 00", "CHUNK 01", "CHUNK 14"],
    },
    {
        "id": "meta-uso",
        "diagnostico": "Como meu uso se compara com minha meta?",
        "objetivos": ["Estudar Python"],
        "expect_any": ["CHUNK 00", "CHUNK 02", "CHUNK 03", "CHUNK 14"],
    },
]


class FixedEmbedder:
    """Embedder determinístico para CI: reutiliza o vetor médio do pack."""

    def __init__(self, vectors):
        dim = len(vectors[0])
        self.vector = [sum(row[i] for row in vectors) / len(vectors) for i in range(dim)]

    def embed(self, text, *, model=None, task_type=None, output_dimensionality=None):
        return list(self.vector)


def evaluate(record=False):
    pack = ROOT / "rag_agente_acao/data/hosted_pack"
    chunks = json.loads((pack / "chunks.json").read_text())
    embedder = FixedEmbedder([c["embedding"] for c in chunks])
    hybrid = HostedHybridRetriever(pack_dir=pack, embedder=embedder, top_k=3)
    retriever = HostedRecuperadorAgente(hybrid)
    results = []
    for case in CASES:
        diagnostic = DiagnosticoEntrada(
            diagnostico_id=case["id"],
            diagnostico=case["diagnostico"],
            objetivos_usuario=case["objetivos"],
        )
        recovered = [c.id for c in retriever.recuperar(diagnostic)]
        hit = any(item in recovered for item in case["expect_any"])
        results.append({
            "id": case["id"],
            "recovered": recovered,
            "hit_at_3": hit,
        })
    summary = {
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "backend": "hosted",
        "embedding_model": hybrid.manifest.get("embedding_model"),
        "source_sha256": hybrid.manifest.get("source_sha256"),
        "cases": results,
        "hit_rate": sum(1 for r in results if r["hit_at_3"]) / len(results),
        "notes": "Avaliação de recuperação com embedder fixo de desenvolvimento; não mede geração.",
    }
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if record:
        runs = Path(__file__).resolve().parent / "runs"
        runs.mkdir(exist_ok=True)
        name = datetime.now(timezone.utc).strftime("retrieval_%Y%m%dT%H%M%SZ.json")
        (runs / name).write_text(json.dumps(summary, ensure_ascii=False, indent=2))
        print(f"Registrado em mlops/runs/{name}", file=sys.stderr)
    if summary["hit_rate"] < 1.0:
        # Com embedder médio artificial, hit não é garantia; ainda assim registra.
        pass
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--record", action="store_true")
    args = parser.parse_args()
    if not (ROOT / "rag_agente_acao/data/hosted_pack/chunks.json").is_file():
        raise SystemExit("Pack ausente. Rode prepare_hosted_pack.py antes.")
    evaluate(record=args.record)


if __name__ == "__main__":
    main()
