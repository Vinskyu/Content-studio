package com.contentstudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightColorScheme = lightColorScheme(
    primary = StudioDesignSystem.Accent,
    onPrimary = StudioDesignSystem.TextOnLight,
    primaryContainer = StudioDesignSystem.BgElevated,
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
        colorScheme = LightColorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content,
    )
}
