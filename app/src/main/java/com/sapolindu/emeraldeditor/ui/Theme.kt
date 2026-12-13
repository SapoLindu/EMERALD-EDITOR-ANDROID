package com.sapolindu.emeraldeditor.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E8E4F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB8F0CE),
    onPrimaryContainer = Color(0xFF00210F),
    background = Color(0xFFF6FBF7),
    onBackground = Color(0xFF171D19),
    surface = Color(0xFFF6FBF7),
    onSurface = Color(0xFF171D19),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6FDB9A),
    onPrimary = Color(0xFF00391B),
    primaryContainer = Color(0xFF00522A),
    onPrimaryContainer = Color(0xFFB8F0CE),
    background = Color(0xFF0F1512),
    onBackground = Color(0xFFDFE4DE),
    surface = Color(0xFF0F1512),
    onSurface = Color(0xFFDFE4DE),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun EmeraldTheme(content: @Composable () -> Unit) {
    // telas estreitas: encolhe um pouco tudo (até 85%) sem mexer no tamanho de fonte do usuário
    val density = LocalDensity.current
    val scale = (LocalConfiguration.current.screenWidthDp / 400f).coerceIn(0.85f, 1f)
    CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale)) {
        MaterialTheme(
            colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
            content = content,
        )
    }
}
