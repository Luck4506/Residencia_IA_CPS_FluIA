package com.fluia.fluiagent.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fluia.fluiagent.ui.theme.minTouchHeight

internal fun usageSettingsIntents(packageName: String) = listOf(
    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")),
    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
)

internal fun notificationSettingsIntents(packageName: String) = listOf(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
)

/** Apenas navega: conceder acesso é uma decisão do usuário nas telas do sistema. */
internal fun openPermissionSettings(context: Context, intents: List<Intent>): Boolean =
    intents.any { intent ->
        try {
            context.startActivity(intent)
            true
        } catch (_: android.content.ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

@Composable
internal fun UsageAccessHelp() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    TextButton(onClick = { open = true }, modifier = Modifier.minTouchHeight()) {
        Text("Acesso ao uso bloqueado? Veja a ajuda")
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Acesso especial ao uso") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Esse acesso fica em Acesso especial → Acesso ao uso, separado da lista de permissões comuns.")
                Text("Se o Android mostrar ‘Configuração restrita’ ou ‘App was denied access’, ele aplicou uma proteção à instalação. O FluIA não pode liberá-la automaticamente.")
                Text("Se você reconhece a versão de teste enviada pela equipe e deseja autorizar: abra Informações do app → menu ⋮ → Permitir configurações restritas. Confirme no Android e depois volte ao Acesso ao uso para habilitar FluIA.")
                Text("Os nomes variam por aparelho. Se a opção não existir ou houver administração do dispositivo, peça orientação à equipe. Você pode continuar sem conceder acesso.")
                Text("FluIA ${com.fluia.fluiagent.BuildConfig.VERSION_NAME} (${com.fluia.fluiagent.BuildConfig.VERSION_CODE}) · Android ${android.os.Build.VERSION.RELEASE}", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                if (!openPermissionSettings(context, listOf(intent))) error = "Abra Configurações → Apps → FluIA manualmente."
            }) { Text("Informações do app") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Voltar") } },
    )
}
