"""Adaptador Gemini REST. Sem SDK, logging de conteúdo ou troca de provedor.

Fallback de modelo (mesma API Google): se o primário for gemini-3.1-flash-lite e
a capacidade retornar 502/503/504, tenta uma vez gemini-3.5-flash-lite.
Sobrescreva com FLUIA_LLM_FALLBACK_MODEL; vazio desativa o fallback.
"""
import json
import os
import re
import ssl
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, build_opener, HTTPRedirectHandler, HTTPSHandler

from ops_log import emit as ops_emit

# Capacidade do 3.1 Flash Lite tem sido instável (07/12/2026); 2.5 não está
# disponível para novas contas nesta homologação. Fallback excepcional no mesmo provedor.
DEFAULT_MODEL_FALLBACKS = {
    "gemini-3.1-flash-lite": "gemini-3.5-flash-lite",
}


SAFE_RPC_CODES = frozenset({
    "API_KEY_INVALID",
    "API_KEY_SERVICE_BLOCKED",
    "API_KEY_HTTP_REFERRER_BLOCKED",
    "API_KEY_IP_ADDRESS_BLOCKED",
    "SERVICE_DISABLED",
    "BILLING_DISABLED",
    "USER_LOCATION_INVALID",
    "INVALID_ARGUMENT",
    "PERMISSION_DENIED",
    "UNAUTHENTICATED",
    "NOT_FOUND",
    "RESOURCE_EXHAUSTED",
    "FAILED_PRECONDITION",
    "UNAVAILABLE",
    "DEADLINE_EXCEEDED",
    "INTERNAL",
})

SAFE_FINISH_REASONS = frozenset({
    "MAX_TOKENS",
    "SAFETY",
    "RECITATION",
    "BLOCKLIST",
    "PROHIBITED_CONTENT",
    "SPII",
    "MALFORMED_FUNCTION_CALL",
    "OTHER",
})


class GeminiError(RuntimeError):
    """Erro sanitizado com código fechado para diagnóstico operacional sem segredos."""
    def __init__(self, reason_code):
        super().__init__("Gemini indisponível ou resposta inválida; confira configuração e quota.")
        self.reason_code = reason_code


def _classify_http_error(err):
    status = err.code if isinstance(err.code, int) and 100 <= err.code <= 599 else 0
    rpc = None
    try:
        raw = err.read(16384)
        error_obj = json.loads(raw).get("error", {}) if raw else {}
        if isinstance(error_obj, dict):
            for detail in error_obj.get("details") or ():
                if isinstance(detail, dict) and detail.get("reason") in SAFE_RPC_CODES:
                    rpc = detail["reason"]
                    break
            if rpc is None and error_obj.get("status") in SAFE_RPC_CODES:
                rpc = error_obj["status"]
    except Exception:
        pass
    finally:
        try:
            err.close()
        except Exception:
            pass
    base = f"http_{status}" if status else "http_error"
    return f"{base}:{rpc}" if rpc else base


class NoRedirect(HTTPRedirectHandler):
    # Não encaminhar a chave para outro destino em caso de redirecionamento.
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def check_schema(value, schema):
    """Valida o subconjunto do contrato do MotorDecisao também no servidor."""
    if "const" in schema and value != schema["const"]:
        raise ValueError("Valor constante inválido")
    if "enum" in schema and value not in schema["enum"]:
        raise ValueError("Valor fora do catálogo")
    kinds = schema.get("type", [])
    kinds = [kinds] if isinstance(kinds, str) else kinds
    types = {"object": dict, "string": str, "null": type(None), "boolean": bool}
    if kinds and not any(type(value) is types.get(k) for k in kinds):
        raise ValueError("Tipo inválido")
    if isinstance(value, dict):
        props = schema.get("properties", {})
        if any(key not in value for key in schema.get("required", [])):
            raise ValueError("Campo obrigatório ausente")
        if schema.get("additionalProperties") is False and set(value) - set(props):
            raise ValueError("Campo extra")
        for key in props.keys() & value.keys():
            check_schema(value[key], props[key])


def _default_opener():
    context = ssl.create_default_context()
    try:
        import certifi
        context = ssl.create_default_context(cafile=certifi.where())
    except Exception:
        pass
    return build_opener(NoRedirect(), HTTPSHandler(context=context))


def _open_with_transient_retry(transport, request, *, timeout, op="http", model="-"):
    """Uma repetição para indisponibilidade HTTP, no mesmo provedor e orçamento.

    Não repete autenticação/quota (401/403/429), resposta inválida ou timeout de
    processamento incerto. A segunda abertura usa apenas o tempo restante.
    """
    started = time.monotonic()
    try:
        return transport(request, timeout=timeout)
    except HTTPError as error:
        if error.code not in (502, 503, 504) or time.monotonic() - started >= timeout - 2:
            raise
        reason = _classify_http_error(error)
        ops_emit(
            "gemini",
            op=op,
            model=model,
            outcome="retry",
            attempt=1,
            reason=reason,
            ms=int((time.monotonic() - started) * 1000),
        )
        time.sleep(1)
        remaining = timeout - (time.monotonic() - started)
        if remaining <= 0:
            raise TimeoutError()
        return transport(request, timeout=remaining)


