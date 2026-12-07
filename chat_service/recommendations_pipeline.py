"""Orquestra Analista → Ação/RAG → revisão para recomendações iniciais e de sessão.

Não executa tools no dispositivo. Usa o payload já coletado pelo app.
Orientação de onboarding não exige excesso confirmado; alerta de sessão sim.
"""
from __future__ import annotations

from copy import deepcopy
from datetime import datetime
from analyst_input import prepare_analyst_input
from pathlib import Path
import sys
import json
import re
import time
from uuid import uuid4

from recommendations_contract import build_initial_recommendations_response

_ROOT = Path(__file__).resolve().parents[1] / "rag_agente_acao"
if str(_ROOT) not in sys.path:
    sys.path.insert(0, str(_ROOT))

def _logged_call(diagnostic_id, stage, model, operation):
    """Log técnico por etapa; nunca inclui argumentos, perfil, prompt ou resposta."""
    started = time.monotonic()
    fields = {"event": "fluia_recommendation", "diagnostic_id": diagnostic_id,
              "stage": stage, "model": model if isinstance(model, str) and
              re.fullmatch(r"(?:gemini-|qwen|llama)[a-zA-Z0-9.:/_-]{1,80}", model) else "unknown"}
    try:
        result = operation()
    except Exception as error:
        from gemini_client import SAFE_RPC_CODES
        reason = getattr(error, "reason_code", "service_error")
        safe = {"timeout", "network_error", "tls_error", "schema_invalid", "invalid_json",
                "empty_response", "no_candidates", "response_too_large", "upstream_error"}
        safe.update(f"http_{code}" for code in (400, 401, 403, 404, 429, 500, 502, 503, 504))
        safe.update(f"http_{code}:{rpc}" for code in (400, 401, 403, 404, 429, 500, 502, 503, 504)
                    for rpc in SAFE_RPC_CODES)
        fields.update(outcome="error", reason=reason if isinstance(reason, str) and reason in safe else "service_error")
        raise
    else:
        fields.update(outcome="ok")
        return result
    finally:
        fields["duration_ms"] = int((time.monotonic() - started) * 1000)
        print(json.dumps(fields), file=sys.stderr, flush=True)


ANSWER_LABELS = {
    "interruption_period": {
        "study_work": "interrupções durante estudo ou trabalho",
        "bedtime": "interrupções à noite antes de dormir",
        "breaks": "interrupções nos intervalos do dia",
        "unknown": "momento de interrupção ainda indefinido",
    },
    "priority": {
        "study": "mais foco para estudar",
        "work": "mais foco no trabalho",
        "night": "reduzir o uso à noite",
        "intentional": "reduzir aberturas por impulso",
        "understand": "entender os hábitos de uso",
    },
    "essential_use": {
        "study": "manter o celular disponível para estudo",
        "work": "manter o celular disponível para trabalho",
        "care": "manter comunicação e cuidado de outras pessoas",
        "none": "sem atividade essencial específica",
        "later": "definir uso essencial depois",
    },
    "impulse_frequency": {
        "rarely": "aberturas sem plano são raras",
        "sometimes": "aberturas sem plano acontecem às vezes",
        "often": "aberturas sem plano são frequentes",
        "unknown": "frequência de impulso ainda indefinida",
    },
    "support_type": {
        "goal": "prefere lembrete do objetivo",
        "break": "prefere sugestão de pausa",
        "organize": "prefere dica para organizar o uso",
        "information": "prefere apenas informações sobre o uso",
    },
    "availability": {
        "reachable": "precisa permanecer disponível para contatos importantes",
        "apps": "precisa manter apps de estudo ou trabalho acessíveis",
        "none": "sem necessidade específica declarada",
        "later": "definir necessidades depois",
    },
    "notification_preference": {
        "cards": "acompanhar sugestões só no aplicativo",
        "notifications": "também gostaria de notificações",
        "later": "decidir avisos depois",
    },
}

ONBOARDING_RULES = """
Contexto: recomendação inicial de bem-estar digital após questionário.
Isto é orientação educativa, NÃO alerta por excesso confirmado nem diagnóstico clínico.
Use apenas os fatos do perfil e do resumo de uso enviados; não invente minutos, apps ou metas.
Não execute ações no aparelho: ferramenta_solicitada deve permanecer null neste fluxo.
Se fizer sentido sugerir configurar meta diária, explique isso na justificativa sem afirmar que já alterou.
Responda em português, em segunda pessoa, com uma estratégia concreta e breve.
"""


