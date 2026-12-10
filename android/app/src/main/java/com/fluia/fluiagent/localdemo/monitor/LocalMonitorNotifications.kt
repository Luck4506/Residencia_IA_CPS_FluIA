package com.fluia.fluiagent.localdemo.monitor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.fluia.fluiagent.recommendations.BackgroundSessionAnalysis
import androidx.core.app.NotificationCompat
import com.fluia.fluiagent.localdemo.LocalAdvice
import com.fluia.fluiagent.BuildConfig
import com.fluia.fluiagent.MainActivity

internal class LocalMonitorNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val testLabel = if (BuildConfig.LOCAL_MONITOR_CHECK) "Teste · " else ""

    fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(MONITOR_CHANNEL, "Monitor do FluIA Local", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(REVIEW_CHANNEL, "Orientações locais", NotificationManager.IMPORTANCE_DEFAULT),
        )
        if (BuildConfig.LOCAL_SCENARIOS) manager.createNotificationChannel(
            NotificationChannel(SCENARIO_CHANNEL, "Orientações de cenários", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    fun ongoing() = NotificationCompat.Builder(context, MONITOR_CHANNEL)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("${testLabel}FluIA · monitor ativo")
        .setContentText(if (BuildConfig.LOCAL_MONITOR_CHECK) "Cadência reduzida de teste" else "Coleta periódica no aparelho")
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setContentIntent(openApp())
        .addAction(
            0, "Desligar",
            PendingIntent.getService(
                context, ONGOING, Intent(context, LocalUsageMonitorService::class.java).setAction(STOP_ACTION),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .build()

    fun notifyApproved(suggestionId: String, scope: String): Boolean {
        val scenario = scope == LocalAdvice.SCENARIO_SCOPE
        val channel = if (scenario) SCENARIO_CHANNEL else REVIEW_CHANNEL
        val notificationId = if (scenario) SCENARIO_REVIEW else REVIEW
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setData(Uri.parse("fluia://suggestion/${Uri.encode(suggestionId)}"))
            .putExtra(BackgroundSessionAnalysis.EXTRA_SCOPE, scope)
            .putExtra(BackgroundSessionAnalysis.EXTRA_SUGGESTION, suggestionId)
        val pending = PendingIntent.getActivity(
            context, notificationId, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            notificationId,
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("${if (scenario) "Cenários · " else testLabel}FluIA · orientação revisada")
                .setContentText("Abra o FluIA para ler.")
                .setContentIntent(pending)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    fun clearReview(scenario: Boolean = false) = manager.cancel(if (scenario) SCENARIO_REVIEW else REVIEW)

    private fun openApp() = PendingIntent.getActivity(
        context, ONGOING,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val MONITOR_CHANNEL = "fluia_local_monitor"
        private const val REVIEW_CHANNEL = "fluia_local_review"
        private const val SCENARIO_CHANNEL = "fluia_local_scenario_review"
        const val ONGOING = 1866
        const val REVIEW = 1867
        const val SCENARIO_REVIEW = 1868
        const val STOP_ACTION = "com.fluia.fluiagent.STOP_LOCAL_MONITOR"
    }
}