def _validate_model_id(model):
    model = (model or "").strip()
    if not re.fullmatch(r"gemini-[a-z0-9.-]+", model):
        raise ValueError("Identificador Gemini inválido")
    return model


def fallback_model_for(primary):
    """Modelo secundário para falha de capacidade; None se desativado ou inválido."""
    primary = (primary or "").strip()
    raw = os.environ.get("FLUIA_LLM_FALLBACK_MODEL")
    if raw is not None:
        candidate = raw.strip()
        if not candidate or candidate == primary:
            return None
    else:
        candidate = DEFAULT_MODEL_FALLBACKS.get(primary)
        if not candidate or candidate == primary:
            return None
    try:
        return _validate_model_id(candidate)
    except ValueError:
        return None


def _is_capacity_error(error):
    code = getattr(error, "reason_code", "") or ""
    return code.startswith("http_502") or code.startswith("http_503") or code.startswith("http_504")


class GeminiClient:
    def __init__(self, api_key=None, transport=None):
        raw_key = api_key if api_key is not None else os.environ.get("GEMINI_API_KEY", "")
        self._key = raw_key.strip()
        if not self._key:
            raise ValueError("Configure GEMINI_API_KEY no serviço Python.")
        self._open = transport or _default_opener().open

    def chat(self, *, model, messages, format=None, options=None, **_):
        model = _validate_model_id(model)
        try:
            return self._chat_once(model=model, messages=messages, format=format, options=options)
        except GeminiError as err:
            secondary = fallback_model_for(model)
            if secondary is None or not _is_capacity_error(err):
                raise
            ops_emit(
                "gemini",
                op="generate",
                model=model,
                outcome="fallback",
                secondary=secondary,
                reason=err.reason_code,
            )
            return self._chat_once(model=secondary, messages=messages, format=format, options=options)

    def _chat_once(self, *, model, messages, format=None, options=None):
        options = options or {}
        started = time.monotonic()
        structured = 1 if format is not None else 0
        config = {"temperature": options.get("temperature", 0.2),
                  "maxOutputTokens": min(options.get("num_predict", 1024), 1500)}
        # Não forçar thinkingConfig: em 02/12/2026, generateContent de
        # gemini-2.5-flash-lite retornou 404 com thinkingBudget=0 nesta conta,
        # embora ListModels listasse o ID. gemini-3.1-flash-lite respondeu sem isso.
        if format is not None:
            config.update(responseMimeType="application/json", responseJsonSchema=format)
        systems = [m["content"] for m in messages if m["role"] == "system"]
        contents = [{"role": "model" if m["role"] == "assistant" else "user",
                     "parts": [{"text": m["content"]}]}
                    for m in messages if m["role"] != "system"]
        payload = {"contents": contents, "generationConfig": config}
        if systems:
            payload["systemInstruction"] = {"parts": [{"text": "\n".join(systems)}]}
        request = Request(
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
            data=json.dumps(payload).encode(),
            headers={"Content-Type": "application/json", "x-goog-api-key": self._key})
        try:
            with _open_with_transient_retry(
                self._open, request, timeout=90, op="generate", model=model,
            ) as response:
                raw = response.read(1048577)
                if len(raw) > 1048576:
                    raise GeminiError("response_too_large")
                data = json.loads(raw)
            candidates = data.get("candidates") if isinstance(data, dict) else None
            if not candidates:
                raise GeminiError("no_candidates")
            candidate = candidates[0]
            finish_reason = candidate.get("finishReason")
            if finish_reason != "STOP":
                code = f"finish_{finish_reason}" if finish_reason in SAFE_FINISH_REASONS else "finish_blocked"
                raise GeminiError(code)
            parts = (candidate.get("content") or {}).get("parts") or ()
            text = "".join(p.get("text", "") for p in parts
                           if isinstance(p, dict) and not p.get("thought")).strip()
            if not text:
                raise GeminiError("empty_response")
            if format is not None:
                try:
                    parsed = json.loads(text)
                    # Gemini costuma preencher campos "const"; normalizamos antes de validar.
                    if isinstance(parsed, dict) and isinstance(format, dict):
                        for key, prop in (format.get("properties") or {}).items():
                            if isinstance(prop, dict) and "const" in prop:
                                parsed[key] = prop["const"]
                        text = json.dumps(parsed, ensure_ascii=False)
                    check_schema(parsed, format)
                except (ValueError, TypeError):
                    raise GeminiError("schema_invalid")
        except GeminiError as err:
            ops_emit(
                "gemini",
                op="generate",
                model=model,
                outcome="error",
                reason=err.reason_code,
                structured=structured,
                ms=int((time.monotonic() - started) * 1000),
            )
            raise
        except HTTPError as http_err:
            reason = _classify_http_error(http_err)
            ops_emit(
                "gemini",
                op="generate",
                model=model,
                outcome="error",
                reason=reason,
                structured=structured,
                ms=int((time.monotonic() - started) * 1000),
            )
            raise GeminiError(reason) from None
        except ssl.SSLError:
            ops_emit("gemini", op="generate", model=model, outcome="error", reason="tls_error",
                     structured=structured, ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("tls_error") from None
        except TimeoutError:
            ops_emit("gemini", op="generate", model=model, outcome="error", reason="timeout",
                     structured=structured, ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("timeout") from None
        except URLError as url_err:
            if isinstance(url_err.reason, ssl.SSLError):
                reason = "tls_error"
            elif isinstance(url_err.reason, TimeoutError):
                reason = "timeout"
            else:
                reason = "network_error"
            ops_emit("gemini", op="generate", model=model, outcome="error", reason=reason,
                     structured=structured, ms=int((time.monotonic() - started) * 1000))
            raise GeminiError(reason) from None
        except json.JSONDecodeError:
            ops_emit("gemini", op="generate", model=model, outcome="error", reason="invalid_json",
                     structured=structured, ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("invalid_json") from None
        except Exception:
            # Nunca propagar resposta HTTP, URL ou erro que possa conter segredo/conteúdo.
            ops_emit("gemini", op="generate", model=model, outcome="error", reason="upstream_error",
                     structured=structured, ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("upstream_error") from None
        ops_emit(
            "gemini",
            op="generate",
            model=model,
            outcome="ok",
            structured=structured,
            ms=int((time.monotonic() - started) * 1000),
            chars=len(text),
        )
        return {"message": {"content": text}}

    def generate(self, model, messages):
        return self.chat(model=model, messages=messages)["message"]["content"]

    def embed(self, text, *, model="gemini-embedding-001", task_type="RETRIEVAL_QUERY",
              output_dimensionality=768):
        """Gera embedding via Gemini REST. Sem logar o texto."""
        text = (text or "").strip()
        model = (model or "").strip()
        started = time.monotonic()
        if not text or len(text) > 16000:
            raise ValueError("Texto de embedding inválido.")
        if not re.fullmatch(r"[a-z0-9.-]+", model):
            raise ValueError("Identificador de embedding inválido")
        if task_type not in ("RETRIEVAL_QUERY", "RETRIEVAL_DOCUMENT", "SEMANTIC_SIMILARITY"):
            raise ValueError("task_type de embedding inválido")
        if not isinstance(output_dimensionality, int) or not 1 <= output_dimensionality <= 3072:
            raise ValueError("output_dimensionality inválida")
        payload = {
            "content": {"parts": [{"text": text}]},
            "taskType": task_type,
            "outputDimensionality": output_dimensionality,
        }
        request = Request(
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:embedContent",
            data=json.dumps(payload).encode(),
            headers={"Content-Type": "application/json", "x-goog-api-key": self._key},
        )
        try:
            with _open_with_transient_retry(
                self._open, request, timeout=60, op="embed", model=model,
            ) as response:
                raw = response.read(1048577)
                if len(raw) > 1048576:
                    raise GeminiError("response_too_large")
                data = json.loads(raw)
            values = ((data.get("embedding") or {}) if isinstance(data, dict) else {}).get("values")
            if not isinstance(values, list) or not values or not all(isinstance(v, (int, float)) for v in values):
                raise GeminiError("empty_response")
            result = [float(v) for v in values]
        except GeminiError as err:
            ops_emit("gemini", op="embed", model=model, outcome="error", reason=err.reason_code,
                     ms=int((time.monotonic() - started) * 1000))
            raise
        except HTTPError as http_err:
            reason = _classify_http_error(http_err)
            ops_emit("gemini", op="embed", model=model, outcome="error", reason=reason,
                     ms=int((time.monotonic() - started) * 1000))
            raise GeminiError(reason) from None
        except ssl.SSLError:
            ops_emit("gemini", op="embed", model=model, outcome="error", reason="tls_error",
                     ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("tls_error") from None
        except TimeoutError:
            ops_emit("gemini", op="embed", model=model, outcome="error", reason="timeout",
                     ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("timeout") from None
        except URLError as url_err:
            if isinstance(url_err.reason, ssl.SSLError):
                reason = "tls_error"
            elif isinstance(url_err.reason, TimeoutError):
                reason = "timeout"
            else:
                reason = "network_error"
            ops_emit("gemini", op="embed", model=model, outcome="error", reason=reason,
                     ms=int((time.monotonic() - started) * 1000))
            raise GeminiError(reason) from None
        except json.JSONDecodeError:
            ops_emit("gemini", op="embed", model=model, outcome="error", reason="invalid_json",
                     ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("invalid_json") from None
        except Exception:
            ops_emit("gemini", op="embed", model=model, outcome="error", reason="upstream_error",
                     ms=int((time.monotonic() - started) * 1000))
            raise GeminiError("upstream_error") from None
        ops_emit(
            "gemini",
            op="embed",
            model=model,
            outcome="ok",
            dims=len(result),
            ms=int((time.monotonic() - started) * 1000),
        )
        return result
