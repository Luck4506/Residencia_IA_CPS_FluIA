"""Testes de métricas e contrato; não são resultados de qualidade do RAG."""
import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
from mlops import eval_retrieval as evaluation


class EvaluationTest(unittest.TestCase):
    def test_rank_metrics(self):
        result = evaluation.metrics(['x', 'b', 'a'], ['a', 'b'], 3)
        self.assertEqual(1, result['hit_at_k'])
        self.assertAlmostEqual(2 / 3, result['precision_at_k'])
        self.assertEqual(1, result['recall_at_k'])
        self.assertEqual(0.5, result['reciprocal_rank'])
        self.assertEqual(0, evaluation.metrics(['x'], ['a'], 3)['hit_at_k'])

    def test_duplicate_predictions_do_not_inflate_metrics(self):
        self.assertEqual(1 / 3, evaluation.metrics(['a', 'a', 'a'], ['a'], 3)['precision_at_k'])

    def test_negative_cases_are_not_counted_as_success(self):
        class Retriever:
            def recuperar(self, diagnostic):
                return [SimpleNamespace(id='a')]
        cases = [{'id': 'yes', 'query': 'q', 'kind': 'answerable', 'relevant_ids': ['a']},
                 {'id': 'no', 'query': 'q2', 'kind': 'no_evidence', 'relevant_ids': []}]
        result = evaluation.evaluate(Retriever(), cases, 3)
        self.assertEqual(1, result['metrics']['hit_at_k'])
        self.assertEqual(1, result['no_evidence_cases_returning_candidates'])
        self.assertNotIn('metrics', result['cases'][1])

    def test_invalid_labels_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'cases.json'
            path.write_text(json.dumps({'cases': [{'id':'a', 'query':'q',
                'kind':'answerable', 'relevant_ids':['missing']}]}))
            with self.assertRaises(ValueError):
                evaluation.load_cases(path, {'a'})

    def test_cli_requires_explicit_live(self):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
            evaluation.main([])
        self.assertEqual(2, error.exception.code)

    def test_failed_gate_returns_nonzero(self):
        summary = {'metrics': {'hit_at_k': 0}, 'cases': []}
        with patch('gemini_client.GeminiClient'), patch.object(evaluation, 'evaluate', return_value=summary), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(1, evaluation.main(['--live', '--min-hit-rate', '1']))
        self.assertEqual('failed', summary['gate']['status'])
