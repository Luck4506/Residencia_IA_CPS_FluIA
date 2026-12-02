"""Validação de Firebase ID tokens sem Admin SDK nem persistência local.

Preferência: Identity Toolkit accounts:lookup (POST + Web API Key).
Fallback: tokeninfo (GET) — frágil com JWT longos. Não registra e-mails em disco.
"""
import base64
import json
import os
import re
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen

PROJECT_ID_RE = re.compile(r"^[a-z0-9-]+$")
API_KEY_RE = re.compile(r"^AIza[0-9A-Za-z_-]{20,}$")


class FirebaseAuthError(ValueError):
    """Token Firebase inválido ou fora da política local."""


def _b64url_json(segment):
    pad = "=" * (-len(segment) % 4)
    return json.loads(base64.urlsafe_b64decode(segment + pad))


def decode_id_token_claims(token):
    """Lê claims sem verificar assinatura — só após lookup/tokeninfo bem-sucedidos."""
    parts = (token or "").split(".")
    if len(parts) != 3:
        raise FirebaseAuthError("Token Firebase malformado.")
    try:
        header = _b64url_json(parts[0])
        payload = _b64url_json(parts[1])
    except (ValueError, json.JSONDecodeError, OSError):
        raise FirebaseAuthError("Token Firebase ilegível.") from None
    if not isinstance(header, dict) or not isinstance(payload, dict):
        raise FirebaseAuthError("Token Firebase ilegível.")
    return payload


class FirebaseTokenVerifier:
    def __init__(self, project_id, allowed_emails=None, api_key=None, transport=None):
        project_id = (project_id or "").strip()
        if not PROJECT_ID_RE.fullmatch(project_id):
            raise ValueError("FLUIA_FIREBASE_PROJECT_ID inválido.")
        api_key = (api_key or "").strip()
        if api_key and not API_KEY_RE.fullmatch(api_key):
            raise ValueError("FLUIA_FIREBASE_WEB_API_KEY inválida.")
        self.project_id = project_id
        self.api_key = api_key or None
        self.allowed = frozenset(
            email.strip().lower() for email in (allowed_emails or ()) if email and email.strip()
        )
        self._open = transport or (lambda req, timeout=10: urlopen(req, timeout=timeout))

    def verify(self, token):
        token = (token or "").strip()
        if not token or any(ch.isspace() for ch in token) or len(token) > 4096:
            raise FirebaseAuthError("Token Firebase ausente ou inválido.")
        local = decode_id_token_claims(token)
        issuer = f"https://securetoken.google.com/{self.project_id}"
        if local.get("aud") != self.project_id or local.get("iss") != issuer:
            raise FirebaseAuthError("Token Firebase de outro projeto.")
        if self.api_key:
            self._verify_with_lookup(token)
        else:
            self._verify_with_tokeninfo(token)
        uid = local.get("user_id") or local.get("sub")
        if not isinstance(uid, str) or not uid.strip():
            raise FirebaseAuthError("Token Firebase sem sujeito.")
        email = local.get("email")
        if self.allowed:
            if not isinstance(email, str) or email.strip().lower() not in self.allowed:
                raise FirebaseAuthError("Conta Firebase não autorizada neste serviço.")
        return {"uid": uid.strip(), "email": email.strip() if isinstance(email, str) else None}

    def _verify_with_lookup(self, token):
        url = (
            "https://identitytoolkit.googleapis.com/v1/accounts:lookup?key="
            + quote(self.api_key, safe="")
        )
        body = json.dumps({"idToken": token}).encode()
        request = Request(url, data=body, method="POST", headers={"Content-Type": "application/json"})
        try:
            with self._open(request, timeout=10) as response:
                raw = response.read(65537)
                if len(raw) > 65536:
                    raise FirebaseAuthError("Resposta de validação excessiva.")
                payload = json.loads(raw)
        except FirebaseAuthError:
            raise
        except HTTPError as err:
            try:
                err.close()
            except Exception:
                pass
            raise FirebaseAuthError("Token Firebase rejeitado.") from None
        except (URLError, TimeoutError, json.JSONDecodeError, OSError):
            raise FirebaseAuthError("Validação Firebase indisponível.") from None
        users = payload.get("users") if isinstance(payload, dict) else None
        if not isinstance(users, list) or not users:
            raise FirebaseAuthError("Token Firebase rejeitado.")

    def _verify_with_tokeninfo(self, token):
        # Fallback: JWT longo em query string pode falhar em proxies; preferir WEB_API_KEY.
        url = "https://oauth2.googleapis.com/tokeninfo?id_token=" + quote(token, safe=".-_")
        try:
            with self._open(url, timeout=10) as response:
                raw = response.read(65537)
                if len(raw) > 65536:
                    raise FirebaseAuthError("Resposta de validação excessiva.")
                claims = json.loads(raw)
        except FirebaseAuthError:
            raise
        except HTTPError as err:
            try:
                err.close()
            except Exception:
                pass
            raise FirebaseAuthError("Token Firebase rejeitado.") from None
        except (URLError, TimeoutError, json.JSONDecodeError, OSError):
            raise FirebaseAuthError("Validação Firebase indisponível.") from None
        if not isinstance(claims, dict):
            raise FirebaseAuthError("Resposta de validação inválida.")
        issuer = f"https://securetoken.google.com/{self.project_id}"
        if claims.get("aud") != self.project_id or claims.get("iss") != issuer:
            raise FirebaseAuthError("Token Firebase de outro projeto.")


def verifier_from_env(environ=None):
    env = environ if environ is not None else os.environ
    project = env.get("FLUIA_FIREBASE_PROJECT_ID", "").strip()
    if not project:
        return None
    allowed = [part for part in env.get("FLUIA_FIREBASE_ALLOWED_EMAILS", "").split(",")]
    api_key = env.get("FLUIA_FIREBASE_WEB_API_KEY", "").strip()
    return FirebaseTokenVerifier(project, allowed_emails=allowed, api_key=api_key or None)
