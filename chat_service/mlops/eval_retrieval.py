"""Avaliação de desenvolvimento do retrieval real; não mede geração ou eficácia clínica."""
import argparse
import hashlib
import json
import os
import platform
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'chat_service'))
sys.path.insert(0, str(ROOT / 'rag_agente_acao'))
from hosted_retrieval import HostedHybridRetriever, HostedRecuperadorAgente
from agente.modelos import DiagnosticoEntrada

CASES_PATH = Path(__file__).with_name('retrieval_cases.json')


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def metrics(recovered, relevant, k):
    """Rótulos são candidatos relevantes, não validação científica das fontes."""
    ranked = list(dict.fromkeys(recovered[:k]))
    hits = set(ranked) & set(relevant)
    return {'hit_at_k': int(bool(hits)), 'precision_at_k': len(hits) / k,
            'recall_at_k': len(hits) / len(relevant),
            'reciprocal_rank': next((1 / i for i, item in enumerate(ranked, 1)
                                     if item in relevant), 0.0)}


def evaluate(retriever, cases, k):
    """Dependência injetada permite testar métricas sem consumir API."""
    results = []
    for case in cases:
        diagnostic = DiagnosticoEntrada(diagnostico_id=case['id'],
            diagnostico=case['query'], objetivos_usuario=case.get('goals', []))
        recovered = [c.id for c in retriever.recuperar(diagnostic)]
        relevant = case['relevant_ids']
        result = {'id': case['id'], 'kind': case['kind'], 'recovered': recovered,
                  'relevant_ids': relevant}
        if relevant:
            result['metrics'] = metrics(recovered, relevant, k)
        else:
            # RRF atual sempre retorna candidatos: isso NÃO significa haver evidência.
            result['returned_candidates_without_evidence'] = bool(recovered)
        results.append(result)
    positive = [r['metrics'] for r in results if 'metrics' in r]
    negative = [r for r in results if 'metrics' not in r]
    return {'cases': results,
            'metrics': {key: sum(r[key] for r in positive) / len(positive)
                        for key in positive[0]} if positive else {},
            'no_evidence_cases': len(negative),
            'no_evidence_cases_returning_candidates': sum(
                r['returned_candidates_without_evidence'] for r in negative)}


def load_cases(path, known_ids):
    dataset = json.loads(Path(path).read_text())
    cases = dataset['cases']
    seen = set()
    if not cases:
        raise ValueError('Conjunto vazio')
    for case in cases:
        if case['id'] in seen or not case['query'].strip():
            raise ValueError('Caso duplicado ou pergunta vazia')
        seen.add(case['id'])
        if not set(case['relevant_ids']) <= known_ids:
            raise ValueError('Rótulo referencia chunk inexistente')
        if case['kind'] not in ('answerable', 'no_evidence'):
            raise ValueError('Tipo de caso inválido')
        if bool(case['relevant_ids']) != (case['kind'] == 'answerable'):
            raise ValueError('Rótulos inconsistentes com o tipo')
    return dataset


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--live', action='store_true', help='Autoriza embeddings reais no Google para casos sintéticos')
    parser.add_argument('--env-file', type=Path, help='Arquivo local opcional; nunca é registrado')
    parser.add_argument('--cases', type=Path, default=CASES_PATH)
    parser.add_argument('--record', action='store_true')
    parser.add_argument('--min-hit-rate', type=float, help='Gate técnico opcional; não aprova cientificamente o modelo')
    args = parser.parse_args(argv)
    if not args.live:
        parser.error('Use --live para avaliação real; testes offline são unittest, não métricas reais.')
    if args.min_hit_rate is not None and not 0 <= args.min_hit_rate <= 1:
        parser.error('--min-hit-rate deve estar entre 0 e 1')
    if args.env_file:
        if not args.env_file.is_file():
            parser.error('Arquivo de ambiente ausente')
        # Ler somente a chave necessária, sem importar o pipeline de ingestão/Torch.
        for line in args.env_file.read_text().splitlines():
            key, separator, value = line.strip().partition('=')
            if separator and key.strip() == 'GEMINI_API_KEY':
                os.environ.setdefault('GEMINI_API_KEY', value.strip().strip("\"'"))
    from gemini_client import GeminiClient, GeminiError
    pack = ROOT / 'rag_agente_acao/data/hosted_pack'
    try:
        hybrid = HostedHybridRetriever(pack_dir=pack, embedder=GeminiClient(), top_k=3)
        retriever = HostedRecuperadorAgente(hybrid)
        dataset = load_cases(args.cases, {retriever._padronizar_id_chunk(x) for x in hybrid.ids})
        source = ROOT / 'rag_agente_acao/data/raw/Base de Conhecimento - Estratégias Bem-Estar Digital.md'
        if digest(source) != hybrid.manifest['source_sha256']:
            raise ValueError('Corpus mudou; regenerar pack antes de avaliar')
        summary = evaluate(retriever, dataset['cases'], hybrid.top_k)
    except GeminiError as error:
        print('Avaliação não concluída: ' + error.reason_code, file=sys.stderr)
        return 2
    except (ValueError, OSError, KeyError):
        print('Avaliação não concluída: confira chave, pack, corpus e casos.', file=sys.stderr)
        return 2
    git = subprocess.run(['git', 'rev-parse', 'HEAD'], cwd=ROOT, capture_output=True, text=True)
    dirty = subprocess.run(['git', 'status', '--porcelain'], cwd=ROOT, capture_output=True, text=True)
    summary.update(timestamp=datetime.now(timezone.utc).isoformat(), mode='live',
        split=dataset['split'], label_review=dataset['label_review'],
        commit=git.stdout.strip(), working_tree_dirty=bool(dirty.stdout.strip()),
        python=platform.python_version(), embedding_model=hybrid.embedding_model,
        dimensions=hybrid.dimensions, top_k=hybrid.top_k, rrf_constant=60,
        source_sha256=hybrid.manifest['source_sha256'], pack_sha256=digest(pack / 'chunks.json'),
        cases_sha256=digest(args.cases), evaluator_sha256=digest(__file__),
        retriever_sha256=digest(ROOT / 'chat_service/hosted_retrieval.py'),
        requirements_sha256=digest(ROOT / 'chat_service/requirements-hosted.txt'),
        scientific_approval=False,
        limitations=['Casos de desenvolvimento; rótulos provisórios precisam de revisão humana.',
                     'Não mede geração, fidelidade, segurança de resposta ou eficácia clínica.',
                     'Candidatos em casos sem evidência não comprovam resposta incorreta; geração não executada.'])
    passed = args.min_hit_rate is None or summary['metrics'].get('hit_at_k', 0) >= args.min_hit_rate
    summary['gate'] = {'min_hit_rate': args.min_hit_rate,
                       'status': ('passed' if passed else 'failed') if args.min_hit_rate is not None else 'not_configured'}
    rendered = json.dumps(summary, ensure_ascii=False, indent=2)
    print(rendered)
    if args.record:
        runs = Path(__file__).with_name('runs')
        runs.mkdir(exist_ok=True)
        target = runs / datetime.now(timezone.utc).strftime('retrieval_%Y%m%dT%H%M%S%fZ.json')
        target.write_text(rendered + '\n')
        print(f'Registrado: {target}', file=sys.stderr)
    return 0 if passed else 1


if __name__ == '__main__':
    raise SystemExit(main())
