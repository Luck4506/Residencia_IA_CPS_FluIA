"""Contrato de recomendações iniciais: validação e envelope base."""
import json
import unittest
from types import SimpleNamespace

from recommendations_contract import (
    PROFILE_OPTIONS,
    build_initial_recommendations_response,
    validate_initial_recommendations_request,
)
from server import Agent, handler_for


def complete_payload(**overrides):
    answers = {key: next(iter(options)) for key, options in PROFILE_OPTIONS.items()}
    body = {
        "requestId": "req-1",
        "remoteAnalysisConsent": True,
        "profile": {
            "id": "profile-1",
            "schemaVersion": 1,
            "questionnaireVersion": 1,
            "completed": True,
            "answers": answers,
        },
        "usageSnapshot": {
            "id": "snap-1",
            "status": "READY",
            "zoneId": "America/Sao_Paulo",
            "requestedStart": "2026-11-26T03:00:00Z",
            "requestedEnd": "2026-12-04T01:00:00Z",
            "collectedAt": "2026-12-04T01:00:00Z",
            "summary": {
                "apps": [
                    {"packageName": "com.example.app", "appName": "Exemplo", "foregroundTimeMs": 60000},
                ],
            },
        },
    }
    body.update(overrides)
    return body


class RecommendationsContractTest(unittest.TestCase):
    def test_v2_keeps_all_choices_in_analyst_facts(self):
        from recommendations_pipeline import build_onboarding_facts, ANSWER_LABELS
        body = complete_payload()
        profile = body["profile"]
        profile.update(schemaVersion=2, questionnaireVersion=2)
        profile["answers"] = {key: [value] for key, value in profile["answers"].items()}
        profile["answers"]["essential_use"] = ["study", "care"]
        profile["answers"]["priority"] = ["study", "night"]
        validated = validate_initial_recommendations_request(body)
        facts = build_onboarding_facts(validated)
        for option in ("study", "care"):
            self.assertIn(ANSWER_LABELS["essential_use"][option], facts["constraints"])
        for option in ("study", "night"):
            self.assertIn(ANSWER_LABELS["priority"][option], facts["objectives"])
        self.assertEqual(2, validated["profile"]["schemaVersion"])

    def test_v2_rejects_invalid_or_conflicting_choices(self):
        for key, values in [("priority", []), ("priority", ["study", "study"]),
                            ("priority", ["invalid"]), ("priority", "study"),
                            ("essential_use", ["care", "none"]),
                            ("notification_preference", ["cards", "notifications"]),
                            ("impulse_frequency", ["often", "rarely"])]:
            with self.subTest(key=key, values=values):
                body = complete_payload()
                body["profile"].update(schemaVersion=2, questionnaireVersion=2)
                body["profile"]["answers"] = {k: [v] for k, v in body["profile"]["answers"].items()}
                body["profile"]["answers"][key] = values
                with self.assertRaises(ValueError):
                    validate_initial_recommendations_request(body)

    def test_accepts_complete_profile_and_usage_summary(self):
        validated = validate_initial_recommendations_request(complete_payload())
        self.assertEqual("req-1", validated["requestId"])
        self.assertEqual(len(PROFILE_OPTIONS), len(validated["profile"]["answers"]))
        self.assertEqual("READY", validated["usageSnapshot"]["status"])

    def test_rejects_identity_spoofing_and_missing_consent(self):
        with self.assertRaises(ValueError):
            validate_initial_recommendations_request(complete_payload(uid="attacker"))
        with self.assertRaises(ValueError):
            validate_initial_recommendations_request(complete_payload(remoteAnalysisConsent=False))

    def test_base_envelope_has_no_fabricated_suggestions(self):
        validated = validate_initial_recommendations_request(complete_payload())
        response = build_initial_recommendations_response(
            validated, subject_uid="user-a", generated_at_iso="2026-12-04T01:00:00+00:00",
        )
        self.assertEqual("unavailable", response["status"])
        self.assertEqual([], response["suggestions"])
        self.assertTrue(response["subjectPresent"])

    def test_http_route_runs_pipeline_with_injected_rag_agent(self):
        class MemorySocket:
            def __init__(self, request):
                import io
                self.input = io.BytesIO(request)
                self.output = bytearray()
            def makefile(self, *_):
                return self.input
            def sendall(self, data):
                self.output.extend(data)
            def settimeout(self, _):
                pass

        class Chunk:
            def __init__(self):
                self.id = "01"
                self.texto = "estratégia"
                self.metadados = {}

        class Retriever:
            def recuperar(self, _):
                return [Chunk()]
            def formatar_para_prompt(self, chunks):
                return "01"

        from test_recommendations_pipeline import FakeReviewClient

        class Motor:
            cliente = FakeReviewClient()
            modelo_llm = "test-model"
            instrucoes_adicionais = ""
            def decidir(self, *_a, **_k):
                return SimpleNamespace(
                    justificativa="Defina uma meta diária para estudar.",
                    estrategia_selecionada="Meta diária",
                    chunk_referencia="01",
                    ferramenta_solicitada=None,
                    parametros_ferramenta={},
                )

        data = json.dumps(complete_payload()).encode()
        request = (
            b"POST /recommendations/initial HTTP/1.1\r\n"
            b"Authorization: Bearer segredo-de-teste\r\n"
            b"Content-Length: " + str(len(data)).encode() + b"\r\n\r\n" + data
        )
        sock = MemorySocket(request)
        agent = SimpleNamespace(retriever=Retriever(), motor=Motor(), health={"rag": True})
        # Garante que o Agent de chat simples não seria usado para inventar texto.
        _ = Agent(generate=lambda _: self.fail("chat Agent não deve gerar recomendações"))
        handler_for(agent, access_token="segredo-de-teste")(sock, ("127.0.0.1", 0), object())
        raw = bytes(sock.output)
        self.assertIn(b"200", raw)
        body = json.loads(raw.split(b"\r\n\r\n", 1)[1])
        self.assertEqual("ok", body["status"])
        self.assertEqual(1, len(body["suggestions"]))
        self.assertEqual("agents", body["suggestions"][0]["origin"])
        self.assertEqual(3, body["protocol_version"])


if __name__ == "__main__":
    unittest.main()
