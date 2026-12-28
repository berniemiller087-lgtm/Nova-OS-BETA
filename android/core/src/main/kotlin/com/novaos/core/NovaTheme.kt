package com.novaos.core

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val LocalReduceMotion = staticCompositionLocalOf { false }

class Accent(val name: String, val onDark: Color, val onLight: Color)

val accents = listOf(
    Accent("Świt", Color(0xFFF2A58E), Color(0xFF9C4530)),
    Accent("Laguna", Color(0xFF7CC7CF), Color(0xFF14666F)),
    Accent("Piasek", Color(0xFFDCC48E), Color(0xFF6F5716)),
)

@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: Int) =
    Font(R.font.figtree, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

private val family = FontFamily(figtree(400), figtree(500), figtree(600))

private fun style(size: Int, line: Int, weight: Int = 400) =
    TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight))

private val typography = Typography(
    displayLarge = style(64, 68, 500), displayMedium = style(44, 48, 500), displaySmall = style(32, 38, 500),
    headlineLarge = style(28, 34, 600), headlineMedium = style(24, 30, 600), headlineSmall = style(21, 28, 600),
    titleLarge = style(19, 26, 600), titleMedium = style(16, 22, 600), titleSmall = style(14, 20, 600),
    bodyLarge = style(16, 24), bodyMedium = style(14, 21), bodySmall = style(14, 20),
    labelLarge = style(14, 20, 600), labelMedium = style(14, 18, 500), labelSmall = style(14, 18, 500),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(22.dp),
)

@Composable
fun NovaTheme(settings: NovaSettings, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val accent = accents[settings.accent.coerceIn(accents.indices)]
    val colors = if (dark) {
        darkColorScheme(
            primary = accent.onDark, onPrimary = Color(0xFF101B20),
            primaryContainer = Color(0xFF2B4149), onPrimaryContainer = Color(0xFFE6EEF0),
            secondaryContainer = Color(0xFF2B4149), onSecondaryContainer = Color(0xFFE6EEF0),
            background = Color(0xFF101B20), onBackground = Color(0xFFE6EEF0),
            surface = Color(0xFF17252B), onSurface = Color(0xFFE6EEF0),
            surfaceVariant = Color(0xFF22343B), onSurfaceVariant = Color(0xFFAFC0C5),
            surfaceContainerLowest = Color(0xFF101B20), surfaceContainerLow = Color(0xFF17252B),
            surfaceContainer = Color(0xFF1C2C33), surfaceContainerHigh = Color(0xFF22343B),
            surfaceContainerHighest = Color(0xFF2B4149),
            outline = Color(0xFF7F949B), outlineVariant = Color(0xFF33484F),
        )
    } else {
        lightColorScheme(
            primary = accent.onLight, onPrimary = Color.White,
            primaryContainer = Color(0xFFD3DFE2), onPrimaryContainer = Color(0xFF14242A),
            secondaryContainer = Color(0xFFD3DFE2), onSecondaryContainer = Color(0xFF14242A),
            background = Color(0xFFE9EFF1), onBackground = Color(0xFF14242A),
            surface = Color(0xFFF6F9FA), onSurface = Color(0xFF14242A),
            surfaceVariant = Color(0xFFE1E9EB), onSurfaceVariant = Color(0xFF485B62),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F9FA),
            surfaceContainer = Color(0xFFEDF2F4), surfaceContainerHigh = Color(0xFFE1E9EB),
            surfaceContainerHighest = Color(0xFFD3DFE2),
            outline = Color(0xFF6A7D84), outlineVariant = Color(0xFFC6D3D7),
        )
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density * settings.interfaceScale, density.fontScale),
        LocalReduceMotion provides settings.reduceMotion,
    ) {
        MaterialTheme(colors, shapes, typography, content)
    }
}
