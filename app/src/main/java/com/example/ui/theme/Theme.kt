package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class OsflExtendedColors(
    val bg: Color = OsflBg,
    val surface: Color = OsflSurface,
    val surfaceElevated: Color = OsflSurface2,
    val line: Color = OsflLine,
    val fg: Color = OsflFg,
    val muted: Color = OsflMuted,
    val faint: Color = OsflFaint,
    val longAccent: Color = OsflLong,
    val shortAccent: Color = OsflShort,
    val longDim: Color = OsflLongDim,
    val shortDim: Color = OsflShortDim,
    val onLong: Color = OsflOnLong,
    val onShort: Color = OsflOnShort,
)

val LocalOsflColors = staticCompositionLocalOf { OsflExtendedColors() }

private val OsflDarkColorScheme = darkColorScheme(
    primary = OsflFg,
    onPrimary = OsflBg,
    primaryContainer = OsflSurface2,
    onPrimaryContainer = OsflFg,
    secondary = OsflLong,
    onSecondary = OsflOnLong,
    secondaryContainer = OsflLongDim,
    onSecondaryContainer = OsflLong,
    tertiary = OsflShort,
    onTertiary = OsflOnShort,
    tertiaryContainer = OsflShortDim,
    onTertiaryContainer = OsflFg,
    background = OsflBg,
    onBackground = OsflFg,
    surface = OsflSurface,
    onSurface = OsflFg,
    surfaceVariant = OsflSurface2,
    onSurfaceVariant = OsflMuted,
    outline = OsflLine,
    outlineVariant = OsflLine,
    error = OsflShort,
    onError = OsflOnShort,
)

private val OsflShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(3.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(6.dp),
)

@Composable
fun OsflScannerTheme(
    content: @Composable () -> Unit,
) {
    val extendedColors = OsflExtendedColors()
    CompositionLocalProvider(LocalOsflColors provides extendedColors) {
        MaterialTheme(
            colorScheme = OsflDarkColorScheme,
            typography = OsflTypography,
            shapes = OsflShapes,
            content = content,
        )
    }
}

object OsflTheme {
    val colors: OsflExtendedColors
        @Composable get() = LocalOsflColors.current
}
