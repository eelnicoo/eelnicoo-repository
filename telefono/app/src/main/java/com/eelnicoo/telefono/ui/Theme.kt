package com.eelnicoo.telefono.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Palette {
    val Green = Color(0xFF19C37D)
    val GreenDark = Color(0xFF0E8F6E)
    val Red = Color(0xFFF2453D)
    val Mint = Color(0xFFB9F6DD)
    val Ink = Color(0xFF000000)          // negro AMOLED: píxeles apagados
    val Surface = Color(0xFF0E0E0E)
    val SurfaceHigh = Color(0xFF151515)
    val Muted = Color(0xFF8A929E)

    val callBackground = Brush.verticalGradient(listOf(Color.Black, Color.Black))
    val iconGradient = Brush.linearGradient(listOf(Color(0xFF2BE39B), Color(0xFF0A8F6A)))

    private val avatarColors = listOf(
        Color(0xFF3D7BF2) to Color(0xFF6A5CF5), Color(0xFF19C37D) to Color(0xFF0E8F6E),
        Color(0xFFF2994A) to Color(0xFFF2453D), Color(0xFFBB6BD9) to Color(0xFF7B61FF),
        Color(0xFF2D9CDB) to Color(0xFF19C3B5), Color(0xFFEB5757) to Color(0xFFBB3E8A),
    )

    fun avatar(seed: String): Brush {
        val (a, b) = avatarColors[(seed.hashCode() and 0x7fffffff) % avatarColors.size]
        return Brush.linearGradient(listOf(a, b))
    }
}

private val Dark = darkColorScheme(
    primary = Palette.Green,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF0A2A1E),
    onPrimaryContainer = Palette.Mint,
    secondary = Color(0xFF7FD8B6),
    background = Palette.Ink,
    onBackground = Color(0xFFECEFF3),
    surface = Palette.Ink,
    onSurface = Color(0xFFECEFF3),
    surfaceVariant = Palette.Surface,
    onSurfaceVariant = Color(0xFF9AA0A8),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceHigh,
    surfaceContainerHighest = Color(0xFF1C1C1C),
    surfaceBright = Color(0xFF222222),
    surfaceDim = Color.Black,
    outline = Color(0xFF333333),
    outlineVariant = Color(0xFF1F1F1F),
    error = Palette.Red,
)

private val Light = lightColorScheme(
    primary = Palette.GreenDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF5E4),
    onPrimaryContainer = Color(0xFF053826),
    secondary = Color(0xFF2F7D63),
    background = Color(0xFFF7F8FA),
    surface = Color(0xFFF7F8FA),
    surfaceVariant = Color(0xFFEDEFF2),
    surfaceContainer = Color(0xFFEEF0F3),
    surfaceContainerHigh = Color(0xFFE7EAEE),
    surfaceContainerHighest = Color(0xFFE0E4E9),
    surfaceContainerLow = Color(0xFFF2F4F6),
    error = Palette.Red,
)

private val Type = Typography(
    headlineLarge = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun TelefonoTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    // Siempre en negro AMOLED (el tema claro se queda por si algún día se quiere).
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}