def build_onboarding_facts(validated: dict) -> dict:
    """Fatos determinísticos a partir do payload; sem mocks de perfil da POC."""
    answers = validated["profile"]["answers"]
    usage = validated.get("usageSnapshot")
    objectives = [
        ANSWER_LABELS["priority"][answers["priority"]],
        ANSWER_LABELS["support_type"][answers["support_type"]],
    ]
    constraints = [
        ANSWER_LABELS["essential_use"][answers["essential_use"]],
        ANSWER_LABELS["availability"][answers["availability"]],
        ANSWER_LABELS["notification_preference"][answers["notification_preference"]],
    ]
    usage_quality = "absent"
    top_apps = []
    if isinstance(usage, dict):
        usage_quality = usage.get("status", "absent").lower()
        apps = ((usage.get("summary") or {}).get("apps") or [])
        top_apps = [
            {
                "appName": app["appName"],
                "packageName": app["packageName"],
                "foregroundTimeMs": app["foregroundTimeMs"],
            }
            for app in apps[:10] if usage_quality == "ready"
        ]
    return {
        "scope": "onboarding_initial",
        "kind": "orientation",
        "forward": True,
        "profile_id": validated["profile"]["id"],
        "answers": deepcopy(answers),
        "objectives": objectives,
        "constraints": constraints,
        "context_notes": [
            ANSWER_LABELS["interruption_period"][answers["interruption_period"]],
            ANSWER_LABELS["impulse_frequency"][answers["impulse_frequency"]],
        ],
        "usage_quality": usage_quality,
        # Preserva a janela histórica: um resumo semanal não é uso de hoje.
        "usage_window": {
            key: usage.get(key) for key in ("requestedStart", "requestedEnd", "collectedAt", "zoneId")
        } if isinstance(usage, dict) else None,
        "top_apps": top_apps,
        "usage_snapshot_id": usage.get("id") if isinstance(usage, dict) else None,
    }


def analyst_synthesize_onboarding(facts: dict) -> dict:
    """Analista etapa 1: síntese factual em Python (sem inventar telemetria)."""
    lines = [
        "Orientação inicial com base no perfil declarado pelo usuário.",
        "Objetivos: " + "; ".join(facts["objectives"]) + ".",
        "Restrições a respeitar: " + "; ".join(facts["constraints"]) + ".",
        "Contexto: " + "; ".join(facts["context_notes"]) + ".",
    ]
    quality = facts["usage_quality"]
    if quality == "ready":
        window = facts["usage_window"] or {}
        lines.append(
            f"Janela histórica: {window.get('requestedStart')} até {window.get('requestedEnd')}; "
            f"coletada em {window.get('collectedAt')}. Não descrever como uso atual ou diário."
        )
    if quality == "ready" and facts["top_apps"]:
        apps = ", ".join(
            f'{app["appName"]} ({app["foregroundTimeMs"] // 60000} min observados)'
            for app in facts["top_apps"][:3]
        )
        lines.append(
            "Há resumo de uso autorizado no aparelho (agregado, não exato). Principais apps: "
            + apps + "."
        )
    elif quality == "ready":
        lines.append("Há snapshot de uso autorizado, porém sem apps com tempo observado na janela.")
    elif quality in {"access_denied", "denied"}:
        lines.append("Uso indisponível por falta de acesso; orientar só com o perfil declarado.")
    else:
        lines.append("Uso ausente ou indisponível; orientar só com o perfil declarado.")
    lines.append(
        "Encaminhar ao Agente de Ação para proposta educativa com RAG. "
        "Não tratar como excesso confirmado de sessão."
    )
    return {
        "status": "confirmado",
        "kind": "orientation",
        "texto": "\n".join(lines),
        "encaminhamento": "avaliar_proposta",
    }


