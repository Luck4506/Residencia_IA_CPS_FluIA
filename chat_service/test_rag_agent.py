"""Contratos do novo fluxo com trechos/decisões sintéticos; sem rede ou telemetria."""
import unittest
from unittest.mock import Mock
from rag_agent import RagAgent
from agente_acao.modelos import ChunkRecuperado, DecisaoAgente
from prepare_rag import normalize_markdown


class RagAgentTest(unittest.TestCase):
    def setUp(self):
        self.retriever = Mock()
        self.retriever.recuperar.return_value = [ChunkRecuperado("CHUNK 01", "Exemplo sintético")]
        self.retriever.formatar_para_prompt.return_value = "Exemplo sintético"
        self.motor = Mock()
        self.motor.decidir.return_value = DecisaoAgente("PRIVADO", "Faça uma pausa", "CHUNK 01", "Sugestão de teste")
        self.execute = Mock(return_value={"sucesso": True, "resultado": {"status": "enviada"}})
        self.agent = RagAgent(self.retriever, self.motor, self.execute, tools_enabled=False)
        self.payload = {"messages": [{"role": "user", "content": "Quero reduzir distrações"}]}

    def test_sources_and_no_private_reasoning(self):
        result = self.agent.reply(self.payload)
        self.assertEqual(["CHUNK 01"], result["sources"])
        self.assertEqual(["CHUNK 01"], result["cited_sources"])
        self.assertNotIn("PRIVADO", str(result))
        self.assertEqual([], self.motor.decidir.call_args.kwargs["ferramentas"])
        self.execute.assert_not_called()

    def test_empty_base_never_calls_model_or_tools(self):
        self.retriever.recuperar.return_value = []
        self.assertEqual([], self.agent.reply(self.payload)["sources"])
        self.motor.decidir.assert_not_called()
        self.execute.assert_not_called()

    def test_unknown_citation_blocks_tool(self):
        self.motor.decidir.return_value.chunk_referencia = "CHUNK 99"
        self.motor.decidir.return_value.ferramenta_solicitada = "enviar_notificacao"
        with self.assertRaises(RuntimeError): self.agent.reply(self.payload)
        self.execute.assert_not_called()

    def test_ollama_failure_does_not_simulate(self):
        self.motor.decidir.side_effect = ConnectionError("offline")
        with self.assertRaises(ConnectionError): self.agent.reply(self.payload)
        self.execute.assert_not_called()

    def test_tools_require_enabled_bridge(self):
        self.motor.decidir.return_value.ferramenta_solicitada = "enviar_notificacao"
        with self.assertRaises(RuntimeError): self.agent.reply(self.payload)
        self.execute.assert_not_called()

    def test_real_executor_result_not_mock_is_used(self):
        self.agent.tools_enabled = True
        decision = self.motor.decidir.return_value
        decision.ferramenta_solicitada = "enviar_notificacao"
        decision.parametros_ferramenta = {"mensagem": "Pausa de teste"}
        self.execute.return_value = {"sucesso": False, "erro": "Permissão recusada"}
        result = self.agent.reply(self.payload)
        self.execute.assert_called_once_with("enviar_notificacao", {"mensagem": "Pausa de teste"})
        self.assertIn("não foi confirmada", result["answer"])
        self.assertNotIn("Notificação aceita", result["answer"])

    def test_factual_status_does_not_invoke_llm(self):
        self.payload["messages"][0]["content"] = "Como estou?"
        self.agent.reply(self.payload)
        self.retriever.recuperar.assert_not_called()
        self.motor.decidir.assert_not_called()

    def test_history_is_context_not_retrieval_query(self):
        self.payload["messages"].insert(0, {"role": "assistant", "content": "Mensagem anterior"})
        self.agent.reply(self.payload)
        diagnostic = self.motor.decidir.call_args.args[0]
        self.assertIn("Mensagem anterior", diagnostic.diagnostico)
        self.assertIn("Ainda não recebi", diagnostic.diagnostico)

    def test_markdown_adapter_preserves_ids_and_content(self):
        text = "## CHUNK 00\n**SITUAÇÃO:** Exemplo\n**ESTRATÉGIA:** Pausa"
        self.assertEqual("CHUNK 00\nSITUAÇÃO: Exemplo\nESTRATÉGIA: Pausa", normalize_markdown(text))

    def test_textual_null_is_not_displayed_as_strategy(self):
        decision = DecisaoAgente.from_dict({"estrategia_selecionada": "null", "ferramenta_solicitada": "null", "justificativa": "Sem estratégia pertinente"})
        self.assertIsNone(decision.estrategia_selecionada)
        self.assertIsNone(decision.ferramenta_solicitada)

    def test_motor_schema_excludes_unavailable_tools(self):
        try:
            from agente_acao.decisor import MotorDecisao
        except ModuleNotFoundError:
            self.skipTest("Execute no ambiente do serviço para verificar o cliente Ollama")
        from agente_acao.modelos import DiagnosticoEntrada
        client = Mock()
        client.chat.return_value = {"message": {"content": '{"pensamento":"","justificativa":"Exemplo sintético"}'}}
        motor = MotorDecisao(cliente=client)
        motor.decidir(DiagnosticoEntrada("teste", "Relato fictício"), self.retriever.recuperar.return_value, ferramentas=[])
        schema = client.chat.call_args.kwargs["format"]
        self.assertEqual([None], schema["properties"]["ferramenta_solicitada"]["enum"])
        self.assertEqual(["CHUNK 01", None], schema["properties"]["chunk_referencia"]["enum"])
