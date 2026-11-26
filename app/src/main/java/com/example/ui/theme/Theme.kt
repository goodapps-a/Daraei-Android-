package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DaraeiDarkColorScheme = darkColorScheme(
    primary = EmeraldBright,
    onPrimary = ObsidianBackground,
    primaryContainer = EmeraldContainerDark,
    onPrimaryContainer = MistLight,
    secondary = GoldAccent,
    onSecondary = ObsidianBackground,
    background = ObsidianBackground,
    onBackground = MistLight,
    surface = ObsidianSurface,
    onSurface = MistLight,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = MistMuted,
    error = LossRed,
)

private val DaraeiLightColorScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = IvorySurface,
    primaryContainer = EmeraldContainerLight,
    onPrimaryContainer = EmeraldDeep,
    secondary = GoldAccent,
    onSecondary = InkDark,
    background = IvoryBackground,
    onBackground = InkDark,
    surface = IvorySurface,
    onSurface = InkDark,
    surfaceVariant = IvorySurfaceVariant,
    onSurfaceVariant = InkMuted,
    error = LossRed,
)

@Composable
fun DaraeiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DaraeiDarkColorScheme else DaraeiLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = DaraeiTypography,
        content = content,
    )
}
