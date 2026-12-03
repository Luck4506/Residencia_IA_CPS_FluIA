package com.fluia.fluiagent.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Progresso visual fornecido pelo chamador; não controla o intervalo de consulta. */
@Composable
fun UsageRefreshIcon(
    progress: Float,
    loading: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.secondary
    val filled = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
    // A animação só existe enquanto a consulta está em andamento.
    val rotation = if (loading) {
        val angle by rememberInfiniteTransition(label = "usage-refresh").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "usage-refresh-rotation",
        )
        angle
    } else 0f

    // O glyph tem tamanho próprio: aumentar o alvo não engrossa o desenho.
    IconButton(
        onClick = onRefresh,
        enabled = !loading,
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics {
                contentDescription = "Atualizar uso dos aplicativos"
                stateDescription = if (loading) "Atualizando" else
                    "Ciclo de atualização: ${(filled * 100).toInt()}%"
            },
    ) {
        Canvas(Modifier.size(26.dp)) {
            val unit = size.minDimension / 26f
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = 8f * unit
            val topLeft = center - Offset(radius, radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            val stroke = Stroke(width = 2f * unit, cap = StrokeCap.Round)

            // Um único arco de 285° termina em 330°. A ponta é tangente ao arco,
            // fixa no glyph; não há segunda seta acompanhando o progresso.
            val end = center + Offset(0.8660254f * radius, -0.5f * radius)
            val tangent = Offset(0.5f, 0.8660254f)
            val normal = Offset(-0.8660254f, 0.5f)
            val tip = end + tangent * (3f * unit)
            val base = end - tangent * unit
            val left = base + normal * (2.8f * unit)
            val right = base - normal * (2.8f * unit)
            val arrow = Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(left.x, left.y)
                lineTo(right.x, right.y)
                close()
            }

            rotate(rotation, pivot = center) {
                drawArc(
                    color = if (loading) accent else track,
                    startAngle = 45f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke,
                )
                if (!loading && filled > 0f) {
                    drawArc(
                        color = accent,
                        startAngle = 45f,
                        sweepAngle = 285f * filled,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = stroke,
                    )
                }
                drawPath(arrow, color = if (loading || filled >= 1f) accent else track)
            }
        }
    }
}
