"""Logs operacionais sanitizados para o Railway (stderr).

Só campos fechados: rota, modelo, outcome, reason_code, ms, contagens.
Nunca registra chave, Bearer, prompt, perfil, uso, UID ou corpo upstream.
"""
from __future__ import annotations

import re
import sys

_SAFE_TOKEN = re.compile(r"^[A-Za-z0-9_./:-]{1,120}$")


def _token(value, *, fallback="-"):
    text = "" if value is None else str(value).strip()
    if not text or not _SAFE_TOKEN.fullmatch(text):
        return fallback
    return text


def emit(event, **fields):
    """Uma linha `fluia_<event> k=v …` em stderr, flush imediato."""
    parts = [f"fluia_{_token(event, fallback='event')}"]
    for key in sorted(fields):
        label = _token(key, fallback=None)
        if label is None:
            continue
        parts.append(f"{label}={_token(fields[key])}")
    print(" ".join(parts), file=sys.stderr, flush=True)
