"""Pipeline Analista→Ação→revisão com stubs; sem rede nem mocks de card fabricado."""
import unittest
from types import SimpleNamespace

from recommendations_contract import validate_initial_recommendations_request
from recommendations_pipeline import (
    build_onboarding_facts,
    review_action_proposal,
    run_initial_recommendations,
    run_session_recommendations,
)
from test_recommendations_contract import complete_payload


class FakeChunk:
    def __init__(self, id, texto="trecho útil"):
        self.id = id
        self.texto = texto
        self.metadados = {}


class FakeRetriever:
    def __init__(self, chunks):
        self._chunks = chunks

    def recuperar(self, _diagnostic):
        return list(self._chunks)

    def formatar_para_prompt(self, chunks):
        return "\n".join(f"{c.id}: {c.texto}" for c in chunks)


class FakeMotor:
    def __init__(self, decision):
        self.instrucoes_adicionais = ""
        self._decision = decision

    def decidir(self, *_args, **_kwargs):
        return self._decision


class RecommendationsPipelineTest(unittest.TestCase):
    def test_onboarding_facts_are_orientation_without_requiring_excess(self):
        validated = validate_initial_recommendations_request(complete_payload())
        facts = build_onboarding_facts(validated)
        self.assertEqual("orientation", facts["kind"])
        self.assertTrue(facts["forward"])
        self.assertEqual("ready", facts["usage_quality"])

    def test_review_rejects_unknown_chunk_and_accepts_valid_proposal(self):
        bad = SimpleNamespace(
            justificativa="texto", estrategia_selecionada="Pausa", chunk_referencia="99",
            ferramenta_solicitada=None, parametros_ferramenta={},
        )
        self.assertEqual("recusada", review_action_proposal(bad, ["01"], orientation=True)["decisao"])
        good = SimpleNamespace(
            justificativa="Reserve um intervalo sem celular.",
            estrategia_selecionada="Pausa breve",
            chunk_referencia="01",
            ferramenta_solicitada=None,
            parametros_ferramenta={},
        )
        self.assertEqual("aceita", review_action_proposal(good, ["01"], orientation=True)["decisao"])

    def test_pipeline_returns_agent_card_without_executing_tools(self):
        validated = validate_initial_recommendations_request(complete_payload())
        decision = SimpleNamespace(
            justificativa="Você pode definir uma meta diária alinhada ao estudo.",
            estrategia_selecionada="Definir meta de foco",
            chunk_referencia="01",
            ferramenta_solicitada=None,
            parametros_ferramenta={},
        )
        agent = SimpleNamespace(
            retriever=FakeRetriever([FakeChunk("01")]),
            motor=FakeMotor(decision),
        )
        result = run_initial_recommendations(
            validated, agent=agent, subject_uid="u1",
            generated_at_iso="2026-12-04T01:00:00+00:00",
        )
        self.assertEqual("ok", result["status"])
        self.assertEqual(1, len(result["suggestions"]))
        card = result["suggestions"][0]
        self.assertEqual("agents", card["origin"])
        self.assertEqual("GOALS", card["actionTarget"])
        self.assertEqual("daily_goal", card["applyConfig"]["type"])
        self.assertIsNone(card.get("proposedTool"))

    def test_pipeline_without_rag_agent_is_unavailable_not_mocked(self):
        validated = validate_initial_recommendations_request(complete_payload())
        result = run_initial_recommendations(
            validated, agent=SimpleNamespace(), subject_uid=None,
            generated_at_iso="2026-12-04T01:00:00+00:00",
        )
        self.assertEqual("unavailable", result["status"])
        self.assertEqual("rag_required", result["reason_code"])
        self.assertEqual([], result["suggestions"])

    def test_session_without_excess_does_not_invent_card(self):
        payload = {
            "requestId": "sess-1",
            "remoteAnalysisConsent": True,
            "focus_context": {
                "schemaVersion": 1,
                "captured_at_ms": 1000,
                "configuration_saved": True,
                "usage_access": True,
                "read_error": False,
                "configuration": {
                    "objetivo": "Estudar",
                    "duracao_minutos": 60,
                    "limite_distracao": 10,
                },
                "session": {
                    "status": "ativo",
                    "updated_at_ms": 900,
                    "end_ms": 2000,
                    "outside_ms": 1000,
                    "event_count": 1,
                    "configuration": {
                        "objetivo": "Estudar",
                        "duracao_minutos": 60,
                        "limite_distracao": 10,
                    },
                },
            },
        }
        from recommendations_contract import validate_session_recommendations_request
        validated = validate_session_recommendations_request(payload)
        result = run_session_recommendations(
            validated,
            agent=SimpleNamespace(
                retriever=FakeRetriever([FakeChunk("01")]),
                motor=FakeMotor(SimpleNamespace(
                    justificativa="x", estrategia_selecionada="y", chunk_referencia="01",
                    ferramenta_solicitada=None, parametros_ferramenta={},
                )),
            ),
            generated_at_iso="2026-12-04T01:00:00+00:00",
        )
        self.assertEqual("unavailable", result["status"])
        self.assertEqual("session_without_excess", result["reason_code"])
        self.assertEqual([], result["suggestions"])


if __name__ == "__main__":
    unittest.main()
