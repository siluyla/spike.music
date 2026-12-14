package dev.lsm.spike.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val NightColors = darkColorScheme(
    primary = Color(0xFFE5B08D),
    onPrimary = Color(0xFF24150F),
    primaryContainer = Color(0xFF5A3928),
    onPrimaryContainer = Color(0xFFFFDDC5),
    secondary = Color(0xFFD8A27D),
    onSecondary = Color(0xFF2C190F),
    secondaryContainer = Color(0xFF493023),
    onSecondaryContainer = Color(0xFFF6DCC9),
    tertiary = Color(0xFFC78965),
    onTertiary = Color(0xFF2B160C),
    tertiaryContainer = Color(0xFF4B2D1E),
    onTertiaryContainer = Color(0xFFFFDCC5),
    background = Color(0xFF15110F),
    onBackground = Color(0xFFF3EBE5),
    surface = Color(0xFF1C1714),
    onSurface = Color(0xFFF3EBE5),
    surfaceVariant = Color(0xFF332720),
    onSurfaceVariant = Color(0xFFD0BEB2),
    surfaceContainerLowest = Color(0xFF110D0B),
    surfaceContainerLow = Color(0xFF1C1714),
    surfaceContainer = Color(0xFF211A16),
    surfaceContainerHigh = Color(0xFF29201B),
    surfaceContainerHighest = Color(0xFF332720),
    surfaceDim = Color(0xFF15110F),
    surfaceBright = Color(0xFF3B2E26),
    outline = Color(0xFF8A6A56),
    outlineVariant = Color(0xFF4A382D),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF000000),
    errorContainer = Color(0xFF3B0A10),
    onErrorContainer = Color(0xFFFFB3BA),
    inverseSurface = Color(0xFFF3EBE5),
    inverseOnSurface = Color(0xFF211812),
    inversePrimary = Color(0xFF87432D),
    surfaceTint = Color(0xFFE5B08D)
)

private val DayColors = lightColorScheme(
    primary = Color(0xFF87472F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF3D8C6),
    onPrimaryContainer = Color(0xFF32190F),
    secondary = Color(0xFF9A5A3A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF1D8C8),
    onSecondaryContainer = Color(0xFF351B10),
    tertiary = Color(0xFFAE6C47),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF6DDCC),
    onTertiaryContainer = Color(0xFF3A1D10),
    background = Color(0xFFF6F0EA),
    onBackground = Color(0xFF261B15),
    surface = Color(0xFFFFFAF5),
    onSurface = Color(0xFF261B15),
    surfaceVariant = Color(0xFFEDE0D6),
    onSurfaceVariant = Color(0xFF69564B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBF4EE),
    surfaceContainer = Color(0xFFF4EAE2),
    surfaceContainerHigh = Color(0xFFEEE2D8),
    surfaceContainerHighest = Color(0xFFE8D9CE),
    surfaceDim = Color(0xFFE2D6CC),
    surfaceBright = Color(0xFFFFFAF5),
    outline = Color(0xFF927664),
    outlineVariant = Color(0xFFD5C2B4),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    inverseSurface = Color(0xFF33251C),
    inverseOnSurface = Color(0xFFF8EEE6),
    inversePrimary = Color(0xFFE5B08D),
    surfaceTint = Color(0xFF87472F)
)

private val SpikeShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

private val SpikeTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 34.sp, lineHeight = 40.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 30.sp, lineHeight = 36.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 26.sp, lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 27.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 14.sp
    )
)

@Composable
fun SpikeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) NightColors else DayColors,
        shapes = SpikeShapes,
        typography = SpikeTypography,
        content = content
    )
}
