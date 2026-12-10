package com.fluia.fluiagent.localdemo

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.localdemo.monitor.LocalMonitor
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val PIELOT_DAY_SETTLE_MS = 120_000L

/** Só datas e totais verificados entram no JSON dos dois gatilhos. */
internal object SignalInputs {
    private const val PROOF = "cobertura:"
    private val inFlight = mutableSetOf<Triple<String, ZoneId, LocalDate>>()

    private fun totals(context: Context) =
        context.getSharedPreferences("pielot_daily", Context.MODE_PRIVATE)

    fun authorized(context: Context, auth: LocalAuthorization): Boolean =
        BuildConfig.LOCAL_DEMO && LocalAdvice.authorization === auth &&
            auth.settings.analyze && auth.settings.pielot && LocalMonitor.usageGranted(context)

    private fun SharedPreferences.matches(auth: LocalAuthorization) =
        getString("profile", null) == auth.profile

    private fun key(zone: ZoneId, date: LocalDate) = "${zone.id}|$date"

    private fun SharedPreferences.total(zone: ZoneId, date: LocalDate): Long? {
        val current = getLong(key(zone, date), -1)
        if (current in 0..MAX_PIELOT_MS) return current
        // Totais da coleta anterior continuam válidos no fuso em que foram calculados.
        if (getString("zone", null) != zone.id) return null
        return getLong(date.toString(), -1).takeIf { it in 0..MAX_PIELOT_MS }
    }

    @Synchronized
    fun recordCoverage(context: Context, auth: LocalAuthorization, zone: ZoneId, proof: DeviceDay) {
        if (!authorized(context, auth) || zone != ZoneId.systemDefault() ||
            proof.valueMs !in 0..MAX_PIELOT_MS
        ) return
        val prefs = totals(context)
        val key = PROOF + key(zone, proof.date)
        val editor = prefs.edit()
        if (prefs.matches(auth)) {
            if (prefs.total(zone, proof.date) != null || prefs.contains(key)) return
            val oldest = proof.date.minusDays(6).toString()
            for (stored in prefs.all.keys) {
                val date = stored.substringAfterLast('|')
                if (date.length == 10 && date < oldest) editor.remove(stored)
            }
        } else {
            editor.clear().putString("profile", auth.profile)
        }
        // Nunca persiste timestamps ou uma sequência de eventos.
        val summary = JSONObject().put("inicio", proof.initial.name).put("fim", proof.closing.name)
            .put("contagem", proof.eventCount).put("total", proof.valueMs)
        editor.putString(key, summary.toString()).commit()
    }

    @Synchronized
    fun clear(context: Context) {
        totals(context).edit().clear().commit()
    }

    fun recover(
        context: Context, auth: LocalAuthorization, zone: ZoneId, last: LocalDate, now: Long,
        read: (Long, Long) -> List<ScreenObservation> = { start, end -> replayScreenEvents(context, start, end) },
    ) {
        if (Build.VERSION.SDK_INT < 28 || !authorized(context, auth) || zone != ZoneId.systemDefault()) return
        val prefs = totals(context)
        for (offset in 0L..6L) {
            val date = last.minusDays(offset)
            val end = date.plusDays(1).startMs(zone)
            if (now - end < PIELOT_DAY_SETTLE_MS) continue
            val dayKey = key(zone, date)
            val key = PROOF + dayKey
            val attempt = Triple(auth.profile, zone, date)
            val summary = synchronized(this) {
                if (!authorized(context, auth) || zone != ZoneId.systemDefault()) return
                if (prefs.matches(auth) && prefs.total(zone, date) == null && attempt !in inFlight) {
                    prefs.getString(key, null)?.also { inFlight.add(attempt) }
                } else null
            } ?: continue
            val value = runCatching {
                val json = JSONObject(summary)
                val proof = DeviceDay(date, ScreenState.valueOf(json.getString("inicio")),
                    ScreenState.valueOf(json.getString("fim")), json.getInt("contagem"), json.getLong("total"))
                proof.verify(zone, read(date.startMs(zone), end))
            }.getOrNull()
            synchronized(this) {
                inFlight.remove(attempt)
                if (!authorized(context, auth) || zone != ZoneId.systemDefault()) return
                if (prefs.matches(auth) && prefs.getString(key, null) == summary) {
                    // Uma leitura atrasada, truncada, incoerente ou indisponível deixa a data ausente.
                    val editor = prefs.edit().remove(key)
                    if (value != null && prefs.total(zone, date) == null) editor.putLong(dayKey, value)
                    editor.commit()
                }
            }
        }
    }

    fun addPielot(context: Context, auth: LocalAuthorization, payload: JSONObject, observedAt: Long, zone: ZoneId) {
        if (!authorized(context, auth) || zone != ZoneId.systemDefault()) return
        val last = Instant.ofEpochMilli(observedAt).atZone(zone).toLocalDate().minusDays(1)
        recover(context, auth, zone, last, System.currentTimeMillis())
        synchronized(this) {
            if (!authorized(context, auth) || zone != ZoneId.systemDefault()) return
            val prefs = totals(context)
            val matching = prefs.matches(auth)
            val input = if (Build.VERSION.SDK_INT >= 28) pielotHistory(last) { date ->
                if (matching) prefs.total(zone, date) else null
            } else JSONObject().put("status", "indisponivel")
            payload.put("pielot_android", input)
        }
    }
}

internal fun pielotHistory(last: LocalDate, total: (LocalDate) -> Long?): JSONObject {
    val history = JSONArray()
    for (offset in 6L downTo 0L) {
        val date = last.minusDays(offset)
        val ms = total(date)
        history.put(JSONObject().put("data", date.toString())
            .put("uso_total_minutos", if (ms == null) JSONObject.NULL else ms / 60_000.0))
    }
    return JSONObject().put("historico", history)
}
