"""Contrato com dados sintéticos, sem medir qualidade de modelo."""
import copy
import unittest

from analyst_input import prepare_analyst_input


def fixture():
    goal = {"objetivo": "Estudar", "duracao_minutos": 50, "limite_distracao": 5}
    return {"schemaVersion": 1, "captured_at_ms": 2000000,
            "configuration_saved": True, "configuration": goal,
            "usage_access": True, "read_error": False,
            "session": {"configuration": copy.deepcopy(goal), "status": "ativo",
                        "updated_at_ms": 1995000, "end_ms": 4000000,
                        "outside_ms": 300001, "event_count": 4}}


class AnalystInputTest(unittest.TestCase):
    def test_facts_preserve_units_without_prediction_or_mutation(self):
        context = fixture()
        before = copy.deepcopy(context)
        result = prepare_analyst_input(context, now_ms=2000000)
        self.assertEqual(result["status"], "available")
        self.assertEqual(result["facts"]["outside_ms"], 300001)
        self.assertIsNone(result["prediction"])
        result["facts"]["session_goal"]["objetivo"] = "Outro"
        self.assertEqual(context, before)

    def test_missing_data_does_not_become_zero_usage(self):
        for context in (None, dict(fixture(), configuration_saved=False),
                        dict(fixture(), session=None), dict(fixture(), usage_access=False),
                        dict(fixture(), read_error=True)):
            with self.subTest(context=context):
                result = prepare_analyst_input(context, now_ms=2000000)
                self.assertEqual(result["status"], "unavailable")
                self.assertIsNone(result["facts"])

    def test_session_evidence_rejections(self):
        for key, value, reason in (
            ("status", "interrompido", "inactive_session"),
            ("event_count", 0, "no_events"),
            ("updated_at_ms", 2000001, "inconsistent_clock"),
            ("updated_at_ms", 1900000, "stale_session"),
            ("end_ms", 2000000, "stale_session"),
            ("outside_ms", 1500000, "inconsistent_duration"),
        ):
            with self.subTest(key=key):
                context = fixture()
                context["session"][key] = value
                self.assertEqual(prepare_analyst_input(context, now_ms=2000000)["reason"], reason)

    def test_consumer_clock_prevents_replayed_snapshot_appearing_fresh(self):
        self.assertEqual(prepare_analyst_input(fixture(), now_ms=2100000)["reason"], "stale_session")
        self.assertEqual(prepare_analyst_input(fixture(), now_ms=1999999)["reason"], "inconsistent_clock")
        self.assertEqual(prepare_analyst_input(fixture(), now_ms=2040000)["status"], "available")
        self.assertEqual(prepare_analyst_input(fixture(), now_ms=2040001)["reason"], "stale_session")

    def test_uses_session_goal_when_current_goal_changed(self):
        context = fixture()
        context["configuration"]["limite_distracao"] = 20
        facts = prepare_analyst_input(context, now_ms=2000000)["facts"]
        self.assertFalse(facts["matches_current_goal"])
        self.assertEqual(facts["session_goal"]["limite_distracao"], 5)

    def test_invalid_contract_is_rejected(self):
        context = fixture()
        context["session"]["outside_ms"] = -1
        with self.assertRaises(ValueError):
            prepare_analyst_input(context, now_ms=2000000)
        with self.assertRaises(ValueError):
            prepare_analyst_input(None, now_ms=True)