def _map_action_target(answers: dict, decision) -> tuple[str | None, dict | None, dict | None]:
    """Atalhos configuráveis no app; tools viram proposta, não execução."""
    tool = getattr(decision, "ferramenta_solicitada", None)
    params = getattr(decision, "parametros_ferramenta", None) or {}
    text = " ".join(
        part for part in (
            getattr(decision, "estrategia_selecionada", None) or "",
            getattr(decision, "justificativa", None) or "",
        )
    ).casefold()
    proposed_tool = None
    if tool == "enviar_notificacao":
        proposed_tool = {
            "name": "enviar_notificacao",
            "parameters": {
                "mensagem": params.get("mensagem") or (getattr(decision, "justificativa", None) or "")[:180],
                "prioridade": params.get("prioridade") or "media",
            },
        }
    # CHUNK 03 desta base trata de configurar alertas, não de enviar outro aviso.
    reference = (getattr(decision, "chunk_referencia", None) or "").strip().upper()
    if reference in {"CHUNK 03", "CHUNK 3", "03", "3"}:
        return "NOTIFICATION_SETTINGS", None, None
    action_target = None
    if any(token in text for token in ("meta", "objetivo diário", "limite diário")) or answers.get(
        "support_type"
    ) == "goal":
        action_target = "GOALS"
    apply_config = None
    # O questionário não define minutos: abrir Metas preserva a escolha do usuário.
    return action_target, proposed_tool, apply_config


def review_action_proposal(decision, chunk_ids: list[str], *, orientation: bool) -> dict:
    """Validação estrutural de citações; não equivale a revisão semântica do analista."""
    ids = set(chunk_ids)
    justificativa = (getattr(decision, "justificativa", None) or "").strip()
    estrategia = getattr(decision, "estrategia_selecionada", None)
    referencia = getattr(decision, "chunk_referencia", None)
    if not justificativa:
        return {"decisao": "recusada", "codigo": "sugestao_ausente",
                "justificativa": "A proposta do Agente de Ação está vazia."}
    if estrategia and not referencia:
        return {"decisao": "recusada", "codigo": "estrategia_sem_referencia",
                "justificativa": "Estratégia sem trecho recuperado nesta rodada."}
    if referencia is not None and referencia not in ids:
        return {"decisao": "recusada", "codigo": "fundamentacao_insuficiente",
                "justificativa": "A citação não pertence aos trechos recuperados."}
    if not orientation and not estrategia:
        return {"decisao": "recusada", "codigo": "diagnostico_sem_indicacao",
                "justificativa": "Sem estratégia pertinente para o alerta."}
    if not estrategia and not referencia:
        # Abstenção honesta: sem card inventado.
        return {"decisao": "recusada", "codigo": "sem_evidencia_pertinente",
                "justificativa": justificativa}
    return {
        "decisao": "aceita",
        "codigo": "proposta_aprovada",
        "justificativa": "Referência encontrada na base recuperada; fidelidade semântica ainda não validada.",
    }


def review_with_analyst(decision, facts, chunks, motor, *, orientation, diagnostic_id=None):
    """Estrutura primeiro; depois uma chamada independente de revisão ao Analista."""
    structural = review_action_proposal(decision, [c.id for c in chunks], orientation=orientation)
    if structural["decisao"] != "aceita":
        return structural
    from agente.revisao_semantica import revisar_contexto_real

    def responder(prompt, dados, schema):
        # Reusa o provedor autorizado da Ação, sem compartilhar seu prompt/histórico.
        result = _logged_call(diagnostic_id, "review", motor.modelo_llm, lambda: motor.cliente.chat(
            model=motor.modelo_llm,
            messages=[{"role": "system", "content": prompt},
                      {"role": "user", "content": json.dumps(dados, ensure_ascii=False)}],
            format=schema, options={"temperature": 0, "num_ctx": 8192, "num_predict": 400},
            **({"think": False} if motor.modelo_llm.startswith("qwen3:") else {}),
        ))
        return json.loads(result["message"]["content"])

    return revisar_contexto_real(
        facts,
        {"estrategia": (decision.estrategia_selecionada or "Sugestão dos agentes").strip()[:120],
         "texto": decision.justificativa.strip()[:800],
         "referencia": decision.chunk_referencia,
         "ferramenta": getattr(decision, "ferramenta_solicitada", None)},
        [{"id": c.id, "texto": c.texto} for c in chunks], responder=responder,
    )


