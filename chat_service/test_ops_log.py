"""Logs sanitizados: só tokens fechados, sem vazamento de segredo/conteúdo."""
import io
import unittest
from contextlib import redirect_stderr
from unittest.mock import Mock, patch

from ops_log import emit
from gemini_client import GeminiClient
from test_gemini_client import response


class OpsLogTest(unittest.TestCase):
    def test_emit_keeps_safe_tokens_and_drops_unsafe(self):
        buf = io.StringIO()
        with redirect_stderr(buf):
            emit(
                "gemini",
                op="generate",
                model="gemini-3.1-flash-lite",
                reason="http_503:UNAVAILABLE",
                secret="api-key-should-vanish!",
                prompt="texto com espaço",
            )
        line = buf.getvalue().strip()
        self.assertTrue(line.startswith("fluia_gemini "))
        self.assertIn("op=generate", line)
        self.assertIn("model=gemini-3.1-flash-lite", line)
        self.assertIn("reason=http_503:UNAVAILABLE", line)
        self.assertIn("secret=-", line)
        self.assertIn("prompt=-", line)
        self.assertNotIn("api-key", line)
        self.assertNotIn("texto com espaço", line)

    @patch("gemini_client.time.sleep")
    def test_generate_logs_retry_fallback_and_ok(self, _sleep):
        from urllib.error import HTTPError

        primary_errors = [
            HTTPError(
                "https://example.invalid",
                503,
                "unavailable",
                {},
                io.BytesIO(b'{"error":{"status":"UNAVAILABLE"}}'),
            )
            for _ in range(2)
        ]
        transport = Mock(side_effect=[*primary_errors, response("ok")])
        buf = io.StringIO()
        with redirect_stderr(buf):
            text = GeminiClient("test", transport).generate("gemini-3.1-flash-lite", [])
        self.assertEqual("ok", text)
        logs = buf.getvalue()
        self.assertIn("fluia_gemini", logs)
        self.assertIn("outcome=retry", logs)
        self.assertIn("outcome=fallback", logs)
        self.assertIn("outcome=ok", logs)
        self.assertIn("secondary=gemini-3.5-flash-lite", logs)
        self.assertNotIn("api-key", logs)
        self.assertNotIn("UNAVAILABLE\",\"message", logs)
