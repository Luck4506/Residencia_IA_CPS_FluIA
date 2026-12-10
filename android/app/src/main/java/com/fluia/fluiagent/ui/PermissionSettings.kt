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

internal data class PermissionIntentSpec(
    val action: String,
    val packageSchemeUri: String? = null,
    val appPackageExtra: String? = null,
) {
    fun toIntent(): Intent = Intent(action).also { intent ->
        if (packageSchemeUri != null) intent.data = Uri.parse(packageSchemeUri)
        if (appPackageExtra != null) intent.putExtra(Settings.EXTRA_APP_PACKAGE, appPackageExtra)
    }
}

/**
 * Abre a lista geral de acesso ao uso (Settings.ACTION_USAGE_ACCESS_SETTINGS, sem URI).
 * Não passar Uri("package:..."): a API oficial documenta Input: Nothing e, no Samsung
 * One UI 7 (Android 15), o deep link com esquema package: desvia da lista nativa com
 * chave direta para o fragmento individual UsageAccessDetails, acionando o bloqueio
 * "Controlado pelas configurações restritas / Acesso negado ao app" (ECM).
 */
internal fun usageSettingsSpecs() = listOf(
    PermissionIntentSpec(action = Settings.ACTION_USAGE_ACCESS_SETTINGS),
)

internal fun notificationSettingsSpecs(packageName: String) = listOf(
    PermissionIntentSpec(action = Settings.ACTION_APP_NOTIFICATION_SETTINGS, appPackageExtra = packageName),
    PermissionIntentSpec(action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageSchemeUri = "package:$packageName"),
)

internal fun usageSettingsIntents() = usageSettingsSpecs().map(PermissionIntentSpec::toIntent)

internal fun notificationSettingsIntents(packageName: String) =
    notificationSettingsSpecs(packageName).map(PermissionIntentSpec::toIntent)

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
                Text("Esse acesso fica em Acesso especial → Acesso aos dados de uso, separado da lista de permissões comuns. Na lista aberta pelo botão ‘Abrir ajustes do Android’, localize o FluIA e ative a chave.")
                Text("Em alguns aparelhos Android 13–15 instalados fora da Play Store (como pelo Firebase App Tester), o sistema pode exibir ‘Acesso negado ao app’ / ‘Controlado pelas configurações restritas’. O FluIA não pode desativar essa proteção sozinho.")
                Text("Se o seu aparelho bloquear a chave:\n1. Depois que o aviso ‘Acesso negado ao app’ aparecer uma vez, toque em Fechar.\n2. Toque em ‘Informações do app’ abaixo → menu ⋮ (canto superior direito, ou Mais) → Permitir configurações restritas e confirme com digital/PIN.\n3. Volte aos ajustes de acesso ao uso e ative o FluIA. Atualizações futuras sem desinstalar mantêm o acesso.")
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
