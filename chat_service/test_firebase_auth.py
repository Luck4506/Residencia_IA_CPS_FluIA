import base64
import io
import json
import unittest
from unittest.mock import Mock
from urllib.error import HTTPError
from firebase_auth import FirebaseAuthError, FirebaseTokenVerifier, verifier_from_env
from server import Agent, authorize_request, handler_for
from test_http_contract import MemorySocket


def b64(data):
    return base64.urlsafe_b64encode(json.dumps(data, separators=(",", ":")).encode()).decode().rstrip("=")


def fake_jwt(payload, header=None):
    return ".".join([b64(header or {"alg": "RS256", "typ": "JWT"}), b64(payload), "sig"])


def tokeninfo(payload):
    return io.BytesIO(json.dumps(payload).encode())


class FirebaseAuthTest(unittest.TestCase):
    def test_lookup_accepts_valid_token_and_allowlist(self):
        transport = Mock(return_value=io.BytesIO(json.dumps({"users": [{"localId": "uid-1"}]}).encode()))
        token = fake_jwt({
            "aud": "fluia-demo",
            "iss": "https://securetoken.google.com/fluia-demo",
            "sub": "uid-1",
            "email": "membro@exemplo.com",
        })
        claims = FirebaseTokenVerifier(
            "fluia-demo",
            allowed_emails=["membro@exemplo.com"],
            api_key="AIzaSyA-test-key-0123456789abcd",
            transport=transport,
        ).verify(token)
        self.assertEqual({"uid": "uid-1", "email": "membro@exemplo.com"}, claims)
        request = transport.call_args.args[0]
        self.assertIn("accounts:lookup", request.full_url)
        self.assertEqual({"idToken": token}, json.loads(request.data.decode()))

    def test_rejects_other_project_invalid_http_and_allowlist_miss(self):
        token = fake_jwt({
            "aud": "outro",
            "iss": "https://securetoken.google.com/outro",
            "sub": "x",
        })
        with self.assertRaises(FirebaseAuthError):
            FirebaseTokenVerifier(
                "fluia-demo", api_key="AIzaSyA-test-key-0123456789abcd", transport=Mock()
            ).verify(token)

        err = HTTPError("https://identitytoolkit.googleapis.com", 400, "bad", {}, io.BytesIO(b"{}"))
        good = fake_jwt({
            "aud": "fluia-demo",
            "iss": "https://securetoken.google.com/fluia-demo",
            "sub": "uid-1",
            "email": "fora@exemplo.com",
        })
        with self.assertRaises(FirebaseAuthError):
            FirebaseTokenVerifier(
                "fluia-demo",
                api_key="AIzaSyA-test-key-0123456789abcd",
                transport=Mock(side_effect=err),
            ).verify(good)

        transport = Mock(return_value=io.BytesIO(json.dumps({"users": [{"localId": "uid-1"}]}).encode()))
        with self.assertRaises(FirebaseAuthError):
            FirebaseTokenVerifier(
                "fluia-demo",
                allowed_emails=["membro@exemplo.com"],
                api_key="AIzaSyA-test-key-0123456789abcd",
                transport=transport,
            ).verify(good)

    def test_tokeninfo_fallback_keeps_jwt_dots(self):
        transport = Mock(return_value=tokeninfo({
            "aud": "fluia-demo",
            "iss": "https://securetoken.google.com/fluia-demo",
            "user_id": "uid-1",
            "email": "membro@exemplo.com",
        }))
        token = fake_jwt({
            "aud": "fluia-demo",
            "iss": "https://securetoken.google.com/fluia-demo",
            "user_id": "uid-1",
            "email": "membro@exemplo.com",
        })
        claims = FirebaseTokenVerifier("fluia-demo", transport=transport).verify(token)
        self.assertEqual("uid-1", claims["uid"])
        requested = transport.call_args.args[0]
        self.assertIn("id_token=", requested)
        self.assertNotIn("%2E", requested)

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
            "FLUIA_FIREBASE_WEB_API_KEY": "AIzaSyA-test-key-0123456789abcd",
        })
        self.assertEqual("fluia-demo", verifier.project_id)
        self.assertEqual(frozenset({"a@exemplo.com", "b@exemplo.com"}), verifier.allowed)
        self.assertTrue(verifier.api_key.startswith("AIza"))