def _suggestion_from_decision(decision, facts: dict, chunk_ids: list[str], avaliacao: dict) -> dict:
    action_target, proposed_tool, apply_config = _map_action_target(facts["answers"], decision)
    title = (decision.estrategia_selecionada or "Sugestão dos agentes").strip()
    body = decision.justificativa.strip()
    return {
        "id": str(uuid4()),
        "title": title[:120],
        "body": body[:800],
        "motivo": avaliacao["justificativa"],
        "refs": chunk_ids,
        "chunkIds": [decision.chunk_referencia] if decision.chunk_referencia else [],
        "origin": "agents",
        "actionTarget": action_target,
        "proposedTool": proposed_tool,
        "applyConfig": apply_config,
        "kind": facts["kind"],
    }


def run_initial_recommendations(validated, *, agent, subject_uid=None, generated_at_iso: str) -> dict:
    """Pipeline completa. Falhas → unavailable explícito, nunca sugestão mockada."""
    base = build_initial_recommendations_response(
        validated, subject_uid=subject_uid, generated_at_iso=generated_at_iso,
    )
    # Remove reason legado do contrato estático.
    base.pop("reason_code", None)
    trace = uuid4().hex
    base["diagnosticId"] = trace
    retriever = getattr(agent, "retriever", None)
    motor = getattr(agent, "motor", None)
    if retriever is None or motor is None:
        base["status"] = "unavailable"
        base["reason_code"] = "rag_required"
        base["suggestions"] = []
        return base

    facts = build_onboarding_facts(validated)
    diagnosis = analyst_synthesize_onboarding(facts)
    try:
        from agente.modelos import DiagnosticoEntrada
        diagnostic = DiagnosticoEntrada(
            diagnostico_id=f"onboarding_{validated['requestId']}",
            diagnostico=diagnosis["texto"],
            evento_detectado={
                "tipo": "orientacao_inicial",
                "usage_quality": facts["usage_quality"],
                "top_apps": facts["top_apps"][:5],
            },
            objetivos_usuario=facts["objectives"],
            restricoes=facts["constraints"] + [
                "Não executar ferramentas no aparelho nesta etapa.",
                "Não alegar excesso de sessão sem monitor ativo.",
            ],
        )
        chunks = _logged_call(trace, "retrieval", getattr(agent, "health", {}).get("embedding_model"),
                              lambda: retriever.recuperar(diagnostic))
        if not chunks:
            base["status"] = "unavailable"
            base["reason_code"] = "rag_sem_resultados"
            base["suggestions"] = []
            return base
        formatados = None
        if hasattr(retriever, "formatar_para_prompt"):
            formatados = retriever.formatar_para_prompt(chunks)
        decision = _logged_call(trace, "generation", getattr(motor, "modelo_llm", None), lambda: motor.decidir(
            diagnostic, chunks, ferramentas=[], chunks_formatados_texto=formatados,
            instrucoes_requisicao=ONBOARDING_RULES,
        ))
    except Exception as err:
        reason = getattr(err, "reason_code", None) or "service_error"
        base["status"] = "unavailable"
        base["reason_code"] = str(reason)[:120]
        base["suggestions"] = []
        return base

    chunk_ids = [c.id for c in chunks]
    avaliacao = review_with_analyst(decision, facts, chunks, motor, orientation=True, diagnostic_id=trace)
    if avaliacao["decisao"] != "aceita":
        base["status"] = "unavailable"
        base["reason_code"] = avaliacao["codigo"]
        base["suggestions"] = []
        base["review"] = avaliacao
        return base

    suggestion = _suggestion_from_decision(decision, facts, chunk_ids, avaliacao)
    base["status"] = "ok"
    base["reason_code"] = None
    base["suggestions"] = [suggestion]
    base["review"] = avaliacao
    base["diagnosisKind"] = diagnosis["kind"]
    return base


