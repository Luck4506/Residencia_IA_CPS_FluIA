package com.fluia.fluiagent.focus

import org.json.JSONObject

/** Snapshot mínimo no instante do envio: não exporta eventos nem uso por pacote. */
fun focusChatContext(state: FocusState, nowMs: Long, usageAllowed: Boolean): String {
    val json = JSONObject().put("schemaVersion", 1).put("captured_at_ms", nowMs)
        .put("configuration_saved", state.configSaved)
        .put("validation_armed", state.validationArmed)
        // O padrão inicial também é válido, independentemente do estado de persistência.
        .put("configuration", state.config.toJson(state.validationArmed))
        .put("usage_access", usageAllowed).put("read_error", state.error != null)
    // Revogação impede enviar até mesmo o resumo antigo persistido.
    val session = state.session?.takeIf { usageAllowed }
    json.put("session", session?.let {
        JSONObject().put("configuration", it.config.toJson()).put("status", it.status)
            .put("updated_at_ms", it.updatedMs).put("end_ms", it.endMs)
            .put("outside_ms", it.outsideMs).put("event_count", it.eventCount)
    } ?: JSONObject.NULL)
    return json.toString()
}
