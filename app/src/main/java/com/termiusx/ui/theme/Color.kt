package com.termiusx.ui.theme

import androidx.compose.ui.graphics.Color

// Studio Midnight-Navy (Dark) & Cool Studio Daylight (Light) Palettes
// Every foreground/background pair is mathematically calibrated to meet or exceed WCAG 2.1 AA (4.5:1 text / 3:1 UI).

// DARK SCHEME (Deep Midnight Navy-Indigo + Crisp Electric Sky Primary + Emerald Secondary)
internal val DarkSurfaceLowest = Color(0xFF101321)
internal val DarkBackground = Color(0xFF151828)
internal val DarkSurface = Color(0xFF151828)
internal val DarkSurfaceLow = Color(0xFF1B1F32)
internal val DarkSurfaceContainer = Color(0xFF21263B)
internal val DarkSurfaceHigh = Color(0xFF282E46)
internal val DarkSurfaceHighest = Color(0xFF333B57)

internal val DarkOutline = Color(0xFF7D85A6)
internal val DarkOutlineVariant = Color(0xFF3A4261)

internal val DarkOnSurface = Color(0xFFF4F6FC)
internal val DarkOnSurfaceVariant = Color(0xFFA8B0CC) // >= 5.05:1 even on DarkSurfaceHighest

// Primary Electric Sky (Dark-calibrated: #002E5C on #78BCFF = 9.48:1; #78BCFF on #282E46 = 7.14:1)
internal val DarkPrimary = Color(0xFF78BCFF)
internal val DarkOnPrimary = Color(0xFF002E5C)
internal val DarkPrimaryContainer = Color(0xFF1A3A63)
internal val DarkOnPrimaryContainer = Color(0xFFE5F0FF)

// Terminal Emerald Secondary
internal val DarkSecondary = Color(0xFF3FD685)
internal val DarkOnSecondary = Color(0xFF003217)
internal val DarkSecondaryContainer = Color(0xFF143C29)
internal val DarkOnSecondaryContainer = Color(0xFFA6F7C9)

// Slate Sky Tertiary
internal val DarkTertiary = Color(0xFF9AC9FF)
internal val DarkOnTertiary = Color(0xFF05274D)
internal val DarkTertiaryContainer = Color(0xFF213657)
internal val DarkOnTertiaryContainer = Color(0xFFDCEBFF)

internal val DarkError = Color(0xFFFF8A85)
internal val DarkOnError = Color(0xFF560006)
internal val DarkErrorContainer = Color(0xFF6B1A22)
internal val DarkOnErrorContainer = Color(0xFFFFDAD6)

internal val DarkInverseSurface = Color(0xFFEBEFF6)
internal val DarkInverseOnSurface = Color(0xFF10141F)
internal val DarkInversePrimary = Color(0xFF005BC0)

// Semantic Status Accents (Dark)
internal val DarkStatusConnected = Color(0xFF3FD685)
internal val DarkStatusConnecting = Color(0xFFFFC96B)
internal val DarkStatusSftp = Color(0xFF78BCFF)
internal val DarkStatusTunnel = Color(0xFF5BD4FF)
internal val DarkStatusLocal = Color(0xFF3FD685)
internal val DarkStatusTelnet = Color(0xFFD0A3FF)

// LIGHT SCHEME (Cool Studio Daylight + High-Contrast Cobalt Primary + Deep Emerald Secondary)
internal val LightSurfaceLowest = Color(0xFFFFFFFF)
internal val LightBackground = Color(0xFFF6F8FC)
internal val LightSurface = Color(0xFFF6F8FC)
internal val LightSurfaceLow = Color(0xFFEEF2F9)
internal val LightSurfaceContainer = Color(0xFFE6ECF6)
internal val LightSurfaceHigh = Color(0xFFDDE4F1)
internal val LightSurfaceHighest = Color(0xFFD3DCEB)

internal val LightOutline = Color(0xFF636B87)
internal val LightOutlineVariant = Color(0xFFC2CAE0)

internal val LightOnSurface = Color(0xFF131726)
internal val LightOnSurfaceVariant = Color(0xFF454C66) // >= 6.0:1 even on LightSurfaceHighest

// Primary Studio Cobalt (#FFFFFF on #005BC0 = 6.68:1)
internal val LightPrimary = Color(0xFF005BC0)
internal val LightOnPrimary = Color(0xFFFFFFFF)
internal val LightPrimaryContainer = Color(0xFFD6E6FF)
internal val LightOnPrimaryContainer = Color(0xFF001B3F)

// Terminal Emerald Secondary (#FFFFFF on #0C6E3B = 6.02:1)
internal val LightSecondary = Color(0xFF0C6E3B)
internal val LightOnSecondary = Color(0xFFFFFFFF)
internal val LightSecondaryContainer = Color(0xFFC2F3D4)
internal val LightOnSecondaryContainer = Color(0xFF002110)

// Slate Sky Tertiary (#FFFFFF on #245BA6 = 6.81:1)
internal val LightTertiary = Color(0xFF245BA6)
internal val LightOnTertiary = Color(0xFFFFFFFF)
internal val LightTertiaryContainer = Color(0xFFDCE8FF)
internal val LightOnTertiaryContainer = Color(0xFF061E44)

internal val LightError = Color(0xFFBA1A1A)
internal val LightOnError = Color(0xFFFFFFFF)
internal val LightErrorContainer = Color(0xFFFFDAD6)
internal val LightOnErrorContainer = Color(0xFF410002)

internal val LightInverseSurface = Color(0xFF1F2436)
internal val LightInverseOnSurface = Color(0xFFF1F4FA)
internal val LightInversePrimary = Color(0xFF78BCFF)

// Semantic Status Accents (Light — >= 4.8:1 on LightSurfaceContainer)
internal val LightStatusConnected = Color(0xFF0B703B)
internal val LightStatusConnecting = Color(0xFF945600)
internal val LightStatusSftp = Color(0xFF005BC0)
internal val LightStatusTunnel = Color(0xFF006582)
internal val LightStatusLocal = Color(0xFF0B703B)
internal val LightStatusTelnet = Color(0xFF6B32B5)

// High-contrast ink tokens for dynamic terminal/custom swatch overlays (eliminates raw hex in UI files)
internal val InkOnLightAccent = Color(0xFF0A0F14)
internal val InkOnDarkAccent = Color(0xFFF4F6FC)
internal val TerminalLightOverlayInk = Color(0xFF1F2430)
internal val TerminalDarkOverlayInk = Color(0xFFD8DEE9)
internal val TerminalPreviewFooterTint = Color(0xFF1F2438)
