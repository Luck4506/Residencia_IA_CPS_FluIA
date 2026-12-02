package com.fluia.fluiagent.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Escala alinhada ao design system. Ajustes WCAG:
 * - bodySmall sobe de 12sp → 14sp (texto corrido legível)
 * - labelMedium sobe de 12sp → 14sp (rótulos clicáveis / chips)
 * Fontes remotas do export não estão no APK; SansSerif local evita download em runtime.
 */
private fun style(
    size: Int,
    height: Int,
    weight: FontWeight = FontWeight.Normal,
) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontSize = size.sp,
    lineHeight = height.sp,
    fontWeight = weight,
)

val Typography = Typography(
    displayLarge = style(40, 48, FontWeight.Bold),
    displayMedium = style(32, 38, FontWeight.Bold),
    headlineLarge = style(28, 34, FontWeight.SemiBold),
    headlineMedium = style(22, 28, FontWeight.SemiBold),
    titleLarge = style(18, 24, FontWeight.SemiBold),
    titleMedium = style(16, 22, FontWeight.SemiBold),
    bodyLarge = style(16, 24),
    bodyMedium = style(14, 20),
    bodySmall = style(14, 20),
    labelLarge = style(14, 20, FontWeight.SemiBold),
    labelMedium = style(14, 20, FontWeight.Medium),
    labelSmall = style(12, 16, FontWeight.Medium),
)
