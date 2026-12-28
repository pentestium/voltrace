package com.voltrace.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voltrace.app.R

// Visual direction: bright and friendly. Near-white page, white cards with a hairline border,
// deep navy headings, slate body text, one strong blue for actions, mint for "on" states,
// violet for inbound traffic, red only for blocked or failed.
private val Light = lightColorScheme(
    primary = Color(0xFF0B63F6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE4EEFF),
    onPrimaryContainer = Color(0xFF0A3FA8),
    secondary = Color(0xFF475467),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFB5F7DD),
    onSecondaryContainer = Color(0xFF03311F),
    tertiary = Color(0xFF6B4EFF),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDE9FF),
    onTertiaryContainer = Color(0xFF3A22B8),
    error = Color(0xFFD92D20),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE4E2),
    onErrorContainer = Color(0xFF912018),
    background = Color(0xFFF9FAFB),
    onBackground = Color(0xFF03022E),
    surface = Color(0xFFF9FAFB),
    onSurface = Color(0xFF03022E),
    surfaceVariant = Color(0xFFF0F2F5),
    onSurfaceVariant = Color(0xFF475467),
    outline = Color(0xFFD0D5DD),
    outlineVariant = Color(0xFFEAECF0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF2F4F7),
    surfaceContainerHighest = Color(0xFFEAECF0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6C9DFF),
    onPrimary = Color(0xFF001A4D),
    primaryContainer = Color(0xFF12296A),
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = Color(0xFFA3ADC2),
    onSecondary = Color(0xFF0D1229),
    secondaryContainer = Color(0xFF0E4A36),
    onSecondaryContainer = Color(0xFFA6FDDD),
    tertiary = Color(0xFFB3A4FF),
    onTertiary = Color(0xFF1F1260),
    tertiaryContainer = Color(0xFF2A2163),
    onTertiaryContainer = Color(0xFFE4DEFF),
    error = Color(0xFFFF9C93),
    onError = Color(0xFF55160F),
    errorContainer = Color(0xFF55160F),
    onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF050818),
    onBackground = Color(0xFFF2F4F7),
    surface = Color(0xFF050818),
    onSurface = Color(0xFFF2F4F7),
    surfaceVariant = Color(0xFF161B36),
    onSurfaceVariant = Color(0xFFA3ADC2),
    outline = Color(0xFF3A4263),
    outlineVariant = Color(0xFF1E2444),
    surfaceContainerLowest = Color(0xFF0D1229),
    surfaceContainerLow = Color(0xFF0D1229),
    surfaceContainer = Color(0xFF0D1229),
    surfaceContainerHigh = Color(0xFF161B36),
    surfaceContainerHighest = Color(0xFF1E2444),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(15.dp),
    large = RoundedCornerShape(15.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

// Figtree (SIL Open Font License), one variable file used at four weights.
@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: FontWeight) = Font(
    R.font.figtree, weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val Figtree = FontFamily(
    figtree(FontWeight.Normal),
    figtree(FontWeight.Medium),
    figtree(FontWeight.SemiBold),
    figtree(FontWeight.Bold),
)

private val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = Figtree),
        displayMedium = displayMedium.copy(fontFamily = Figtree),
        displaySmall = displaySmall.copy(fontFamily = Figtree),
        headlineLarge = headlineLarge.copy(fontFamily = Figtree, fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.copy(fontFamily = Figtree, fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontFamily = Figtree, fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontFamily = Figtree, fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontFamily = Figtree, fontWeight = FontWeight.Bold),
        titleSmall = titleSmall.copy(fontFamily = Figtree, fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontFamily = Figtree),
        bodyMedium = bodyMedium.copy(fontFamily = Figtree),
        bodySmall = bodySmall.copy(fontFamily = Figtree),
        labelLarge = labelLarge.copy(fontFamily = Figtree, fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.copy(fontFamily = Figtree, fontWeight = FontWeight.Medium),
        labelSmall = labelSmall.copy(fontFamily = Figtree, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun VoltraceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        shapes = AppShapes,
        typography = AppTypography,
        content = content,
    )
}
