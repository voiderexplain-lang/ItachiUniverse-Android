package com.itachi.universe.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.itachi.universe.R
import com.itachi.universe.UI

data class AccentPreset(
    val key: String,
    val name: String,
    val darkPrimary: Color,
    val darkContainer: Color,
    val darkOnContainer: Color,
    val lightPrimary: Color,
    val lightContainer: Color,
    val lightOnContainer: Color,
)

val AccentPresets = listOf(
    AccentPreset("red", "Crimson Red", Color(0xFFE53950), Color(0xFF4A0D16), Color(0xFFFFD9DC), Color(0xFFD6183A), Color(0xFFFFDAD9), Color(0xFF410006)),
    AccentPreset("ocean", "Ocean Blue", Color(0xFF3B82F6), Color(0xFF102A54), Color(0xFFD6E6FF), Color(0xFF1D4ED8), Color(0xFFDBEAFE), Color(0xFF0A1E46)),
    AccentPreset("emerald", "Emerald Green", Color(0xFF10B981), Color(0xFF063B2B), Color(0xFFCFFAEA), Color(0xFF047857), Color(0xFFD1FAE5), Color(0xFF022C22)),
    AccentPreset("violet", "Royal Purple", Color(0xFFA855F7), Color(0xFF341457), Color(0xFFEFDBFF), Color(0xFF7E22CE), Color(0xFFF3E8FF), Color(0xFF2B084D)),
    AccentPreset("amber", "Sunset Amber", Color(0xFFF59E0B), Color(0xFF472C04), Color(0xFFFFECC4), Color(0xFFB45309), Color(0xFFFEF3C7), Color(0xFF3B1E02)),
    AccentPreset("rose", "Neon Pink", Color(0xFFEC4899), Color(0xFF4C1130), Color(0xFFFFD6EB), Color(0xFFBE185D), Color(0xFFFCE7F3), Color(0xFF460823)),
)

fun accentForKey(key: String?): AccentPreset = AccentPresets.firstOrNull { it.key == key } ?: AccentPresets[0]

private fun buildDarkScheme(a: AccentPreset): ColorScheme = darkColorScheme(
    primary = a.darkPrimary,
    onPrimary = Color.White,
    primaryContainer = a.darkContainer,
    onPrimaryContainer = a.darkOnContainer,
    secondary = a.darkOnContainer.copy(alpha = 0.86f),
    onSecondary = Color(0xFF201A1B),
    secondaryContainer = Color(0xFF2B2426),
    onSecondaryContainer = a.darkOnContainer,
    tertiary = Color(0xFFE9C08A),
    background = Color(0xFF0B0B0C),
    onBackground = Color(0xFFECE7E8),
    surface = Color(0xFF0B0B0C),
    onSurface = Color(0xFFECE7E8),
    surfaceVariant = Color(0xFF262324),
    onSurfaceVariant = Color(0xFFB7ADAF),
    surfaceContainerLowest = Color(0xFF070708),
    surfaceContainerLow = Color(0xFF121112),
    surfaceContainer = Color(0xFF161516),
    surfaceContainerHigh = Color(0xFF1D1B1C),
    surfaceContainerHighest = Color(0xFF262324),
    outline = Color(0xFF5A5154),
    outlineVariant = Color(0xFF3A3436),
    error = Color(0xFFFFB4AB),
)

private fun buildLightScheme(a: AccentPreset): ColorScheme = lightColorScheme(
    primary = a.lightPrimary,
    onPrimary = Color.White,
    primaryContainer = a.lightContainer,
    onPrimaryContainer = a.lightOnContainer,
    secondary = Color(0xFF6B5A5E),
    onSecondary = Color.White,
    secondaryContainer = a.lightContainer,
    onSecondaryContainer = a.lightOnContainer,
    tertiary = Color(0xFF745B2F),
    background = Color(0xFFF3F4F8),
    onBackground = Color(0xFF1F1A1B),
    surface = Color(0xFFF3F4F8),
    onSurface = Color(0xFF1F1A1B),
    surfaceVariant = Color(0xFFEEF0F6),
    onSurfaceVariant = Color(0xFF51474A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFEEF0F6),
    outline = Color(0xFF7D6F72),
    outlineVariant = Color(0xFFE3E7F0),
    error = Color(0xFFBA1A1A),
)

private val Poppins = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_bold, FontWeight.Bold),
)

/** Headlines: Inter Display, tight and heavy, so titles feel designed instead of default. */
val DisplayFont = FontFamily(
    Font(R.font.inter_display_bold, FontWeight.Bold),
    Font(R.font.inter_display_extrabold, FontWeight.ExtraBold),
)

private fun TextStyle.p(): TextStyle = copy(fontFamily = Poppins)

private fun poppinsTypography(): Typography {
    val b = Typography()
    return Typography(
        displayLarge = b.displayLarge.p(), displayMedium = b.displayMedium.p(), displaySmall = b.displaySmall.p(),
        headlineLarge = b.headlineLarge.p(), headlineMedium = b.headlineMedium.p(), headlineSmall = b.headlineSmall.p(),
        titleLarge = b.titleLarge.p(), titleMedium = b.titleMedium.p(), titleSmall = b.titleSmall.p(),
        bodyLarge = b.bodyLarge.p(), bodyMedium = b.bodyMedium.p(), bodySmall = b.bodySmall.p(),
        labelLarge = b.labelLarge.p(), labelMedium = b.labelMedium.p(), labelSmall = b.labelSmall.p(),
    )
}

private val ItachiShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(36.dp),
)

@Composable
fun ItachiTheme(dark: Boolean, accentKey: String? = null, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val preset = accentForKey(accentKey ?: UI.themeAccent(ctx))
    MaterialTheme(
        colorScheme = if (dark) buildDarkScheme(preset) else buildLightScheme(preset),
        typography = poppinsTypography(),
        shapes = ItachiShapes,
        content = content,
    )
}
