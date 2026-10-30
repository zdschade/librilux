package com.librilux.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

data class IndustrialColors(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val gridLine: Color,
    val inkPrimary: Color,
    val inkMuted: Color,
    val accentOrange: Color,
    val accentRed: Color,
    val isDark: Boolean
)

val LocalIndustrialColors = staticCompositionLocalOf {
    IndustrialColors(
        background = PitchBlack,
        surface = CarbonSurface,
        surfaceElevated = CarbonElevated,
        gridLine = DarkGridHairline,
        inkPrimary = WarmPaper,
        inkMuted = DarkMutedText,
        accentOrange = InternationalOrange,
        accentRed = SignalRed,
        isDark = true
    )
}

private val DarkColorScheme = darkColorScheme(
    primary = InternationalOrange,
    onPrimary = PitchBlack,
    secondary = SignalRed,
    onSecondary = WarmPaper,
    background = PitchBlack,
    onBackground = WarmPaper,
    surface = CarbonSurface,
    onSurface = WarmPaper,
    surfaceVariant = CarbonElevated,
    onSurfaceVariant = DarkMutedText,
    outline = DarkGridHairline
)

private val LightColorScheme = lightColorScheme(
    primary = InternationalOrange,
    onPrimary = WarmPaper,
    secondary = SignalRed,
    onSecondary = WarmPaper,
    background = WarmPaper,
    onBackground = DeepInk,
    surface = AnodizedSurface,
    onSurface = DeepInk,
    surfaceVariant = AnodizedElevated,
    onSurfaceVariant = LightMutedText,
    outline = LightGridHairline
)

object LibriluxTheme {
    val colors: IndustrialColors
        @Composable
        @ReadOnlyComposable
        get() = LocalIndustrialColors.current
}

@Composable
fun LibriluxTheme(
    darkTheme: Boolean = true, // Dark mode is default per spec
    content: @Composable () -> Unit
) {
    val industrialColors = if (darkTheme) {
        IndustrialColors(
            background = PitchBlack,
            surface = CarbonSurface,
            surfaceElevated = CarbonElevated,
            gridLine = DarkGridHairline,
            inkPrimary = WarmPaper,
            inkMuted = DarkMutedText,
            accentOrange = InternationalOrange,
            accentRed = SignalRed,
            isDark = true
        )
    } else {
        IndustrialColors(
            background = WarmPaper,
            surface = AnodizedSurface,
            surfaceElevated = AnodizedElevated,
            gridLine = LightGridHairline,
            inkPrimary = DeepInk,
            inkMuted = LightMutedText,
            accentOrange = InternationalOrange,
            accentRed = SignalRed,
            isDark = false
        )
    }

    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalIndustrialColors provides industrialColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LibriluxTypography,
            content = content
        )
    }
}

