package app.moneypilot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Palette de marque, identique sur tous les téléphones (plus de couleurs tirées du fond d'écran).
val IncomeGreen = Color(0xFF16975A)
val IncomeGreenDark = Color(0xFF34C77B)
val ExpenseRed = Color(0xFFD93A3A)
val ExpenseRedDark = Color(0xFFFF6B6B)

/** Bloc de tête de l'accueil (texte blanc par-dessus). */
val EnTeteClair = Color(0xFF0A4A52)
val EnTeteSombre = Color(0xFF0E3A41)

/** Dégradé des cartes mises en avant (écran Économies). */
val HeroStart = Color(0xFF0A4A52)
val HeroEnd = Color(0xFF0A5C63)
val HeroStartDark = Color(0xFF0E3A41)
val HeroEndDark = Color(0xFF0F4A52)

private val Light = lightColorScheme(
    primary = Color(0xFF0A5C63), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3ECEE), onPrimaryContainer = Color(0xFF04353A),
    secondary = Color(0xFF5B6B86), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDFEBEC), onSecondaryContainer = Color(0xFF12292D),
    tertiary = Color(0xFF7A5AF8), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFECE6FF), onTertiaryContainer = Color(0xFF2B1873),
    background = Color(0xFFF4F7F7), onBackground = Color(0xFF111517),
    surface = Color(0xFFF4F7F7), onSurface = Color(0xFF111517),
    surfaceVariant = Color(0xFFE6EAF2), onSurfaceVariant = Color(0xFF5A6478),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF7F8FC), surfaceContainerHighest = Color.White,
    outline = Color(0xFFC9D0DD), outlineVariant = Color(0xFFE1E5EE),
    error = Color(0xFFD93A3A), onError = Color.White,
    errorContainer = Color(0xFFFDE4E4), onErrorContainer = Color(0xFF6B0F0F),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6FC7CE), onPrimary = Color(0xFF00363B),
    primaryContainer = Color(0xFF0F4A52), onPrimaryContainer = Color(0xFFD3ECEE),
    secondary = Color(0xFFA9B4C8), onSecondary = Color(0xFF1B2638),
    secondaryContainer = Color(0xFF252C39), onSecondaryContainer = Color(0xFFE1E6EF),
    tertiary = Color(0xFFB9A6FF), onTertiary = Color(0xFF2B1873),
    tertiaryContainer = Color(0xFF2E2552), onTertiaryContainer = Color(0xFFE9E2FF),
    background = Color(0xFF0F1218), onBackground = Color(0xFFE7EAF0),
    surface = Color(0xFF0F1218), onSurface = Color(0xFFE7EAF0),
    surfaceVariant = Color(0xFF232937), onSurfaceVariant = Color(0xFF9AA3B5),
    surfaceContainerLowest = Color(0xFF0B0E13), surfaceContainerLow = Color(0xFF151922),
    surfaceContainer = Color(0xFF1A1F29), surfaceContainerHigh = Color(0xFF1F2531), surfaceContainerHighest = Color(0xFF1A1F29),
    outline = Color(0xFF3A4252), outlineVariant = Color(0xFF2A3140),
    error = Color(0xFFFF6B6B), onError = Color(0xFF4A0B0B),
    errorContainer = Color(0xFF4A1D22), onErrorContainer = Color(0xFFFFD9D9),
)

private val MpShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val MpTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.Bold),
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Thème sombre en cours (suit le thème appliqué, pas seulement le réglage du téléphone). */
@Composable
fun isDarkUi() = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
fun incomeColor() = if (isDarkUi()) IncomeGreenDark else IncomeGreen

@Composable
fun expenseColor() = if (isDarkUi()) ExpenseRedDark else ExpenseRed

@Composable
fun MoneyPilotTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = MpShapes, typography = MpTypography, content = content)
}
