package com.fluia.fluiagent.goals

import java.time.LocalTime
import java.time.ZonedDateTime

/** A janela noturna começa na hora escolhida e termina oito horas depois. */
internal fun bedtimeWindow(now: ZonedDateTime, bedtime: LocalTime): Pair<ZonedDateTime, ZonedDateTime>? {
    var start = now.toLocalDate().atTime(bedtime).atZone(now.zone)
    if (now.isBefore(start)) start = start.minusDays(1)
    val end = start.plusHours(8)
    return if (now.isBefore(end)) start to end else null
}

/** Não conclui que a pessoa dormiu ou deixou de dormir; apenas compara uso observado. */
internal fun bedtimeExceeded(usageMs: Long, graceMinutes: Int): Boolean =
    usageMs >= graceMinutes * 60_000L

internal fun dailyGoalExceeded(usageMs: Long, goalMinutes: Int): Boolean =
    usageMs > goalMinutes * 60_000L
