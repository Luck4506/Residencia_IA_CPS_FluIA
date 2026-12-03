package com.fluia.fluiagent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// Tokens do design system FluIA, com pares on-* reforçados para WCAG 2.2 AA.
private val lightColors = lightColorScheme(
    primary = FluiaColors.Primary,
    onPrimary = FluiaColors.OnPrimary,
    primaryContainer = FluiaColors.PrimaryContainer,
    onPrimaryContainer = FluiaColors.OnPrimaryContainer,
    secondary = FluiaColors.Secondary,
    onSecondary = FluiaColors.OnSecondary,
    secondaryContainer = FluiaColors.SecondaryContainer,
    onSecondaryContainer = FluiaColors.OnSecondaryContainer,
    tertiary = FluiaColors.Tertiary,
    onTertiary = FluiaColors.OnTertiary,
    tertiaryContainer = FluiaColors.TertiaryContainer,
    onTertiaryContainer = FluiaColors.OnTertiaryContainer,
    error = FluiaColors.Error,
    onError = FluiaColors.OnError,
    errorContainer = FluiaColors.ErrorContainer,
    onErrorContainer = FluiaColors.OnErrorContainer,
    background = FluiaColors.Background,
    onBackground = FluiaColors.OnBackground,
    surface = FluiaColors.Surface,
    onSurface = FluiaColors.OnSurface,
    surfaceVariant = FluiaColors.SurfaceVariant,
    onSurfaceVariant = FluiaColors.OnSurfaceVariant,
    outline = FluiaColors.Outline,
    outlineVariant = FluiaColors.OutlineVariant,
    inverseSurface = FluiaColors.InverseSurface,
    inverseOnSurface = FluiaColors.InverseOnSurface,
    inversePrimary = FluiaColors.InversePrimary,
    scrim = FluiaColors.Scrim,
    surfaceDim = FluiaColors.SurfaceDim,
    surfaceBright = FluiaColors.SurfaceBright,
    surfaceContainerLowest = FluiaColors.SurfaceContainerLowest,
    surfaceContainerLow = FluiaColors.SurfaceContainerLow,
    surfaceContainer = FluiaColors.SurfaceContainer,
    surfaceContainerHigh = FluiaColors.SurfaceContainerHigh,
    surfaceContainerHighest = FluiaColors.SurfaceContainerHighest,
)

private val darkColors = darkColorScheme(
    primary = FluiaColors.DarkPrimary,
    onPrimary = FluiaColors.DarkOnPrimary,
    primaryContainer = FluiaColors.DarkPrimaryContainer,
    onPrimaryContainer = FluiaColors.DarkOnPrimaryContainer,
    secondary = FluiaColors.DarkSecondary,
    onSecondary = FluiaColors.DarkOnSecondary,
    secondaryContainer = FluiaColors.DarkSecondaryContainer,
    onSecondaryContainer = FluiaColors.DarkOnSecondaryContainer,
    tertiary = FluiaColors.DarkTertiary,
    onTertiary = FluiaColors.DarkOnTertiary,
    tertiaryContainer = FluiaColors.DarkTertiaryContainer,
    onTertiaryContainer = FluiaColors.DarkOnTertiaryContainer,
    error = FluiaColors.DarkError,
    onError = FluiaColors.DarkOnError,
    errorContainer = FluiaColors.DarkErrorContainer,
    onErrorContainer = FluiaColors.DarkOnErrorContainer,
    background = FluiaColors.DarkBackground,
    onBackground = FluiaColors.DarkOnBackground,
    surface = FluiaColors.DarkSurface,
    onSurface = FluiaColors.DarkOnSurface,
    surfaceVariant = FluiaColors.DarkSurfaceVariant,
    onSurfaceVariant = FluiaColors.DarkOnSurfaceVariant,
    outline = FluiaColors.DarkOutline,
    outlineVariant = FluiaColors.DarkOutlineVariant,
    inverseSurface = FluiaColors.DarkInverseSurface,
    inverseOnSurface = FluiaColors.DarkInverseOnSurface,
    inversePrimary = FluiaColors.DarkInversePrimary,
    scrim = FluiaColors.Scrim,
    surfaceDim = FluiaColors.DarkSurfaceDim,
    surfaceBright = FluiaColors.DarkSurfaceBright,
    surfaceContainerLowest = FluiaColors.DarkSurfaceContainerLowest,
    surfaceContainerLow = FluiaColors.DarkSurfaceContainerLow,
    surfaceContainer = FluiaColors.DarkSurfaceContainer,
    surfaceContainerHigh = FluiaColors.DarkSurfaceContainerHigh,
    surfaceContainerHighest = FluiaColors.DarkSurfaceContainerHighest,
)

@Composable
fun MyApplicationTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) darkColors else lightColors,
        typography = Typography,
        shapes = Shapes(
            // small alimenta OutlinedTextField (login, Metas, chat, etc.): mesmo raio dos campos de e-mail/senha.
            small = RoundedCornerShape(20.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
