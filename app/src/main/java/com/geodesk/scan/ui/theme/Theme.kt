package com.geodesk.scan.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Warm, quiet palette in the style of Claude: ivory paper, near-black ink, terracotta accent.
 * Accent is used sparingly (primary actions, selection, the live page outline).
 */
object Palette {
    val Terracotta = Color(0xFFC96442)
    val TerracottaLight = Color(0xFFD97757)
    val Ivory = Color(0xFFFAF9F5)
    val Ink = Color(0xFF141413)
}

private val Light = lightColorScheme(
    primary = Palette.Terracotta,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF6E4DB),
    onPrimaryContainer = Color(0xFF5C2A17),
    secondary = Color(0xFF6B6A64),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFECEAE1),
    onSecondaryContainer = Palette.Ink,
    tertiary = Color(0xFF5E7A6E),
    background = Palette.Ivory,
    onBackground = Palette.Ink,
    surface = Palette.Ivory,
    onSurface = Palette.Ink,
    surfaceVariant = Color(0xFFF0EEE6),
    onSurfaceVariant = Color(0xFF73726C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F4EE),
    surfaceContainer = Color(0xFFF0EEE6),
    surfaceContainerHigh = Color(0xFFEAE8DF),
    surfaceContainerHighest = Color(0xFFE4E2D8),
    outline = Color(0xFFC9C7BD),
    outlineVariant = Color(0xFFE5E3DA),
    inverseSurface = Color(0xFF30302E),
    inverseOnSurface = Color(0xFFF5F4EE),
    inversePrimary = Palette.TerracottaLight,
)

private val Dark = darkColorScheme(
    primary = Palette.TerracottaLight,
    // Dark ink on the lighter terracotta keeps button text readable (white would be ~3:1).
    onPrimary = Color(0xFF1F1E1D),
    primaryContainer = Color(0xFF5A3324),
    onPrimaryContainer = Color(0xFFF8DCCF),
    secondary = Color(0xFFB7B5AC),
    onSecondary = Color(0xFF1F1E1D),
    secondaryContainer = Color(0xFF3A3936),
    onSecondaryContainer = Color(0xFFF5F4EE),
    tertiary = Color(0xFF9DBBAE),
    background = Color(0xFF262624),
    onBackground = Color(0xFFF5F4EE),
    surface = Color(0xFF262624),
    onSurface = Color(0xFFF5F4EE),
    surfaceVariant = Color(0xFF30302E),
    onSurfaceVariant = Color(0xFFA6A39A),
    surfaceContainerLowest = Color(0xFF1F1E1D),
    surfaceContainerLow = Color(0xFF2A2A28),
    surfaceContainer = Color(0xFF30302E),
    surfaceContainerHigh = Color(0xFF3A3936),
    surfaceContainerHighest = Color(0xFF43423F),
    outline = Color(0xFF5C5B56),
    outlineVariant = Color(0xFF3A3936),
    inverseSurface = Color(0xFFF5F4EE),
    inverseOnSurface = Color(0xFF30302E),
    inversePrimary = Palette.Terracotta,
)

/** Serif for titles (Android's Noto Serif), the system sans for everything you read and tap. */
private val Base = Typography()
private val AppTypography = Typography(
    displayLarge = Base.displayLarge.copy(fontFamily = FontFamily.Serif),
    displayMedium = Base.displayMedium.copy(fontFamily = FontFamily.Serif),
    displaySmall = Base.displaySmall.copy(fontFamily = FontFamily.Serif),
    headlineLarge = Base.headlineLarge.copy(fontFamily = FontFamily.Serif),
    headlineMedium = Base.headlineMedium.copy(fontFamily = FontFamily.Serif),
    headlineSmall = Base.headlineSmall.copy(fontFamily = FontFamily.Serif),
    titleLarge = Base.titleLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall,
    bodyLarge = Base.bodyLarge,
    bodyMedium = Base.bodyMedium,
    bodySmall = Base.bodySmall,
    labelLarge = Base.labelLarge,
    labelMedium = Base.labelMedium,
    labelSmall = Base.labelSmall,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun ScanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
