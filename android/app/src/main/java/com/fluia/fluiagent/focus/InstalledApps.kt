package com.fluia.fluiagent.focus

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** App com ícone no launcher; não inclui pacotes ocultos do sistema. */
data class LauncherApp(val packageName: String, val label: String)

/**
 * Lista apps lançáveis. Não exige QUERY_ALL_PACKAGES: só o que o launcher enxerga.
 * Ordenação estável por rótulo para a prévia dos 3 primeiros ser previsível.
 */
fun loadLauncherApps(context: Context): List<LauncherApp> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    @Suppress("DEPRECATION")
    val resolved = if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        pm.queryIntentActivities(intent, 0)
    }
    return resolved.mapNotNull { info ->
        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
        if (pkg == context.packageName) return@mapNotNull null
        val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            .ifBlank { pkg }
        LauncherApp(pkg, label)
    }.distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

/**
 * Preferência: pacotes já salvos e ainda instalados; senão, até 3 primeiros do launcher.
 * Garante pelo menos um pacote quando a lista não está vazia.
 */
fun defaultAllowedPackages(
    installed: List<LauncherApp>,
    saved: Set<String>,
    previewCount: Int = 3,
): Set<String> {
    if (installed.isEmpty()) return saved
    val installedNames = installed.map { it.packageName }.toSet()
    val kept = saved.filter { it in installedNames }.toSet()
    if (kept.isNotEmpty()) return kept
    return installed.take(previewCount).map { it.packageName }.toSet()
}
