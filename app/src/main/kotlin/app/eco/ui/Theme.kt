package app.eco.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF100E11)
val Card = Color(0xFF1D1A1F)
val CardHigh = Color(0xFF2A262D)
val Accent = Color(0xFFFF7A45)
val OnAccent = Color(0xFF260D02)
val Paper = Color(0xFFF6F1EE)
val Muted = Color(0xFFAFA7AC)

private val scheme = darkColorScheme(
    primary = Accent, onPrimary = OnAccent,
    primaryContainer = Accent, onPrimaryContainer = OnAccent,
    secondaryContainer = CardHigh, onSecondaryContainer = Paper,
    background = Ink, onBackground = Paper,
    surface = Ink, onSurface = Paper,
    surfaceVariant = CardHigh, onSurfaceVariant = Muted,
    surfaceContainerLowest = Ink, surfaceContainerLow = Card, surfaceContainer = Card,
    surfaceContainerHigh = Card, surfaceContainerHighest = CardHigh,
    outline = Color(0xFF6E666C), outlineVariant = Color(0xFF4F4853),
    error = Color(0xFFFFB4AB),
)

private val type = Typography().run {
    copy(
        headlineLarge = headlineLarge.tight(28, FontWeight.ExtraBold),
        headlineMedium = headlineMedium.tight(24, FontWeight.ExtraBold),
        titleLarge = titleLarge.tight(20, FontWeight.Bold),
        titleMedium = titleMedium.tight(16, FontWeight.SemiBold),
    )
}

private fun TextStyle.tight(size: Int, weight: FontWeight) =
    copy(fontSize = size.sp, lineHeight = (size * 1.2).sp, fontWeight = weight, letterSpacing = (-0.015).em)

@Composable
fun EcoTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = type, content = content)
