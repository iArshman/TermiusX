package com.termiusx.ui.theme

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTonalElevationEnabled
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal val TermiVaultDarkScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceHigh,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = DarkSurfaceLowest,
    surfaceContainerLow = DarkSurfaceLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceHigh,
    surfaceContainerHighest = DarkSurfaceHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
    inverseSurface = DarkInverseSurface,
    inverseOnSurface = DarkInverseOnSurface,
    inversePrimary = DarkInversePrimary
)

internal val TermiVaultLightScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLowest = LightSurfaceLowest,
    surfaceContainerLow = LightSurfaceLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = LightSurfaceHighest,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
    inverseSurface = LightInverseSurface,
    inverseOnSurface = LightInverseOnSurface,
    inversePrimary = LightInversePrimary
)

internal fun ColorScheme.toAmoledBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = lerp(surfaceContainerLow, Color.Black, 0.62f),
    surfaceContainer = lerp(surfaceContainer, Color.Black, 0.35f),
    scrim = Color.Black
)

@Immutable
data class TermiVaultExtras(
    val statusConnected: Color,
    val statusConnecting: Color,
    val statusSftp: Color,
    val statusTunnel: Color,
    val statusLocal: Color,
    val statusTelnet: Color,
    val keycapSurface: Color,
    val keycapLatched: Color,
    val onKeycapLatched: Color,
    val splashBackground: Color,
    val inkOnLightAccent: Color,
    val inkOnDarkAccent: Color,
    val terminalDarkOverlayInk: Color,
    val terminalLightOverlayInk: Color,
    val terminalPreviewFooterTint: Color,
    val isDark: Boolean = true
)

private fun buildExtras(colorScheme: ColorScheme, isDark: Boolean): TermiVaultExtras =
    TermiVaultExtras(
        statusConnected = if (isDark) DarkStatusConnected else LightStatusConnected,
        statusConnecting = if (isDark) DarkStatusConnecting else LightStatusConnecting,
        statusSftp = colorScheme.primary,
        statusTunnel = if (isDark) DarkStatusTunnel else LightStatusTunnel,
        statusLocal = if (isDark) DarkStatusLocal else LightStatusLocal,
        statusTelnet = if (isDark) DarkStatusTelnet else LightStatusTelnet,
        keycapSurface = colorScheme.surfaceContainer,
        keycapLatched = colorScheme.primaryContainer,
        onKeycapLatched = colorScheme.onPrimaryContainer,
        splashBackground = colorScheme.background,
        inkOnLightAccent = InkOnLightAccent,
        inkOnDarkAccent = InkOnDarkAccent,
        terminalDarkOverlayInk = TerminalDarkOverlayInk,
        terminalLightOverlayInk = TerminalLightOverlayInk,
        terminalPreviewFooterTint = TerminalPreviewFooterTint,
        isDark = isDark
    )

val LocalTermiVaultExtras = staticCompositionLocalOf { buildExtras(TermiVaultDarkScheme, isDark = true) }

val TermiVaultThemeExtras: TermiVaultExtras
    @Composable
    @ReadOnlyComposable
    get() = LocalTermiVaultExtras.current

// Cohesive Material 3 Expressive Shape Scale
val TermiVaultShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * Checks Android's animator duration scale so expressive motion gracefully reduces
 * when the user enables Reduce Motion / removes animations in system settings.
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

@Composable
fun TermiVaultTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    amoledBlack: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> TermiVaultDarkScheme
        else -> TermiVaultLightScheme
    }
    val useAmoled = darkTheme && amoledBlack
    val colorScheme = remember(baseScheme, useAmoled) {
        if (useAmoled) baseScheme.toAmoledBlack() else baseScheme
    }
    val extras = remember(colorScheme, darkTheme) { buildExtras(colorScheme, isDark = darkTheme) }

    CompositionLocalProvider(
        LocalTermiVaultExtras provides extras,
        LocalTonalElevationEnabled provides !useAmoled
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TermiVaultTypography,
            shapes = TermiVaultShapes,
            content = content
        )
    }
}
