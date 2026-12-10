package com.fluia.fluiagent.localdemo

import android.content.Context
import com.fluia.fluiagent.focus.FocusEvent
import com.fluia.fluiagent.focus.FocusEventReader
import com.fluia.fluiagent.focus.FocusSession
import com.fluia.fluiagent.localdemo.monitor.FOCUS_RECOMMENDATION
import com.fluia.fluiagent.localdemo.monitor.approvedLocalCard
import com.fluia.fluiagent.localdemo.monitor.localAutomaticResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

internal const val FOCUS_KIND = "monitor_foco"

internal class LocalFocusAnalysis(private val context: Context) {
    private val client = LocalDemoClient(context)
    private val attempts = context.getSharedPreferences("local_focus_analysis", Context.MODE_PRIVATE)
    private val reader = FocusEventReader(context)

    suspend fun observe(session: FocusSession, neutral: Set<String>, current: () -> FocusSession?) {
        val auth = LocalAdvice.authorization ?: return
        val zone = ZoneId.systemDefault()
        if (!LocalAdvice.eligible(context, auth) || !client.paired() ||
            attempts.getString("session", null) == session.id
        ) return
        try {
            val initial = stillDistracting(session, neutral, current) ?: return
            if (!LocalAdvice.eligible(context, auth)) return
            check(attempts.edit().putString("session", session.id).commit())
            val json = JSONObject()
                .put("requestId", session.id)
                .put("consentimento_envio", true)
                .put("fuso", zone.id)
                .put("inicio", Instant.ofEpochMilli(session.startMs).toString())
                .put("observado_ate", Instant.ofEpochMilli(session.updatedMs).toString())
                .put("fim_planejado", Instant.ofEpochMilli(session.endMs).toString())
                .put("fora_do_foco_ms", session.outsideMs)
                .put("limite_min", session.config.distractionLimitMinutes)
                .put("eventos", session.eventCount)
            SignalInputs.addPielot(context, auth, json, session.updatedMs, zone)
            currentCoroutineContext().ensureActive()
            if (!LocalAdvice.eligible(context, auth) || zone != ZoneId.systemDefault()) return
            val response = client.analyze(FOCUS_RECOMMENDATION, auth.profile, json)
            currentCoroutineContext().ensureActive()
            val card = localAutomaticResponse(response, session.id).approvedLocalCard(FOCUS_KIND) ?: return
            if (zone != ZoneId.systemDefault() || !LocalAdvice.eligible(context, auth) ||
                !focusContinues(initial, stillDistracting(session, neutral, current))
            ) return
            LocalAdvice.publish(context, auth, card)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A medição e o serviço de foco continuam quando a ponte está indisponível.
        }
    }

    private fun stillDistracting(
        session: FocusSession, neutral: Set<String>, current: () -> FocusSession?,
    ): FocusEvent? {
        val active = current()?.takeIf { it.id == session.id && it.status == "ativo" } ?: return null
        val now = System.currentTimeMillis()
        if (now >= active.endMs || !LocalAdvice.screenAvailable(context)) return null
        val events = reader.read(active.startMs, now)
        var foreground: FocusEvent? = null
        for (event in events) when (event.kind) {
            FocusEvent.Kind.RESUME -> if (event.packageName != foreground?.packageName) foreground = event
            FocusEvent.Kind.PAUSE -> if (event.packageName == foreground?.packageName) foreground = null
            FocusEvent.Kind.RESET -> foreground = null
        }
        return foreground?.takeIf {
            val pkg = it.packageName
            pkg != null && pkg !in neutral && pkg !in active.config.allowedPackages
        }
    }
}

internal fun focusContinues(initial: FocusEvent, latest: FocusEvent?) = initial == latest
