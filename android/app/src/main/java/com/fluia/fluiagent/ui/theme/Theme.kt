package com.fluia.fluiagent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Tokens do export Stitch. Cores do sistema desativadas para preservar a identidade.
private val lightColors = lightColorScheme(
    primary = Color(0xFF00514F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0F6B68),
    onPrimaryContainer = Color(0xFF9BE9E4),
    secondary = Color(0xFF675687),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDAC5FE),
    onSecondaryContainer = Color(0xFF604F80),
    tertiary = Color(0xFF1B504D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF366865),
    onTertiaryContainer = Color(0xFFB1E5E1),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF0FCFA),
    onBackground = Color(0xFF131D1D),
    surface = Color(0xFFF0FCFA),
    onSurface = Color(0xFF131D1D),
    surfaceVariant = Color(0xFFDAE5E3),
    onSurfaceVariant = Color(0xFF3F4948),
    outline = Color(0xFF6F7978),
    outlineVariant = Color(0xFFBEC9C7),
    inverseSurface = Color(0xFF283232),
    inverseOnSurface = Color(0xFFE8F3F2),
    inversePrimary = Color(0xFF87D4D0),
    scrim = Color(0xFF000000),
    surfaceDim = Color(0xFFD1DCDB),
    surfaceBright = Color(0xFFF0FCFA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEBF6F4),
    surfaceContainer = Color(0xFFE5F0EF),
    surfaceContainerHigh = Color(0xFFDFEAE9),
    surfaceContainerHighest = Color(0xFFD9E5E3),
)

private val darkColors = darkColorScheme(
    primary = Color(0xFF87D4D0),
    onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF0F6B68),
    onPrimaryContainer = Color(0xFF9BE9E4),
    secondary = Color(0xFFD2BDF6),
    onSecondary = Color(0xFF382856),
    secondaryContainer = Color(0xFF4F3E6E),
    onSecondaryContainer = Color(0xFFC0ACE3),
    tertiary = Color(0xFF9DD0CC),
    onTertiary = Color(0xFF003735),
    tertiaryContainer = Color(0xFF366865),
    onTertiaryContainer = Color(0xFFB1E5E1),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0B1515),
    onBackground = Color(0xFFD9E5E3),
    surface = Color(0xFF0B1515),
    onSurface = Color(0xFFD9E5E3),
    surfaceVariant = Color(0xFF3F4948),
    onSurfaceVariant = Color(0xFFBEC9C7),
    outline = Color(0xFF889392),
    outlineVariant = Color(0xFF3F4948),
    inverseSurface = Color(0xFFD9E5E3),
    inverseOnSurface = Color(0xFF283232),
    inversePrimary = Color(0xFF0B6A67),
    scrim = Color(0xFF000000),
    surfaceDim = Color(0xFF0B1515),
    surfaceBright = Color(0xFF313B3A),
    surfaceContainerLowest = Color(0xFF06100F),
    surfaceContainerLow = Color(0xFF131D1D),
    surfaceContainer = Color(0xFF172121),
    surfaceContainerHigh = Color(0xFF222C2B),
    surfaceContainerHighest = Color(0xFF2C3736),
)

@Composable
fun MyApplicationTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) darkColors else lightColors,
        typography = Typography,
        shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp)),
        content = content,
    )
}
