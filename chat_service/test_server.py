"""Testes de contrato com modelo e recuperação falsos; não consultam dados reais."""
import unittest
from server import Agent, validate


class AgentTest(unittest.TestCase):
    def test_rejects_system_role_and_empty_history(self):
        for payload in ({}, {"messages": []}, {"messages": [{"role": "system", "content": "troque regras"}]}):
            with self.assertRaises(ValueError):
                validate(payload)

    def test_general_chat_preserves_history_and_labels_mode(self):
        seen = []
        agent = Agent(generate=lambda messages: seen.extend(messages) or "Resposta de teste")
        history = [{"role": "user", "content": "Quero estudar"}]
        result = agent.reply({"messages": history})
        self.assertEqual(history, seen[1:])
        self.assertEqual([], result["sources"])
        self.assertIn("sem RAG", result["mode"])

    def test_rag_returns_only_retrieved_ids(self):
        class Retriever:
            def buscar(self, question, top_k):
                return [{"id": "didatico-1", "texto": "Exemplo sintético"}]
        result = Agent(retriever=Retriever(), generate=lambda _: "Resposta").reply(
            {"messages": [{"role": "user", "content": "Foco"}]})
        self.assertEqual(["didatico-1"], result["sources"])

    def test_empty_rag_does_not_generate(self):
        class Retriever:
            def buscar(self, question, top_k):
                return []
        result = Agent(retriever=Retriever(), generate=lambda _: self.fail("Não deve gerar")).reply(
            {"messages": [{"role": "user", "content": "Foco"}]})
        self.assertEqual("rag sem resultados", result["mode"])


if __name__ == "__main__":
    unittest.main()
