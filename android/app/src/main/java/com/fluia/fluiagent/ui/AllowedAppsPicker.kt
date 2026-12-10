package com.fluia.fluiagent.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.fluia.fluiagent.focus.LauncherApp
import com.fluia.fluiagent.focus.defaultAllowedPackages
import com.fluia.fluiagent.focus.loadLauncherApps
import com.fluia.fluiagent.ui.theme.FluiaTextFieldShape
import com.fluia.fluiagent.ui.theme.fluiaOutlinedFieldColors
import com.fluia.fluiagent.ui.theme.minTouchHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Prévia com até 3 apps marcados + diálogo da lista completa.
 * Ícone via PackageManager; se falhar, só o nome.
 */
@Composable
fun AllowedAppsPicker(
    selected: Set<String>,
    onSelectedChange: (Set<String>) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    title: String = "Apps que você precisa na sessão",
    description: String = "Inclua estudo, trabalho e contatos importantes. O tempo nesses apps não conta para o aviso.",
    suggestDefaults: Boolean = true,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<LauncherApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var showAll by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        loading = true
        val loaded = withContext(Dispatchers.IO) { loadLauncherApps(context) }
        apps = loaded
        if (suggestDefaults && selected.isEmpty() && loaded.isNotEmpty()) {
            onSelectedChange(defaultAllowedPackages(loaded, emptySet()))
        } else if (suggestDefaults && selected.isNotEmpty() && loaded.isNotEmpty()) {
            val synced = defaultAllowedPackages(loaded, selected)
            if (synced != selected) onSelectedChange(synced)
        }
        loading = false
    }

    val selectedApps = remember(apps, selected) {
        apps.filter { it.packageName in selected }
    }
    val preview = selectedApps.take(3)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            apps.isEmpty() -> Text(
                "Não foi possível listar apps do launcher neste aparelho.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            else -> {
                preview.forEach { app ->
                    AppCheckRow(
                        app = app,
                        checked = app.packageName in selected,
                        enabled = enabled,
                        onCheckedChange = { checked ->
                            onSelectedChange(
                                if (checked) selected + app.packageName
                                else selected - app.packageName,
                            )
                        },
                    )
                }
                if (selectedApps.size > preview.size) {
                    Text(
                        "+${selectedApps.size - preview.size} outros marcados",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(
                    onClick = { showAll = true },
                    enabled = enabled,
                    modifier = Modifier.minTouchHeight(),
                ) { Text("Ver todos os apps (${apps.size})") }
            }
        }
    }

    if (showAll) {
        val filtered = remember(apps, query) {
            val q = query.trim().lowercase()
            if (q.isEmpty()) apps
            else apps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        AlertDialog(
            onDismissRequest = { showAll = false },
            title = { Text(if (suggestDefaults) "Apps da sessão" else title) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { if (it.length <= 80) query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = FluiaTextFieldShape,
                        colors = fluiaOutlinedFieldColors(),
                        label = { Text("Buscar") },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${selected.size} selecionado(s)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(filtered, key = { it.packageName }) { app ->
                            AppCheckRow(
                                app = app,
                                checked = app.packageName in selected,
                                enabled = enabled,
                                onCheckedChange = { checked ->
                                    onSelectedChange(
                                        if (checked) selected + app.packageName
                                        else selected - app.packageName,
                                    )
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAll = false }) { Text("Pronto") }
            },
        )
    }
}

@Composable
private fun AppCheckRow(
    app: LauncherApp,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .minTouchHeight()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(packageName = app.packageName)
        Text(app.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Checkbox(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val bitmap = remember(packageName) {
        runCatching {
            context.packageManager.getApplicationIcon(packageName)
                .toBitmap(width = 96, height = 96, config = Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(40.dp),
        )
    } else {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    packageName.substringAfterLast('.').take(2).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}
