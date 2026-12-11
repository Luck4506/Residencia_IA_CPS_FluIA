package com.fluia.fluiagent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class LegalDocument(val title: String, val assetName: String) {
    PRIVACY("Política de Privacidade", "privacy_v1.txt"),
    TERMS("Termos de Uso", "terms_v1.txt"),
}

/** A leitura fica disponível no fluxo de permissões sem depender da rede ou de um leitor de PDF. */
@Composable
internal fun LegalDocumentsNotice() {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "Ao continuar usando o FluIA, você concorda com os Termos de Uso e a Política de Privacidade. " +
                "As permissões do Android e a análise remota são escolhas separadas.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { open = LegalDocument.PRIVACY.name }) { Text("Política de Privacidade") }
            TextButton(onClick = { open = LegalDocument.TERMS.name }) { Text("Termos de Uso") }
        }
    }
    open?.let { selected ->
        LegalDocument.entries.firstOrNull { it.name == selected }?.let { document ->
            LegalTextDialog(document, onDismiss = { open = null })
        }
    }
}

/** Títulos são blocos separados no texto; itens numerados com ponto continuam corpo. */
private val sectionNumber = Regex("^\\d+(?:\\.\\d+)*\\s+\\S")
private fun isHeading(paragraph: String): Boolean =
    sectionNumber.containsMatchIn(paragraph) || paragraph in setOf("Visão geral", "O que é importante saber")

/** Modal refluível: fonte do sistema, rolagem vertical e fechamento pelo botão ou pelo Voltar. */
@Composable
private fun LegalTextDialog(document: LegalDocument, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var paragraphs by remember(document) { mutableStateOf<List<String>?>(null) }
    var failed by remember(document) { mutableStateOf(false) }
    LaunchedEffect(document) {
        try {
            val text = withContext(Dispatchers.IO) {
                context.assets.open("legal/${document.assetName}").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            paragraphs = text.split(Regex("\\n\\s*\\n")).filter(String::isNotBlank)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.90f),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(document.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("Fechar") }
                }
                HorizontalDivider()
                when {
                    failed -> Text("Não foi possível abrir o documento. Feche e tente novamente.")
                    paragraphs == null -> CircularProgressIndicator()
                    else -> SelectionContainer(modifier = Modifier.weight(1f)) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(paragraphs!!) { paragraph ->
                                Text(
                                    text = paragraph,
                                    style = when {
                                        isHeading(paragraph) -> MaterialTheme.typography.titleMedium
                                        paragraph.startsWith("Versão 1.0") -> MaterialTheme.typography.labelMedium
                                        else -> MaterialTheme.typography.bodyMedium
                                    },
                                    modifier = if (paragraph.startsWith("•") || paragraph.startsWith("–"))
                                        Modifier.padding(start = 8.dp) else Modifier,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
