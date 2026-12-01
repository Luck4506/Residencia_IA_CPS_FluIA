"""Cliente externo com HTTP falso: sem acesso ao aparelho e sem notificações."""
import io
import json
import unittest
from unittest.mock import patch
import android_tools


class AndroidToolsTest(unittest.TestCase):
    def test_missing_token_and_unknown_tool_never_call_network(self):
        with patch.dict('os.environ', {}, clear=True), patch('android_tools.urlopen') as http:
            self.assertFalse(android_tools.executar_ferramenta('enviar_notificacao', {'mensagem': 'Teste'})['sucesso'])
            self.assertFalse(android_tools.executar_ferramenta('executar_shell', {})['sucesso'])
            http.assert_not_called()

    def test_notification_uses_android_result_and_auth(self):
        response = {'sucesso': True, 'resultado': {'status': 'enviada', 'notification_id': 2001}, 'erro': None}
        with patch.dict('os.environ', {'FLUIA_ANDROID_TOOLS_TOKEN': 'token-sintetico'}), \
                patch('android_tools.urlopen', return_value=io.BytesIO(json.dumps(response).encode())) as http:
            self.assertEqual(2001, android_tools.enviar_notificacao('Teste')['notification_id'])
            request = http.call_args.args[0]
            self.assertEqual('Bearer token-sintetico', request.get_header('Authorization'))
            self.assertEqual('enviar_notificacao', json.loads(request.data)['nome'])

    def test_failure_does_not_fall_back_to_mock(self):
        with patch.dict('os.environ', {'FLUIA_ANDROID_TOOLS_TOKEN': 'token-sintetico'}), \
                patch('android_tools.urlopen', side_effect=OSError):
            with self.assertRaises(RuntimeError): android_tools.consultar_tarefas()
