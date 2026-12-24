package com.dragon.downloader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = DragonRedLight,
    onPrimary = Color(0xFF2B0504),
    primaryContainer = DragonRedContainerDark,
    onPrimaryContainer = Color(0xFFFFDAD6),
    secondary = Color(0xFF9FB0CC),
    onSecondary = Color(0xFF141B26),
    background = SlateDarkBg,
    onBackground = Color(0xFFEDF0F5),
    surface = SlateDarkSurface,
    onSurface = Color(0xFFEDF0F5),
    surfaceVariant = SlateDarkSurfaceHigh,
    onSurfaceVariant = Color(0xFFA8B1C2),
    outline = SlateDarkOutline,
)

private val LightColors = lightColorScheme(
    primary = DragonRed,
    onPrimary = Color.White,
    primaryContainer = DragonRedContainerLight,
    onPrimaryContainer = Color(0xFF410002),
    secondary = Color(0xFF4B5C78),
    onSecondary = Color.White,
    background = SlateLightBg,
    onBackground = Color(0xFF141820),
    surface = SlateLightSurface,
    onSurface = Color(0xFF141820),
    surfaceVariant = SlateLightSurfaceHigh,
    onSurfaceVariant = Color(0xFF566074),
    outline = SlateLightOutline,
)

@Composable
fun DragonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = DragonTypography,
        content = content,
    )
}
