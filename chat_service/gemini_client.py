"""Adaptador Gemini REST. Sem SDK, logging de conteúdo ou fallback de provedor."""
import json
import os
import re
from urllib.request import Request, build_opener, HTTPRedirectHandler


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
    types = {"object": dict, "string": str, "null": type(None)}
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


class GeminiClient:
    def __init__(self, api_key=None, transport=None):
        self._key = api_key if api_key is not None else os.environ.get("GEMINI_API_KEY", "")
        if not self._key.strip():
            raise ValueError("Configure GEMINI_API_KEY no serviço Python.")
        self._open = transport or build_opener(NoRedirect()).open

    def chat(self, *, model, messages, format=None, options=None, **_):
        if not re.fullmatch(r"gemini-[a-z0-9.-]+", model):
            raise ValueError("Identificador Gemini inválido")
        options = options or {}
        config = {"temperature": options.get("temperature", 0.2),
                  "maxOutputTokens": min(options.get("num_predict", 700), 1500)}
        if model == "gemini-2.5-flash-lite":
            config["thinkingConfig"] = {"thinkingBudget": 0}
        if format is not None:
            config.update(responseMimeType="application/json", responseJsonSchema=format)
        systems = [m["content"] for m in messages if m["role"] == "system"]
        contents = [{"role": "model" if m["role"] == "assistant" else "user",
                     "parts": [{"text": m["content"]}]}
                    for m in messages if m["role"] != "system"]
        payload = {"contents": contents, "generationConfig": config,
                   "systemInstruction": {"parts": [{"text": "\n".join(systems)}]}}
        request = Request(
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
            data=json.dumps(payload).encode(),
            headers={"Content-Type": "application/json", "x-goog-api-key": self._key})
        try:
            with self._open(request, timeout=90) as response:
                raw = response.read(1048577)
                if len(raw) > 1048576:
                    raise ValueError("Resposta excedeu o limite")
                data = json.loads(raw)
            candidate = data["candidates"][0]
            if candidate.get("finishReason") != "STOP":
                raise ValueError("Resposta bloqueada ou incompleta")
            text = "".join(p.get("text", "") for p in candidate["content"]["parts"]
                           if not p.get("thought")).strip()
            if not text:
                raise ValueError("Resposta vazia")
            if format is not None:
                check_schema(json.loads(text), format)
        except Exception:
            # Nunca propagar resposta HTTP, URL ou erro que possa conter segredo/conteúdo.
            raise RuntimeError("Gemini indisponível ou resposta inválida; confira configuração e quota.") from None
        return {"message": {"content": text}}

    def generate(self, model, messages):
        return self.chat(model=model, messages=messages)["message"]["content"]
