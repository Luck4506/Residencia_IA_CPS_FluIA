import math
import unittest
from agente_acao.rag.recuperacao_hospedada import HostedHybridRetriever, HostedRecuperadorAgente, cosine
from agente_acao.modelos import DiagnosticoEntrada


class FakeEmbedder:
    def __init__(self, mapping):
        self.mapping = mapping

    def embed(self, text, *, model=None, task_type=None, output_dimensionality=None):
        for key, vector in self.mapping.items():
            if key in text:
                return vector
        return self.mapping["default"]


class HostedRetrievalTest(unittest.TestCase):
    def test_cosine_and_hybrid_prefers_semantic_match(self):
        self.assertAlmostEqual(1.0, cosine([1.0, 0.0], [1.0, 0.0]))
        self.assertTrue(cosine([1.0, 0.0], [0.9, 0.1]) > cosine([1.0, 0.0], [0.0, 1.0]))

        chunks = [
            {"id": "chunk-001", "texto": "estudo foco redes sociais", "metadados": {},
             "embedding": [1.0, 0.0]},
            {"id": "chunk-002", "texto": "sono hidratacao caminhada", "metadados": {},
             "embedding": [0.0, 1.0]},
        ]
        import json
        from pathlib import Path
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            pack = Path(tmp)
            (pack / "chunks.json").write_text(json.dumps(chunks))
            (pack / "manifest.json").write_text(json.dumps({
                "embedding_model": "text-embedding-004",
                "dimensions": 2,
                "chunks": 2,
                "source_sha256": "abc",
                "retrieval": "gemini-embeddings + BM25 + RRF",
            }))
            retriever = HostedHybridRetriever(
                pack_dir=pack,
                embedder=FakeEmbedder({"estudo": [1.0, 0.0], "default": [0.5, 0.5]}),
                top_k=1,
            )
            hits = retriever.buscar("Quero melhorar meu estudo")
            self.assertEqual("chunk-001", hits[0]["id"])
            agent = HostedRecuperadorAgente(retriever)
            recovered = agent.recuperar(DiagnosticoEntrada(
                diagnostico_id="t1",
                diagnostico="Quero melhorar meu estudo",
                objetivos_usuario=["Estudar"],
            ))
            self.assertEqual("CHUNK 01", recovered[0].id)
            self.assertIn("CHUNK 01", agent.formatar_para_prompt(recovered))
