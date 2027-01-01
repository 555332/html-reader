package com.local.htmlreader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

private val Ink = Color(0xFF425D7A)
private val Paper = Color(0xFFFAF9F6)
private val Light = lightColorScheme(
    primary = Ink, onPrimary = Color.White, primaryContainer = Color(0xFFEFEBE4),
    onPrimaryContainer = Color(0xFF292F39), secondary = Color(0xFF526176),
    secondaryContainer = Color(0xFFE8EBF0), onSecondaryContainer = Ink,
    background = Paper, surface = Paper, onSurface = Color(0xFF262A31),
    onBackground = Color(0xFF262A31), onSurfaceVariant = Color(0xFF61656D),
    surfaceContainer = Color(0xFFF0EFEC), surfaceContainerLow = Color(0xFFF6F5F2),
    surfaceContainerHigh = Color(0xFFEBEAE7), surfaceContainerHighest = Color(0xFFE6E5E2),
    surfaceVariant = Color(0xFFE9E9E9), outline = Color(0xFF777A80), outlineVariant = Color(0xFFDDDCD8)
)
private val Night = Color(0xFF181A1E)
private val Dark = darkColorScheme(
    primary = Color(0xFFB2CAE9), onPrimary = Color(0xFF18304F), primaryContainer = Color(0xFF2B3039),
    onPrimaryContainer = Color(0xFFE4E8EF), secondary = Color(0xFFBDC7D5),
    secondaryContainer = Color(0xFF373F4B), onSecondaryContainer = Color(0xFFE4E8EF),
    background = Night, surface = Night, onSurface = Color(0xFFE8E8E9),
    onBackground = Color(0xFFE8E8E9), onSurfaceVariant = Color(0xFFBDC0C7),
    surfaceContainer = Color(0xFF23252A), surfaceContainerLow = Color(0xFF202227),
    surfaceContainerHigh = Color(0xFF2B2E34), surfaceContainerHighest = Color(0xFF34383F),
    surfaceVariant = Color(0xFF30333A), outline = Color(0xFF91969D), outlineVariant = Color(0xFF41444C)
)
private val type = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold)
    )
}

@Composable
fun HtmlReaderTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = type, content = content)
}
