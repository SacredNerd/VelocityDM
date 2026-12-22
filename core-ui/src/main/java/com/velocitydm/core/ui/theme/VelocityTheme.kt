package com.velocitydm.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val VelocityDarkColorScheme = darkColorScheme(
    primary = ObsidianColors.PureWhite,
    onPrimary = ObsidianColors.Background,
    secondary = ObsidianColors.ElectricMint,
    onSecondary = ObsidianColors.Background,
    tertiary = ObsidianColors.NeoGold,
    onTertiary = ObsidianColors.Background,
    background = ObsidianColors.Background,
    onBackground = ObsidianColors.PureWhite,
    surface = ObsidianColors.ElevatedCard,
    onSurface = ObsidianColors.PureWhite,
    surfaceVariant = ObsidianColors.SubtleSurface,
    onSurfaceVariant = ObsidianColors.MutedText,
    outline = ObsidianColors.HairlineBorder,
    error = ObsidianColors.CoralRed,
    onError = ObsidianColors.PureWhite
)

@Composable
fun VelocityTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VelocityDarkColorScheme,
        typography = NeoPopTypography.Material3Typography,
        content = content
    )
}