def build_session_facts(payload: dict, *, now_ms: int) -> dict:
    """Fatos de sessão a partir do focus_context já validado pelo app."""
    context = payload["focus_context"]
    validation = prepare_analyst_input(context, now_ms=now_ms)
    session = context.get("session") or {}
    # A configuração atual pode ter mudado depois do início da sessão.
    configuration = session.get("configuration") or {}
    outside = session.get("outside_ms")
    limit = configuration.get("limite_distracao")
    exceeded = False
    if type(outside) is int and type(limit) is int and limit >= 0:
        exceeded = outside > limit * 60_000
    return {
        "scope": "focus_session",
        "kind": "session_alert" if exceeded else "session_status",
        "forward": exceeded and validation["status"] == "available",
        "reason": validation["reason"] or "session_without_excess",
        "objectives": [configuration["objetivo"]] if configuration.get("objetivo") else [],
        "constraints": [
            "Não alterar metas nem iniciar monitor automaticamente.",
            "Apps de foco são preferência local, não bloqueio remoto.",
        ],
        "answers": {},
        "usage_quality": "session_report",
        "top_apps": [],
        "session": {
            "outside_ms": outside,
            "limit_minutes": limit,
            "status": session.get("status"),
            "exceeded": exceeded,
        },
        "configuration": configuration,
    }


def run_session_recommendations(payload, *, agent, subject_uid=None, generated_at_iso: str) -> dict:
    """Alerta de sessão: só encaminha proposta quando o limite de distração foi cruzado."""
    request_id = payload["requestId"]
    trace = uuid4().hex
    envelope = {
        "requestId": request_id,
        "diagnosticId": trace,
        "profileId": None,
        "usageSnapshotId": None,
        "subjectPresent": bool(subject_uid),
        "status": "unavailable",
        "reason_code": "session_without_excess",
        "generatedAt": generated_at_iso,
        "suggestions": [],
        "echo": {"session": payload.get("focus_context", {}).get("session")},
    }
    retriever = getattr(agent, "retriever", None)
    motor = getattr(agent, "motor", None)
    if retriever is None or motor is None:
        envelope["reason_code"] = "rag_required"
        return envelope

    facts = build_session_facts(
        payload, now_ms=int(datetime.fromisoformat(generated_at_iso).timestamp() * 1000),
    )
    if not facts["forward"]:
        envelope["reason_code"] = facts["reason"]
        return envelope

    texto = (
        "Alerta de sessão de foco com distração acumulada acima do limiar configurado pelo usuário. "
        f"Objetivo: {facts['objectives'][0] if facts['objectives'] else 'não informado'}. "
        f"Fora do foco: {facts['session']['outside_ms']} ms; "
        f"limite: {facts['session']['limit_minutes']} min. "
        "Propor intervenção educativa com RAG; não executar tools."
    )
    try:
        from agente.modelos import DiagnosticoEntrada
        diagnostic = DiagnosticoEntrada(
            diagnostico_id=f"session_{request_id}",
            diagnostico=texto,
            evento_detectado={"tipo": "limite_distracao_sessao", **facts["session"]},
            objetivos_usuario=facts["objectives"],
            restricoes=facts["constraints"],
        )
        chunks = _logged_call(trace, "retrieval", getattr(agent, "health", {}).get("embedding_model"),
                              lambda: retriever.recuperar(diagnostic))
        if not chunks:
            envelope["reason_code"] = "rag_sem_resultados"
            return envelope
        formatados = retriever.formatar_para_prompt(chunks) if hasattr(retriever, "formatar_para_prompt") else None
        decision = _logged_call(trace, "generation", getattr(motor, "modelo_llm", None), lambda: motor.decidir(
            diagnostic, chunks, ferramentas=[], chunks_formatados_texto=formatados,
            instrucoes_requisicao="Alerta de sessão: proponha pausa ou retomada; ferramenta_solicitada=null."))
    except Exception as err:
        envelope["reason_code"] = str(getattr(err, "reason_code", "service_error"))[:120]
        return envelope

    chunk_ids = [c.id for c in chunks]
    avaliacao = review_with_analyst(decision, facts, chunks, motor, orientation=False, diagnostic_id=trace)
    if avaliacao["decisao"] != "aceita":
        envelope["reason_code"] = avaliacao["codigo"]
        envelope["review"] = avaliacao
        return envelope

    suggestion = _suggestion_from_decision(decision, facts, chunk_ids, avaliacao)
    envelope["status"] = "ok"
    envelope["reason_code"] = None
    envelope["suggestions"] = [suggestion]
    envelope["review"] = avaliacao
    return envelope
