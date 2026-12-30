package com.local.htmlreader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

private val Ink = Color(0xFF20594C)
private val Paper = Color(0xFFF9F9F4)
private val Light = lightColorScheme(
    primary = Ink, onPrimary = Color.White, primaryContainer = Color(0xFFD9EAE0),
    onPrimaryContainer = Color(0xFF163E34), secondary = Color(0xFF45695F),
    secondaryContainer = Color(0xFFE2ECE5), onSecondaryContainer = Ink,
    background = Paper, surface = Paper, onSurface = Color(0xFF202E29),
    onBackground = Color(0xFF202E29), onSurfaceVariant = Color(0xFF5B6963),
    surfaceContainer = Color(0xFFEFF2EB), surfaceContainerLow = Color(0xFFF4F6F0),
    surfaceContainerHigh = Color(0xFFE7ECE5), surfaceContainerHighest = Color(0xFFE5EBE5),
    surfaceVariant = Color(0xFFE8EFE7), outline = Color(0xFF73837C), outlineVariant = Color(0xFFD6DFD8)
)
private val Night = Color(0xFF111A17)
private val Dark = darkColorScheme(
    primary = Color(0xFF9CD4BD), onPrimary = Color(0xFF103D31), primaryContainer = Color(0xFF24473D),
    onPrimaryContainer = Color(0xFFC6ECDC), secondary = Color(0xFFB1CCC0),
    secondaryContainer = Color(0xFF29453B), onSecondaryContainer = Color(0xFFC6ECDC),
    background = Night, surface = Night, onSurface = Color(0xFFE2ECE4),
    onBackground = Color(0xFFE2ECE4), onSurfaceVariant = Color(0xFFAABCB2),
    surfaceContainer = Color(0xFF1D2924), surfaceContainerLow = Color(0xFF19241F),
    surfaceContainerHigh = Color(0xFF24332D), surfaceContainerHighest = Color(0xFF30433B),
    surfaceVariant = Color(0xFF293B34), outline = Color(0xFF8B9E95), outlineVariant = Color(0xFF36483F)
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
