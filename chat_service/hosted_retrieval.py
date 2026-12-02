"""Recuperação híbrida hospedada sem Torch/Chroma no runtime.

Documentos vêm de um pack preparado (embeddings Gemini + textos).
A consulta é embutida no Railway via Gemini; BM25 + RRF ficam locais.
"""
import json
import math
import re
import sys
from pathlib import Path

from rank_bm25 import BM25Okapi

ROOT = Path(__file__).resolve().parents[1] / "rag_agente_acao"
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))
from agente.modelos import ChunkRecuperado, DiagnosticoEntrada

PACK_DIR = ROOT / "data" / "hosted_pack"
TOKEN_RE = re.compile(r"\w+", re.UNICODE)


def tokenize(text):
    return TOKEN_RE.findall((text or "").lower())


def cosine(a, b):
    if len(a) != len(b) or not a:
        raise ValueError("Dimensão de embedding incompatível.")
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    if na == 0 or nb == 0:
        return 0.0
    return dot / (na * nb)


class HostedHybridRetriever:
    def __init__(self, pack_dir=None, embedder=None, embedding_model=None, top_k=3):
        self.pack_dir = Path(pack_dir or PACK_DIR)
        self.embedder = embedder
        self.embedding_model = embedding_model
        self.top_k = top_k
        manifest_path = self.pack_dir / "manifest.json"
        chunks_path = self.pack_dir / "chunks.json"
        if not manifest_path.is_file() or not chunks_path.is_file():
            raise RuntimeError(
                "Pack RAG hospedado ausente. Execute python chat_service/prepare_hosted_pack.py"
            )
        self.manifest = json.loads(manifest_path.read_text())
        self.chunks = json.loads(chunks_path.read_text())
        if not isinstance(self.chunks, list) or not self.chunks:
            raise RuntimeError("Pack RAG hospedado vazio.")
        self.ids = [c["id"] for c in self.chunks]
        self.documentos = [c["texto"] for c in self.chunks]
        self.metadados = [c.get("metadados") or {} for c in self.chunks]
        self.embeddings = [c["embedding"] for c in self.chunks]
        dim = self.manifest.get("dimensions")
        if not all(isinstance(e, list) and e and (dim is None or len(e) == dim) for e in self.embeddings):
            raise RuntimeError("Embeddings do pack inconsistentes.")
        if self.embedding_model is None:
            self.embedding_model = self.manifest.get("embedding_model", "gemini-embedding-001")
        self.dimensions = int(self.manifest.get("dimensions") or len(self.embeddings[0]))
        self.bm25 = BM25Okapi([tokenize(doc) for doc in self.documentos])

    def _embed_query(self, text):
        if self.embedder is None:
            raise RuntimeError("Embedder Gemini não configurado para recuperação hospedada.")
        return self.embedder.embed(
            text,
            model=self.embedding_model,
            task_type="RETRIEVAL_QUERY",
            output_dimensionality=self.dimensions,
        )

    def buscar(self, pergunta, top_k=None):
        if not pergunta or not pergunta.strip():
            raise ValueError("A pergunta não pode estar vazia.")
        k = top_k or self.top_k
        total = len(self.ids)
        if total == 0:
            return []
        quantidade = min(k * 2, total)
        query_vec = self._embed_query(pergunta)
        scored = sorted(
            ((cosine(query_vec, emb), idx) for idx, emb in enumerate(self.embeddings)),
            reverse=True,
        )[:quantidade]
        semanticos = [{"id": self.ids[idx]} for _, idx in scored]

        tokens = tokenize(pergunta)
        if not tokens:
            bm25_hits = []
        else:
            scores = self.bm25.get_scores(tokens)
            order = sorted(range(total), key=lambda i: scores[i], reverse=True)[:quantidade]
            bm25_hits = [{"id": self.ids[i]} for i in order]

        ranking = {}
        for posicao, chunk in enumerate(semanticos, start=1):
            ranking[chunk["id"]] = ranking.get(chunk["id"], 0) + 1 / (60 + posicao)
        for posicao, chunk in enumerate(bm25_hits, start=1):
            ranking[chunk["id"]] = ranking.get(chunk["id"], 0) + 1 / (60 + posicao)
        melhores = sorted(ranking.items(), key=lambda item: item[1], reverse=True)[:k]
        by_id = {cid: i for i, cid in enumerate(self.ids)}
        return [
            {
                "id": cid,
                "texto": self.documentos[by_id[cid]],
                "metadados": self.metadados[by_id[cid]],
                "score_hibrido": score,
            }
            for cid, score in melhores
        ]


class HostedRecuperadorAgente:
    """Mesmo contrato de RecuperadorAgente, sem Torch/Chroma."""

    def __init__(self, retriever):
        self.retriever = retriever
        self.top_k = retriever.top_k

    def construir_consulta(self, diagnostico: DiagnosticoEntrada) -> str:
        partes = [diagnostico.diagnostico.strip()]
        if diagnostico.objetivos_usuario:
            partes.append(" ".join(diagnostico.objetivos_usuario).strip())
        app = diagnostico.evento_detectado.get("aplicativo")
        if app and app.lower() not in partes[0].lower():
            partes.append(f"Aplicativo: {app}")
        return " ".join(partes)

    def _padronizar_id_chunk(self, raw_id: str) -> str:
        if raw_id.lower().startswith("chunk-"):
            try:
                num = int(raw_id.split("-")[1])
                return f"CHUNK {num:02d}"
            except (IndexError, ValueError):
                pass
        return raw_id.upper()

    def recuperar(self, diagnostico: DiagnosticoEntrada):
        consulta = self.construir_consulta(diagnostico)
        resultados = self.retriever.buscar(consulta, top_k=self.top_k)
        return [
            ChunkRecuperado(
                id=self._padronizar_id_chunk(item["id"]),
                texto=item["texto"],
                metadados=item.get("metadados", {}),
                score_hibrido=item.get("score_hibrido", 0.0),
            )
            for item in resultados
        ]

    def formatar_para_prompt(self, chunks):
        if not chunks:
            return "Nenhum conhecimento relevante recuperado da base."
        blocos = []
        for chunk in chunks:
            texto_limpo = re.sub(
                r"(?i)\*?\*?FONTE E LOCALIZAÇÃO\*?\*?:.*$",
                "",
                chunk.texto,
                flags=re.DOTALL,
            ).strip()
            blocos.append(
                f"--- {chunk.id} (Relevância RRF: {chunk.score_hibrido:.4f}) ---\n{texto_limpo}"
            )
        return "\n\n".join(blocos)
