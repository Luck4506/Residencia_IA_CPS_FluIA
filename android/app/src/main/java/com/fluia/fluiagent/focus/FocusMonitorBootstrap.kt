package com.fluia.fluiagent.focus

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Sobe o monitor ao abrir o app. A validação de distração só começa depois
 * que a pessoa arma objetivo, tempo e apps em Metas ([FocusState.validationArmed]).
 */
object FocusMonitorBootstrap {
    fun ensureChannels(context: Context) {
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        notifications.createNotificationChannel(
            NotificationChannel("focus_monitor", "Sessão de foco", NotificationManager.IMPORTANCE_LOW),
        )
        notifications.deleteNotificationChannel("focus_alert")
        notifications.createNotificationChannel(
            NotificationChannel(
                FocusMonitorService.ALERT_CHANNEL,
                "Avisos de foco",
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
    }

    fun canStartForeground(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannels(context)
        val monitor = manager.getNotificationChannel("focus_monitor")
        val alert = manager.getNotificationChannel(FocusMonitorService.ALERT_CHANNEL)
        return monitor?.importance != NotificationManager.IMPORTANCE_NONE &&
            alert?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Abertura do app: monitor em espera ou validação, conforme a meta de foco. */
    fun startOnAppOpen(context: Context) {
        if (!canStartForeground(context)) return
        val intent = Intent(context, FocusMonitorService::class.java)
            .setAction(FocusMonitorService.ENSURE)
        ContextCompat.startForegroundService(context, intent)
    }

    /** Após salvar/ativar a configuração em Metas. */
    fun requestValidation(context: Context) {
        if (!canStartForeground(context)) return
        val intent = Intent(context, FocusMonitorService::class.java)
            .setAction(FocusMonitorService.ENSURE)
        ContextCompat.startForegroundService(context, intent)
    }
}
