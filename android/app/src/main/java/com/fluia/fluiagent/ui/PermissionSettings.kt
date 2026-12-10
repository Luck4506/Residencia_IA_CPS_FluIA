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
                Text("Esse acesso fica em Acesso especial → Acessar dados de uso, separado da lista de permissões comuns.")
                Text("Em instalações pelo Firebase App Tester (fora da Play Store), o Android 13–15 mostra ‘Acesso negado ao app’ / ‘Controlado pelas configurações restritas’. O FluIA não pode desativar essa proteção sozinho.")
                Text("Como liberar uma única vez (Samsung One UI / Android 13+):\n1. Depois que o aviso ‘Acesso negado ao app’ aparecer uma vez, toque em Fechar.\n2. Toque em ‘Informações do app’ abaixo → menu ⋮ (canto superior direito, ou Mais) → Permitir configurações restritas e confirme com digital/PIN.\n3. Volte ao FluIA, abra os ajustes de uso novamente e ative ‘Autorizar permissão’. Atualizações futuras sem desinstalar mantêm o acesso.")
                Text("Se a opção não existir ou houver administração do dispositivo, peça orientação à equipe. Você pode continuar sem conceder acesso.")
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
