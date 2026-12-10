"""Contrato de recomendações iniciais (perfil + snapshot) e de sessão.

Valida o payload do app. A orquestração Analista→Ação fica em recommendations_pipeline.
"""
from copy import deepcopy

from focus_context import validate_context

# Alinhado a android/.../profile/UserProfile.kt (questionnaireVersion 1 e 2).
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
    version = profile.get("schemaVersion")
    if type(version) is not int or version not in (1, 2) or profile.get("questionnaireVersion") != version:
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
        values = [value] if version == 1 else value
        if (not isinstance(values, list) or not values or len(values) > len(allowed)
                or any(not isinstance(item, str) or item not in allowed for item in values)
                or len(set(values)) != len(values)):
            raise ValueError("Opção de perfil inválida.")
        if len(values) > 1 and (key in {"impulse_frequency", "notification_preference"}
                               or set(values) & {"unknown", "none", "later", "information"}):
            raise ValueError("Opções de perfil incompatíveis.")
        # Mantém o contrato v1 para clientes antigos; o analista aceita ambos.
        cleaned_answers[key] = value if version == 1 else list(values)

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
            "schemaVersion": version,
            "questionnaireVersion": version,
            "completed": True,
            "answers": cleaned_answers,
        },
        "usageSnapshot": cleaned_usage,
        "remoteAnalysisConsent": True,
    }


def build_initial_recommendations_response(validated, *, subject_uid=None, generated_at_iso):
    """Envelope base estável; a pipeline preenche status/suggestions."""
    usage = validated.get("usageSnapshot")
    return {
        "requestId": validated["requestId"],
        "profileId": validated["profile"]["id"],
        "usageSnapshotId": usage.get("id") if isinstance(usage, dict) else None,
        "subjectPresent": bool(subject_uid),
        "status": "unavailable",
        "reason_code": "pending_pipeline",
        "generatedAt": generated_at_iso,
        "suggestions": [],
        "echo": {
            "profileAnswers": deepcopy(validated["profile"]["answers"]),
            "usageStatus": usage.get("status") if isinstance(usage, dict) else None,
        },
    }


def validate_session_recommendations_request(payload):
    """Sessão de foco: consentimento + focus_context; identidade só no token."""
    if not isinstance(payload, dict):
        raise ValueError("Payload inválido.")
    request_id = _require_str(payload.get("requestId"), "requestId", max_len=64)
    if payload.get("remoteAnalysisConsent") is not True:
        raise ValueError("Consentimento de análise remota ausente.")
    for forbidden in ("uid", "userId", "email", "firebaseUid"):
        if forbidden in payload:
            raise ValueError("Identidade deve vir apenas do token.")
    context = validate_context(payload.get("focus_context"))
    if context is None:
        raise ValueError("Contexto de foco ausente.")
    return {
        "requestId": request_id,
        "remoteAnalysisConsent": True,
        "focus_context": context,
    }
