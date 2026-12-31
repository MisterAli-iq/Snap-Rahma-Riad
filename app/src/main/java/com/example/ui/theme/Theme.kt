package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val VelvetDarkColorScheme = darkColorScheme(
    primary = SpotlightGold,
    onPrimary = ObsidianCanvas,
    primaryContainer = Color(0xFF3A310B),
    onPrimaryContainer = ChampagneTint,
    secondary = AmberAccent,
    onSecondary = ObsidianCanvas,
    secondaryContainer = Color(0xFF332615),
    onSecondaryContainer = Color(0xFFFFDDA8),
    tertiary = EmeraldSaved,
    onTertiary = ObsidianCanvas,
    background = ObsidianCanvas,
    onBackground = PearlInk,
    surface = ObsidianSurface,
    onSurface = PearlInk,
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = MistInk,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianCard,
    surfaceContainerHigh = ObsidianElevated,
    surfaceContainerHighest = Color(0xFF2E3344),
    outline = ObsidianOutline,
    outlineVariant = Color(0xFF232735),
    error = CoralError,
    onError = Color.White,
)

private val WarmLightColorScheme = lightColorScheme(
    primary = DeepGold,
    onPrimary = Color.White,
    primaryContainer = ChampagneTint,
    onPrimaryContainer = EspressoInk,
    secondary = AmberAccent,
    onSecondary = EspressoInk,
    tertiary = EmeraldSaved,
    onTertiary = EspressoInk,
    background = AlabasterCanvas,
    onBackground = EspressoInk,
    surface = AlabasterSurface,
    onSurface = EspressoInk,
    surfaceVariant = AlabasterCard,
    onSurfaceVariant = SlateInk,
    outline = AlabasterOutline,
    error = CoralError,
    onError = Color.White,
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun RahmaStoriesTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) VelvetDarkColorScheme else WarmLightColorScheme

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content,
        )
    }
}
