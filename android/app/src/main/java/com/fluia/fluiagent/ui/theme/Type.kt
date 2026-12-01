package com.fluia.fluiagent.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// O export referencia fontes remotas, sem arquivos. Fallback local, sem baixar fontes em execução.
private fun style(size: Int, height: Int, bold: Boolean = false) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontSize = size.sp, lineHeight = height.sp,
    fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
)
val Typography = Typography(
    displayLarge = style(40, 48, true), displayMedium = style(32, 38, true),
    headlineLarge = style(28, 34, true), headlineMedium = style(22, 28, true),
    titleLarge = style(18, 24, true), titleMedium = style(16, 22, true),
    bodyLarge = style(16, 24), bodyMedium = style(14, 20),
    labelLarge = style(14, 20, true), labelMedium = style(12, 16),
)
