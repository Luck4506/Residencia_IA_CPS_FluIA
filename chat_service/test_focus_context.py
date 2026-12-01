"""Cenários sintéticos: números do foco não são calculados pela LLM."""
import copy
import unittest
from focus_context import focus_summary, validate_context, is_status_question
from server import Agent


def fixture():
    config = {"objetivo": "Estudar Python", "duracao_minutos": 50, "limite_distracao": 5}
    return {"schemaVersion": 1, "captured_at_ms": 1000000, "configuration_saved": True,
            "configuration": config, "usage_access": True, "read_error": False,
            "session": {"configuration": copy.deepcopy(config), "status": "ativo", "updated_at_ms": 995000,
                        "end_ms": 2000000, "outside_ms": 120000, "event_count": 4}}


class FocusContextTest(unittest.TestCase):
    def test_status_uses_real_rule_without_llm(self):
        result = Agent(generate=lambda _: self.fail("Não deve delegar a regra")).reply(
            {"messages": [{"role": "user", "content": "Como estou?"}], "focus_context": fixture()})
        self.assertIn("Estudar Python", result["answer"])
        self.assertIn("2 min 0 s", result["answer"])
        self.assertIn("dentro do limite observado", result["answer"])

    def test_threshold_matches_monitor(self):
        context = fixture()
        context["session"]["outside_ms"] = 300000
        self.assertIn("dentro do limite observado", focus_summary(context))
        context["session"]["outside_ms"] = 300001
        self.assertIn("ultrapassou", focus_summary(context))

    def test_unknown_is_not_success(self):
        self.assertIn("Ainda não recebi", focus_summary(None))
        for key, value, expected in [("event_count", 0, "eventos suficientes"),
                                      ("status", "interrompido", "interrompido"),
                                      ("status", "encerrado", "encerrado"),
                                      ("updated_at_ms", 800000, "desatualizado")]:
            context = fixture()
            context["session"][key] = value
            text = focus_summary(context)
            self.assertIn(expected, text)
            self.assertNotIn("está dentro do limite observado", text)

    def test_initial_configuration_and_no_session_and_revoked_access(self):
        context = fixture()
        context["configuration_saved"] = False
        self.assertIn("Seu objetivo é Estudar Python", focus_summary(context))
        self.assertNotIn("sugestão", focus_summary(context))
        context = fixture()
        context["session"] = None
        self.assertIn("Nenhuma sessão", focus_summary(context))
        context["usage_access"] = False
        self.assertIn("desautorizado", focus_summary(context))

    def test_current_prompt_has_context_for_open_questions(self):
        seen = []
        Agent(generate=lambda messages: seen.extend(messages) or "Resposta de teste").reply(
            {"messages": [{"role": "user", "content": "Me ajude a continuar"}], "focus_context": fixture()})
        self.assertIn("Estudar Python", seen[0]["content"])
        self.assertIn("2 min 0 s", seen[0]["content"])

    def test_invalid_numbers_and_greeting_distinction(self):
        context = fixture()
        context["session"]["outside_ms"] = -1
        with self.assertRaises(ValueError): validate_context(context)
        self.assertTrue(is_status_question("Como está meu foco?"))
        self.assertFalse(is_status_question("Como você está?"))
        self.assertFalse(is_status_question("Não quero saber como estou"))
