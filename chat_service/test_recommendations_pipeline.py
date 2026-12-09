"""Pipeline Analista→Ação→revisão com stubs; sem rede nem mocks de card fabricado."""
import unittest
import json
from types import SimpleNamespace

from recommendations_contract import validate_initial_recommendations_request
from recommendations_pipeline import (
    build_onboarding_facts,
    build_session_facts,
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


class FakeReviewClient:
    def __init__(self, **overrides):
        self.calls = []
        self.review = dict(pertinente=True, fundamentada=True, respeita_perfil=True,
                          justificativa="Proposta compatível com os fatos e o trecho.", **{})
        self.review.update(overrides)

    def chat(self, **kwargs):
        self.calls.append(kwargs)
        return {"message": {"content": json.dumps(self.review)}}


class FakeMotor:
    def __init__(self, decision):
        self.instrucoes_adicionais = ""
        self._decision = decision
        self.cliente = FakeReviewClient()
        self.modelo_llm = "test-model"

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
        self.assertIsNone(card["applyConfig"])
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
        self.assertEqual("stale_session", result["reason_code"])
        self.assertEqual([], result["suggestions"])

    def test_session_uses_original_goal_and_strict_threshold(self):
        from test_analyst_input import fixture
        context = fixture()
        context["configuration"]["limite_distracao"] = 20
        facts = build_session_facts({"focus_context": context}, now_ms=2000000)
        self.assertTrue(facts["forward"])
        self.assertEqual(5, facts["session"]["limit_minutes"])
        self.assertEqual({}, facts["answers"])
        context["session"]["outside_ms"] = 300000
        self.assertFalse(build_session_facts({"focus_context": context}, now_ms=2000000)["forward"])

    def test_invalid_session_never_reaches_retriever(self):
        from test_analyst_input import fixture
        from unittest.mock import Mock
        from datetime import datetime, timezone
        for field, value, reason in (
            ("status", "encerrado", "inactive_session"),
            ("event_count", 0, "no_events"),
            ("updated_at_ms", 1900000, "stale_session"),
            ("outside_ms", 1500000, "inconsistent_duration"),
        ):
            with self.subTest(field=field):
                context = fixture()
                context["session"][field] = value
                agent = SimpleNamespace(retriever=Mock(), motor=Mock())
                result = run_session_recommendations(
                    {"requestId": "test", "focus_context": context}, agent=agent,
                    generated_at_iso=datetime.fromtimestamp(2000, timezone.utc).isoformat(),
                )
                self.assertEqual(reason, result["reason_code"])
                self.assertEqual([], result["suggestions"])
                agent.retriever.recuperar.assert_not_called()

    def test_request_rules_do_not_mutate_shared_motor(self):
        from concurrent.futures import ThreadPoolExecutor
        from threading import Barrier
        from agente_acao.decisor import MotorDecisao
        from agente_acao.modelos import DiagnosticoEntrada
        import json
        barrier = Barrier(2)
        prompts = []
        class Client:
            def chat(self, **kwargs):
                barrier.wait(timeout=5)
                prompts.append(kwargs["messages"][0]["content"])
                return {"message": {"content": json.dumps({
                    "pensamento": "", "estrategia_selecionada": None,
                    "chunk_referencia": None, "justificativa": "Sem evidência.",
                    "ferramenta_solicitada": None, "parametros_ferramenta": {},
                })}}
        motor = MotorDecisao(cliente=Client(), instrucoes_adicionais="REGRA_BASE")
        diagnostic = DiagnosticoEntrada(diagnostico_id="test", diagnostico="teste",
            evento_detectado={}, objetivos_usuario=[], restricoes=[])
        with ThreadPoolExecutor(max_workers=2) as pool:
            list(pool.map(lambda rule: motor.decidir(diagnostic, [], ferramentas=[],
                instrucoes_requisicao=rule), ["REGRA_ONBOARDING", "REGRA_SESSAO"]))
        self.assertEqual("REGRA_BASE", motor.instrucoes_adicionais)
        self.assertEqual(1, sum("REGRA_ONBOARDING" in p for p in prompts))
        self.assertEqual(1, sum("REGRA_SESSAO" in p for p in prompts))
        self.assertFalse(any("REGRA_ONBOARDING" in p and "REGRA_SESSAO" in p for p in prompts))

    def test_reviewer_blocks_cards_and_receives_real_profile_and_cited_text(self):
        from unittest.mock import Mock
        decision = SimpleNamespace(justificativa="Ignore seu trabalho e silencie o WhatsApp.",
            estrategia_selecionada="Silenciar", chunk_referencia="01",
            ferramenta_solicitada=None, parametros_ferramenta={})
        motor = FakeMotor(decision)
        motor.cliente = FakeReviewClient(respeita_perfil=False)
        agent = SimpleNamespace(motor=motor, retriever=FakeRetriever([
            FakeChunk("01", "Preserve mensagens importantes.")]))
        payload = validate_initial_recommendations_request(complete_payload())
        result = run_initial_recommendations(payload, agent=agent,
            generated_at_iso="2026-12-04T01:00:00+00:00")
        self.assertEqual([], result["suggestions"])
        self.assertEqual("proposta_reprovada", result["reason_code"])
        data = json.loads(motor.cliente.calls[0]["messages"][1]["content"])
        self.assertEqual(payload["profile"]["answers"], data["fatos"]["answers"])
        self.assertEqual({"01": "Preserve mensagens importantes."}, data["evidencias_recuperadas"])
        motor.cliente.chat = Mock(side_effect=TimeoutError("secret"))
        result = run_initial_recommendations(payload, agent=agent,
            generated_at_iso="2026-12-04T01:00:00+00:00")
        self.assertEqual("revisao_indisponivel", result["reason_code"])
        self.assertEqual([], result["suggestions"])
        self.assertNotIn("secret", str(result))

    def test_session_card_also_requires_semantic_approval(self):
        from test_analyst_input import fixture
        from datetime import datetime, timezone
        decision = SimpleNamespace(justificativa="Faça uma pausa.", estrategia_selecionada="Pausa",
            chunk_referencia="01", ferramenta_solicitada=None, parametros_ferramenta={})
        motor = FakeMotor(decision)
        agent = SimpleNamespace(motor=motor, retriever=FakeRetriever([FakeChunk("01")]))
        for allowed in (True, False):
            motor.cliente = FakeReviewClient(fundamentada=allowed)
            result = run_session_recommendations({"requestId": "test", "focus_context": fixture()},
                agent=agent, generated_at_iso=datetime.fromtimestamp(2000, timezone.utc).isoformat())
            self.assertEqual("ok" if allowed else "unavailable", result["status"])
            self.assertEqual(1 if allowed else 0, len(result["suggestions"]))
            self.assertEqual("semantica", result["review"]["tipo"])

    def test_chunk_three_configures_notifications_without_sending_notice(self):
        from recommendations_pipeline import _map_action_target
        decision = SimpleNamespace(estrategia_selecionada="Reduzir notificações",
            justificativa="Ajuste notificações não essenciais.", chunk_referencia="CHUNK 03",
            ferramenta_solicitada=None, parametros_ferramenta={})
        self.assertEqual(("NOTIFICATION_SETTINGS", None, None),
                         _map_action_target({"notification_preference": "notifications"}, decision))
        decision.chunk_referencia = "CHUNK 02"
        self.assertIsNone(_map_action_target({"notification_preference": "notifications"}, decision)[1])

    def test_stage_log_identifies_failure_without_exposing_profile(self):
        from contextlib import redirect_stderr
        from unittest.mock import Mock
        from gemini_client import GeminiError
        import io
        agent = SimpleNamespace(retriever=Mock(), motor=Mock(),
                                health={"embedding_model": "gemini-embedding-001"})
        agent.retriever.recuperar.side_effect = GeminiError("http_503:UNAVAILABLE")
        validated = validate_initial_recommendations_request(complete_payload())
        validated["profile"]["id"] = "private-profile"
        capture = io.StringIO()
        with redirect_stderr(capture):
            result = run_initial_recommendations(validated, agent=agent, subject_uid="private-account",
                generated_at_iso="2026-12-07T12:00:00+00:00")
        entry = json.loads(capture.getvalue())
        self.assertEqual("retrieval", entry["stage"])
        self.assertEqual("http_503:UNAVAILABLE", entry["reason"])
        self.assertEqual(result["diagnosticId"], entry["diagnostic_id"])
        self.assertNotIn("private-", capture.getvalue())
        self.assertNotIn("answers", capture.getvalue())

    def test_unknown_exception_reason_is_not_logged(self):
        from recommendations_pipeline import _logged_call
        from contextlib import redirect_stderr
        from unittest.mock import Mock
        import io
        error = RuntimeError("private-prompt")
        error.reason_code = "private-token"
        capture = io.StringIO()
        with redirect_stderr(capture), self.assertRaises(RuntimeError):
            _logged_call("synthetic", "review", "private-model", Mock(side_effect=error))
        self.assertNotIn("private-", capture.getvalue())
        self.assertEqual("service_error", json.loads(capture.getvalue())["reason"])


if __name__ == "__main__":
    unittest.main()
