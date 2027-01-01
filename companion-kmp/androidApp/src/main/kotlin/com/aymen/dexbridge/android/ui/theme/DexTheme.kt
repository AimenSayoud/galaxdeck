package com.aymen.dexbridge.android.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

object DexColors {
    val Canvas = Color(0xFF060A13)
    val Surface = Color(0xFF0D1526)
    val SurfaceElevated = Color(0xFF13203A)
    val SurfaceGlass = Color(0xCC101C33)
    val Cyan = Color(0xFF38BDF8)
    val Sapphire = Color(0xFF2563EB)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Coral = Color(0xFFEF4444)
    val Violet = Color(0xFF8B5CF6)
    val Border = Color(0x3838BDF8)
    val BorderStrong = Color(0x7038BDF8)
    val BorderSubtle = Color(0x18FFFFFF)
    val TextMuted = Color(0xFF9FB0CC)
}

val DexDarkColorScheme = darkColorScheme(
    primary = DexColors.Cyan,
    onPrimary = Color(0xFF04101E),
    secondary = DexColors.Sapphire,
    onSecondary = Color.White,
    background = DexColors.Canvas,
    onBackground = Color.White,
    surface = DexColors.Surface,
    onSurface = Color.White,
    surfaceVariant = DexColors.SurfaceElevated,
    onSurfaceVariant = DexColors.TextMuted,
    error = DexColors.Coral
)
