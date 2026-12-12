package com.ontu.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object OntuColors {
    val OledBlack = Color(0xFF000000)
    val SurfaceDark = Color(0xFF0B0F14)
    val SurfaceElevated = Color(0xFF121821)
    val BorderHairline = Color(0xFF1F2A38)

    val ReferenceCyan = Color(0xFF00E5FF)
    val HiResEmerald = Color(0xFF00E676)
    val UnleashedGold = Color(0xFFFFB300)
    val VideoViolet = Color(0xFFB388FF)
    val ClipGuardRed = Color(0xFFFF3D57)

    val TextPrimary = Color(0xFFF2F6FA)
    val TextSecondary = Color(0xFF8E9DB0)
    val TextMuted = Color(0xFF566475)
}

private val OntuDarkColorScheme = darkColorScheme(
    primary = OntuColors.ReferenceCyan,
    onPrimary = Color.Black,
    secondary = OntuColors.UnleashedGold,
    onSecondary = Color.Black,
    tertiary = OntuColors.HiResEmerald,
    background = OntuColors.OledBlack,
    onBackground = OntuColors.TextPrimary,
    surface = OntuColors.SurfaceDark,
    onSurface = OntuColors.TextPrimary,
    surfaceVariant = OntuColors.SurfaceElevated,
    onSurfaceVariant = OntuColors.TextSecondary,
    outline = OntuColors.BorderHairline,
    error = OntuColors.ClipGuardRed
)

@Composable
fun OntuTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OntuDarkColorScheme,
        content = content
    )
}
