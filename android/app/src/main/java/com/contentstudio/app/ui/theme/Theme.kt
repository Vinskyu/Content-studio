package com.contentstudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = StudioDesignSystem.TextPrimary,
    onPrimary = StudioDesignSystem.TextOnLight,
    primaryContainer = StudioDesignSystem.BgPressed,
    onPrimaryContainer = StudioDesignSystem.TextPrimary,
    background = StudioDesignSystem.BgCanvas,
    onBackground = StudioDesignSystem.TextPrimary,
    surface = StudioDesignSystem.BgSurface,
    onSurface = StudioDesignSystem.TextPrimary,
    surfaceVariant = StudioDesignSystem.BgElevated,
    onSurfaceVariant = StudioDesignSystem.TextSecondary,
    outline = StudioDesignSystem.DividerSubtle,
)

val AppShapes = Shapes(
    extraSmall = StudioDesignSystem.ShapeInner,
    small = StudioDesignSystem.ShapeInner,
    medium = StudioDesignSystem.ShapeButton,
    large = StudioDesignSystem.ShapeCard,
    extraLarge = StudioDesignSystem.ShapeSheet,
)

@Composable
fun ContentStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content,
    )
}
