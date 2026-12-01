package com.fluia.fluiagent.focus

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.UserManager
import com.fluia.fluiagent.usage.UsageAccessChecker
import com.fluia.fluiagent.usage.UsageAccessStatus

/** Lê somente eventos da sessão autorizada, sem reaproveitar totais diários. */
class FocusEventReader(private val context: Context) {
    @Suppress("DEPRECATION") // Eventos 1/2 têm os mesmos significados nas APIs 26–28.
    fun read(start: Long, end: Long): List<FocusEvent> {
        check(UsageAccessChecker(context).checkAccess() == UsageAccessStatus.GRANTED) { "Acesso ao uso indisponível." }
        check(context.getSystemService(UserManager::class.java)?.isUserUnlocked == true)
        val stream = context.getSystemService(UsageStatsManager::class.java)?.queryEvents(start, end)
            ?: error("Eventos indisponíveis.")
        val events = mutableListOf<FocusEvent>()
        val event = UsageEvents.Event()
        while (stream.hasNextEvent()) {
            stream.getNextEvent(event)
            val resetScreen = Build.VERSION.SDK_INT >= 28 &&
                (event.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE || event.eventType == UsageEvents.Event.KEYGUARD_SHOWN)
            val resetDevice = Build.VERSION.SDK_INT >= 29 &&
                (event.eventType == UsageEvents.Event.DEVICE_SHUTDOWN || event.eventType == UsageEvents.Event.DEVICE_STARTUP)
            val kind = when {
                resetScreen || resetDevice -> FocusEvent.Kind.RESET
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND -> FocusEvent.Kind.RESUME
                event.eventType == UsageEvents.Event.MOVE_TO_BACKGROUND -> FocusEvent.Kind.PAUSE
                else -> null
            }
            if (kind != null) events += FocusEvent(event.timeStamp, event.packageName, kind)
        }
        // Revogação durante a leitura não é um relatório válido com zero uso.
        check(UsageAccessChecker(context).checkAccess() == UsageAccessStatus.GRANTED)
        return events
    }
}
