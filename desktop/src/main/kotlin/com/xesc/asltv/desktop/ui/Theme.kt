package com.xesc.asltv.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Mateixa paleta que l'app Android (ui/theme/Color.kt)
val BackgroundDark = Color(0xFF080808)
val SidebarBg = Color(0xFF0A0A0A)
val SurfaceCard = Color(0xFF111111)
val SurfaceElevated = Color(0xFF1A1A1A)
val EpgBarBg = Color(0xFF080808)
val DialogBg = Color(0xFF0F0F0F)
val DividerColor = Color(0xFF1E1E1E)
val CardBorder = Color(0xFF252525)
val AccentGold = Color(0xFFE8A020)
val AccentGoldDim = Color(0xFFB07800)
val AccentBlue = Color(0xFF4F8BF9)
val AccentPurple = Color(0xFF8B5CF6)
val LiveDot = Color(0xFF22C55E)
val ErrorRed = Color(0xFFEF4444)
val WarningAmber = Color(0xFFF59E0B)
val TextPrimary = Color(0xFFEEEEEE)
val TextSecondary = Color(0xFF888888)
val TextMuted = Color(0xFF3D3D3D)
val NavIconInactive = Color(0xFF646464)

@Composable
fun AsltvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AccentGold,
            onPrimary = Color.Black,
            secondary = AccentBlue,
            background = BackgroundDark,
            onBackground = TextPrimary,
            surface = SurfaceCard,
            onSurface = TextPrimary,
            surfaceVariant = SurfaceElevated,
            onSurfaceVariant = TextSecondary,
            error = ErrorRed,
            outline = CardBorder
        ),
        content = content
    )
}
