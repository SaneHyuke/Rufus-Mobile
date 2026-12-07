package com.rufusmobile.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val BrandBlue = Color(0xFF3D5AFE)
private val BrandPurple = Color(0xFF5B4BDB)
private val BrandAccent = Color(0xFFFF8A3D)
private val LightBg = Color(0xFFF7F8FC)
private val LightSurface = Color(0xFFFFFFFF)
private val LightSurfaceAlt = Color(0xFFEEF1FA)
private val DarkBg = Color(0xFF11131A)
private val DarkSurface = Color(0xFF191C27)
private val DarkSurfaceAlt = Color(0xFF23283A)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF001257),
    secondary = BrandPurple,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE5DEFF),
    onSecondaryContainer = Color(0xFF1A0261),
    tertiary = BrandAccent,
    onTertiary = Color.White,
    background = LightBg,
    onBackground = Color(0xFF1A1C24),
    surface = LightSurface,
    onSurface = Color(0xFF1A1C24),
    surfaceVariant = LightSurfaceAlt,
    onSurfaceVariant = Color(0xFF44475A),
    outline = Color(0xFFC4C7D8),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB9C3FF),
    onPrimary = Color(0xFF00218C),
    primaryContainer = Color(0xFF1F3BC4),
    onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Color(0xFFCBBEFF),
    onSecondary = Color(0xFF321D76),
    secondaryContainer = Color(0xFF49358D),
    onSecondaryContainer = Color(0xFFE5DEFF),
    tertiary = Color(0xFFFFB68D),
    onTertiary = Color(0xFF532200),
    background = DarkBg,
    onBackground = Color(0xFFE3E2EA),
    surface = DarkSurface,
    onSurface = Color(0xFFE3E2EA),
    surfaceVariant = DarkSurfaceAlt,
    onSurfaceVariant = Color(0xFFC4C6D6),
    outline = Color(0xFF8E90A0),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

@Composable
fun RufusMobileTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = MaterialTheme.typography,
        content = content
    )
}
