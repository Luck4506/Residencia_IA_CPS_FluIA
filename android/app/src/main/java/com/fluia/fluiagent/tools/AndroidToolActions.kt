package com.fluia.fluiagent.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.fluia.fluiagent.MainActivity
import com.fluia.fluiagent.R
import com.fluia.fluiagent.focus.FocusStore
import com.fluia.fluiagent.usage.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/** Implementações reais compartilhadas pela tela técnica e pela ponte externa. */
class AndroidToolActions(context: Context, private val clock: Clock = Clock.systemUTC()) : ToolActions {
    private val appContext = context.applicationContext

    override fun notify(message: String, priority: String, app: String?): JSONObject {
        val manager = appContext.getSystemService(NotificationManager::class.java)
        val importance = when (priority) {
            "baixa" -> NotificationManager.IMPORTANCE_LOW
            "alta" -> NotificationManager.IMPORTANCE_HIGH
            else -> NotificationManager.IMPORTANCE_DEFAULT
        }
        // Canais separados: Android não permite alterar importância de canal já criado.
        val channel = "agent_tools_$priority"
        manager.createNotificationChannel(NotificationChannel(channel, "Agente · $priority", importance))
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled() ||
            manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) {
            throw ToolUnavailable("Notificações desativadas. Autorize nas configurações do FluIA.")
        }
        val open = PendingIntent.getActivity(appContext, 0, Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val id = nextNotification.incrementAndGet()
        val notification = NotificationCompat.Builder(appContext, channel)
            .setSmallIcon(R.drawable.ic_fluia_notification).setContentTitle("FluIA · agente de ação")
            .setContentText(message).setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(when (priority) {
                "alta" -> NotificationCompat.PRIORITY_HIGH
                "baixa" -> NotificationCompat.PRIORITY_LOW
                else -> NotificationCompat.PRIORITY_DEFAULT
            })
            .setSubText(app).setContentIntent(open).setAutoCancel(true).build()
        manager.notify(id, notification)
        // Aceita pelo sistema não comprova que o usuário viu (DND/canais podem silenciar).
        return JSONObject().put("status", "enviada").put("mensagem", message)
            .put("prioridade", priority).put("aplicativo_alvo", app ?: JSONObject.NULL)
            .put("horario_envio", clock.instant().toString()).put("notification_id", id)
            .put("entrega", "publicada_no_android_visualizacao_nao_confirmada")
    }

    override fun tasks(category: String): JSONObject {
        val state = FocusStore.get(appContext).state.value
        if (state.error != null) throw ToolUnavailable("Configuração local indisponível; confira a sessão de foco.")
        val tasks = JSONArray()
        // Há somente um objetivo configurável neste MVP; não inventa agenda pessoal.
        if (state.configSaved && category in setOf("todas", "estudo")) {
            tasks.put(JSONObject().put("id", "objetivo-estudo-local").put("titulo", state.config.objective)
                .put("categoria", "estudo").put("tempo_estimado_minutos", state.config.durationMinutes)
                .put("concluida", JSONObject.NULL))
        }
        return JSONObject().put("total_encontradas", tasks.length()).put("categoria_filtrada", category)
            .put("tarefas", tasks).put("origem", "objetivo_configurado_no_android")
            .put("aviso", "O MVP lista o objetivo salvo como atividade; não possui agenda nem confirmação de conclusão.")
    }

    override fun history(app: String, days: Int): JSONObject {
        val repository = AndroidUsageRepository(appContext)
        val zone = ZoneId.systemDefault()
        val today = clock.instant().atZone(zone).toLocalDate()
        val details = JSONArray()
        val minutes = mutableListOf<Double>()
        // Dias civis completos anteriores a hoje. As consultas Android são agregadas
        // e podem expandir os limites; registros ausentes não viram zeros inventados.
        for (offset in 1..days) {
            val date = today.minusDays(offset.toLong())
            val period = UsagePeriod(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant())
            val report = when (val result = repository.queryUsage(period)) {
                is UsageResult.Success -> result.report
                UsageResult.AccessDenied -> throw ToolUnavailable("Autorize o acesso ao uso no Android para consultar histórico.")
                is UsageResult.Failure -> throw ToolUnavailable(result.message)
            }
            val record = report.apps.firstOrNull { it.packageName == app }
            val value = record?.foregroundTimeMs?.div(60_000.0)
            if (value != null) minutes += value
            details.put(JSONObject().put("dia", date.toString()).put("minutos", value ?: JSONObject.NULL)
                .put("meta_atingida", JSONObject.NULL).put("registro_retornado", value != null))
        }
        return JSONObject().put("aplicativo", app).put("periodo_analisado_dias", days)
            .put("media_diaria_minutos", if (minutes.size == days) minutes.average() else JSONObject.NULL)
            .put("limite_atual_meta_minutos", JSONObject.NULL).put("dias_acima_da_meta", JSONObject.NULL)
            .put("detalhes_ultimos_dias", details).put("fuso", zone.id)
            .put("origem", "android_usage_stats").put("precisao", "agregados_android_cobertura_desconhecida")
            .put("aviso", "Dias completos anteriores a hoje. Sem meta diária por app; limite da sessão não é meta diária. null não significa uso zero.")
    }

    companion object { private val nextNotification = AtomicInteger(2000) }
}
