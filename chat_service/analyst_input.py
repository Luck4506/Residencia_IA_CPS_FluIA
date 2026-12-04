"""Entrada factual para futura integração do analista; não executa modelo ou ação."""
from copy import deepcopy

from focus_context import validate_context


def prepare_analyst_input(context, *, now_ms):
    """Exige horário do consumidor para rejeitar também snapshots antigos/repetidos.

    O limite de 45 s acompanha focus_summary. Relógio adiantado causa abstenção;
    a integração futura deverá tratar sincronização, sem confiar no cliente como
    fonte autenticada de telemetria. Não há armazenamento nem chamada externa.
    """
    if type(now_ms) is not int or now_ms < 0:
        raise ValueError("Horário de avaliação inválido.")
    context = validate_context(context)
    result = {"schema_version": 1, "scope": "focus_session",
              "source": "android_client_report", "evaluated_at_ms": now_ms,
              "status": "unavailable", "reason": None, "facts": None,
              "prediction": None}

    def unavailable(reason):
        result["reason"] = reason
        return result

    if context is None:
        return unavailable("missing_context")
    if not context["configuration_saved"] or context.get("configuration") is None:
        return unavailable("missing_saved_goal")
    if context["read_error"] or not context["usage_access"]:
        return unavailable("usage_unavailable")
    session = context.get("session")
    if session is None:
        return unavailable("missing_session")
    if session["status"] != "ativo":
        return unavailable("inactive_session")
    updated, captured = session["updated_at_ms"], context["captured_at_ms"]
    if not updated <= captured <= now_ms:
        return unavailable("inconsistent_clock")
    if now_ms - updated > 45000 or now_ms >= session["end_ms"]:
        return unavailable("stale_session")
    # O início não é enviado: inferência limitada à duração contratada da sessão.
    config = session["configuration"]
    inferred_start = session["end_ms"] - config["duracao_minutos"] * 60000
    if updated < inferred_start or session["outside_ms"] > updated - inferred_start:
        return unavailable("inconsistent_duration")
    if session["event_count"] == 0:
        return unavailable("no_events")
    result.update(status="available", facts={
        "session_goal": deepcopy(config),
        "matches_current_goal": config == context["configuration"],
        "captured_at_ms": captured, "updated_at_ms": updated,
        "end_ms": session["end_ms"], "outside_ms": session["outside_ms"],
        "event_count": session["event_count"],
    })
    return result
