"""Validação de Firebase ID tokens sem Admin SDK nem persistência local.

Usa o endpoint tokeninfo do Google (stdlib). Adequado à homologação com
poucos usuários; não registra e-mails em disco.
"""
import json
import os
import re
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import urlopen

PROJECT_ID_RE = re.compile(r"^[a-z0-9-]+$")


class FirebaseAuthError(ValueError):
    """Token Firebase inválido ou fora da política local."""


class FirebaseTokenVerifier:
    def __init__(self, project_id, allowed_emails=None, transport=None):
        project_id = (project_id or "").strip()
        if not PROJECT_ID_RE.fullmatch(project_id):
            raise ValueError("FLUIA_FIREBASE_PROJECT_ID inválido.")
        self.project_id = project_id
        self.allowed = frozenset(
            email.strip().lower() for email in (allowed_emails or ()) if email and email.strip()
        )
        self._open = transport or (lambda req, timeout=10: urlopen(req, timeout=timeout))

    def verify(self, token):
        token = (token or "").strip()
        if not token or any(ch.isspace() for ch in token) or len(token) > 4096:
            raise FirebaseAuthError("Token Firebase ausente ou inválido.")
        # JWT usa base64url + '.' — não percent-encode esses caracteres, senão o Google rejeita.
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
            # 400 = token inválido/expirado; não propagar corpo.
            raise FirebaseAuthError("Token Firebase rejeitado.") from None
        except (URLError, TimeoutError, json.JSONDecodeError, OSError):
            raise FirebaseAuthError("Validação Firebase indisponível.") from None
        if not isinstance(claims, dict):
            raise FirebaseAuthError("Resposta de validação inválida.")
        issuer = f"https://securetoken.google.com/{self.project_id}"
        if claims.get("aud") != self.project_id or claims.get("iss") != issuer:
            raise FirebaseAuthError("Token Firebase de outro projeto.")
        uid = claims.get("user_id") or claims.get("sub")
        if not isinstance(uid, str) or not uid.strip():
            raise FirebaseAuthError("Token Firebase sem sujeito.")
        email = claims.get("email")
        if self.allowed:
            if not isinstance(email, str) or email.strip().lower() not in self.allowed:
                raise FirebaseAuthError("Conta Firebase não autorizada neste serviço.")
        return {"uid": uid.strip(), "email": email.strip() if isinstance(email, str) else None}


def verifier_from_env(environ=None):
    env = environ if environ is not None else os.environ
    project = env.get("FLUIA_FIREBASE_PROJECT_ID", "").strip()
    if not project:
        return None
    allowed = [part for part in env.get("FLUIA_FIREBASE_ALLOWED_EMAILS", "").split(",")]
    return FirebaseTokenVerifier(project, allowed_emails=allowed)
