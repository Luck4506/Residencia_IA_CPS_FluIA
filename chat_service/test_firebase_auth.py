import io
import json
import unittest
from unittest.mock import Mock
from urllib.error import HTTPError
from firebase_auth import FirebaseAuthError, FirebaseTokenVerifier, verifier_from_env
from server import Agent, authorize_request, handler_for
from test_http_contract import MemorySocket


def tokeninfo(payload):
    return io.BytesIO(json.dumps(payload).encode())


class FirebaseAuthTest(unittest.TestCase):
    def test_accepts_valid_firebase_claims_and_allowlist(self):
        transport = Mock(return_value=tokeninfo({
            "aud": "fluia-demo",
            "iss": "https://securetoken.google.com/fluia-demo",
            "user_id": "uid-1",
            "email": "membro@exemplo.com",
        }))
        claims = FirebaseTokenVerifier(
            "fluia-demo", allowed_emails=["membro@exemplo.com"], transport=transport
        ).verify("header.payload.sig")
        self.assertEqual({"uid": "uid-1", "email": "membro@exemplo.com"}, claims)
        requested = transport.call_args.args[0]
        self.assertIn("id_token=header.payload.sig", requested)
        self.assertNotIn("%2E", requested)

    def test_rejects_other_project_invalid_http_and_allowlist_miss(self):
        bad_aud = Mock(return_value=tokeninfo({
            "aud": "outro", "iss": "https://securetoken.google.com/outro", "user_id": "x",
        }))
        with self.assertRaises(FirebaseAuthError):
            FirebaseTokenVerifier("fluia-demo", transport=bad_aud).verify("abc")

        err = HTTPError("https://oauth2.googleapis.com/tokeninfo", 400, "bad", {}, io.BytesIO(b"{}"))
        with self.assertRaises(FirebaseAuthError):
            FirebaseTokenVerifier("fluia-demo", transport=Mock(side_effect=err)).verify("abc")

        transport = Mock(return_value=tokeninfo({
            "aud": "fluia-demo",
            "iss": "https://securetoken.google.com/fluia-demo",
            "user_id": "uid-1",
            "email": "fora@exemplo.com",
        }))
        with self.assertRaises(FirebaseAuthError):
            FirebaseTokenVerifier(
                "fluia-demo", allowed_emails=["membro@exemplo.com"], transport=transport
            ).verify("abc")

    def test_authorize_request_accepts_shared_or_firebase(self):
        verifier = Mock()
        verifier.verify.return_value = {"uid": "1", "email": None}
        self.assertTrue(authorize_request("Bearer segredo", access_token="segredo"))
        self.assertTrue(authorize_request("Bearer jwt", access_token="segredo", firebase_verifier=verifier))
        verifier.verify.assert_called_once_with("jwt")
        verifier.verify.side_effect = FirebaseAuthError("nope")
        self.assertFalse(authorize_request("Bearer jwt", access_token="outro", firebase_verifier=verifier))

    def test_handler_accepts_firebase_without_shared_token(self):
        verifier = Mock()
        verifier.verify.return_value = {"uid": "1", "email": "a@b.com"}
        agent = Agent(generate=lambda _: self.fail("status"))
        data = json.dumps({"messages": [{"role": "user", "content": "Como estou?"}]}).encode()
        request = (b"POST /chat HTTP/1.1\r\nAuthorization: Bearer firebase-jwt\r\n"
                   b"Content-Length: " + str(len(data)).encode() + b"\r\n\r\n" + data)
        sock = MemorySocket(request)
        handler_for(agent, access_token=None, firebase_verifier=verifier)(
            sock, ("127.0.0.1", 0), object())
        self.assertIn(b"200", bytes(sock.output))
        verifier.verify.assert_called_once_with("firebase-jwt")

    def test_verifier_from_env_optional(self):
        self.assertIsNone(verifier_from_env({}))
        verifier = verifier_from_env({
            "FLUIA_FIREBASE_PROJECT_ID": "fluia-demo",
            "FLUIA_FIREBASE_ALLOWED_EMAILS": "a@exemplo.com, b@exemplo.com",
        })
        self.assertEqual("fluia-demo", verifier.project_id)
        self.assertEqual(frozenset({"a@exemplo.com", "b@exemplo.com"}), verifier.allowed)
