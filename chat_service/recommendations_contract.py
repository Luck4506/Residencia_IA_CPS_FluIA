"""Contrato de recomendações iniciais (perfil + snapshot). Sem LLM nesta etapa.

Valida o payload do app e devolve envelope estruturado. A pipeline Analista→Ação
ainda não está ligada: respostas válidas ficam `unavailable` com reason explícito,
nunca com sugestão inventada.
"""
from copy import deepcopy

# Alinhado a android/.../profile/UserProfile.kt (questionnaireVersion 1).
PROFILE_OPTIONS = {
    "interruption_period": frozenset({"study_work", "bedtime", "breaks", "unknown"}),
    "priority": frozenset({"study", "work", "night", "intentional", "understand"}),
    "essential_use": frozenset({"study", "work", "care", "none", "later"}),
    "impulse_frequency": frozenset({"rarely", "sometimes", "often", "unknown"}),
    "support_type": frozenset({"goal", "break", "organize", "information"}),
    "availability": frozenset({"reachable", "apps", "none", "later"}),
    "notification_preference": frozenset({"cards", "notifications", "later"}),
}

USAGE_STATUSES = frozenset({
    "IDLE", "COLLECTING", "READY", "ACCESS_DENIED", "UNAVAILABLE", "FAILED",
})


def _require_str(value, name, *, max_len=128, allow_empty=False):
    if not isinstance(value, str) or (not allow_empty and not value.strip()) or len(value) > max_len:
        raise ValueError(f"{name} inválido.")
    return value.strip() if not allow_empty else value


def validate_initial_recommendations_request(payload):
    """Aceita apenas campos esperados; IDs de conta vêm do token, não do JSON."""
    if not isinstance(payload, dict):
        raise ValueError("Payload inválido.")
    request_id = _require_str(payload.get("requestId"), "requestId", max_len=64)
    consent = payload.get("remoteAnalysisConsent")
    if consent is not True:
        raise ValueError("Consentimento de análise remota ausente.")

    profile = payload.get("profile")
    if not isinstance(profile, dict):
        raise ValueError("Perfil inválido.")
    if profile.get("schemaVersion") != 1 or profile.get("questionnaireVersion") != 1:
        raise ValueError("Versão de perfil não suportada.")
    profile_id = _require_str(profile.get("id"), "profile.id", max_len=64)
    if profile.get("completed") is not True:
        raise ValueError("Perfil incompleto.")
    answers = profile.get("answers")
    if not isinstance(answers, dict) or set(answers) != set(PROFILE_OPTIONS):
        raise ValueError("Respostas de perfil incompletas ou desconhecidas.")
    cleaned_answers = {}
    for key, allowed in PROFILE_OPTIONS.items():
        value = answers.get(key)
        if not isinstance(value, str) or value not in allowed:
            raise ValueError("Opção de perfil inválida.")
        cleaned_answers[key] = value

    usage = payload.get("usageSnapshot")
    cleaned_usage = None
    if usage is not None:
        if not isinstance(usage, dict):
            raise ValueError("Snapshot de uso inválido.")
        status = usage.get("status")
        if status not in USAGE_STATUSES:
            raise ValueError("Status de uso inválido.")
        cleaned_usage = {
            "id": _require_str(usage.get("id"), "usageSnapshot.id", max_len=64),
            "status": status,
            "zoneId": _require_str(usage.get("zoneId"), "usageSnapshot.zoneId", max_len=64),
        }
        for optional in ("requestedStart", "requestedEnd", "collectedAt", "message"):
            value = usage.get(optional)
            if value is None:
                continue
            cleaned_usage[optional] = _require_str(value, f"usageSnapshot.{optional}", max_len=128)
        # Resumo agregado opcional; lista completa de apps instalados não é aceita aqui.
        summary = usage.get("summary")
        if summary is not None:
            if not isinstance(summary, dict):
                raise ValueError("Resumo de uso inválido.")
            apps = summary.get("apps")
            if apps is not None:
                if not isinstance(apps, list) or len(apps) > 30:
                    raise ValueError("Resumo de apps excede o limite.")
                cleaned_apps = []
                for item in apps:
                    if not isinstance(item, dict):
                        raise ValueError("Item de app inválido.")
                    pkg = _require_str(item.get("packageName"), "packageName", max_len=256)
                    name = _require_str(item.get("appName"), "appName", max_len=256)
                    ms = item.get("foregroundTimeMs")
                    if type(ms) is not int or ms < 0 or ms > 7 * 24 * 3600 * 1000:
                        raise ValueError("Duração de app inválida.")
                    cleaned_apps.append({
                        "packageName": pkg, "appName": name, "foregroundTimeMs": ms,
                    })
                cleaned_usage["summary"] = {"apps": cleaned_apps}

    # Campos de identidade no corpo são rejeitados para evitar spoofing.
    for forbidden in ("uid", "userId", "email", "firebaseUid"):
        if forbidden in payload:
            raise ValueError("Identidade deve vir apenas do token.")

    return {
        "requestId": request_id,
        "profile": {
            "id": profile_id,
            "schemaVersion": 1,
            "questionnaireVersion": 1,
            "completed": True,
            "answers": cleaned_answers,
        },
        "usageSnapshot": cleaned_usage,
        "remoteAnalysisConsent": True,
    }


def build_initial_recommendations_response(validated, *, subject_uid=None, generated_at_iso):
    """Envelope estável para o app. Sem sugestões fabricadas enquanto a pipeline não existe."""
    usage = validated.get("usageSnapshot")
    usage_ready = isinstance(usage, dict) and usage.get("status") == "READY"
    reason = "agent_pipeline_not_connected"
    if usage is None or not usage_ready:
        # Perfil-only pode ser analisado no futuro; hoje a rota ainda não gera cards.
        reason = "usage_not_ready_and_agent_pipeline_not_connected" if not usage_ready else reason
    return {
        "requestId": validated["requestId"],
        "profileId": validated["profile"]["id"],
        "usageSnapshotId": usage.get("id") if isinstance(usage, dict) else None,
        "subjectPresent": bool(subject_uid),
        "status": "unavailable",
        "reason_code": reason,
        "generatedAt": generated_at_iso,
        "suggestions": [],
        "echo": {
            "profileAnswers": deepcopy(validated["profile"]["answers"]),
            "usageStatus": usage.get("status") if isinstance(usage, dict) else None,
        },
    }
