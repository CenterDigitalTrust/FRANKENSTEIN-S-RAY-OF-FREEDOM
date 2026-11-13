package app.companion.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * Спокойная палитра: приглушённый сине-зелёный и тёплый серый.
 * Пары «цвет / цвет на нём» подобраны с контрастом не ниже 4.5:1 (WCAG AA).
 * Красный оставлен только для ошибок и экрана помощи, чтобы не тревожить без причины.
 */
private val Teal40 = Color(0xFF2F6B6B)
private val Teal80 = Color(0xFF9CD1CF)
private val Teal90 = Color(0xFFB8EDEB)
private val Teal10 = Color(0xFF002020)
private val Slate40 = Color(0xFF4A6366)
private val Slate80 = Color(0xFFB1CBCE)
private val Sand40 = Color(0xFF6B5D3F)
private val Sand80 = Color(0xFFD8C6A0)
private val Neutral99 = Color(0xFFFAFDFC)
private val Neutral10 = Color(0xFF191C1C)
private val Neutral90 = Color(0xFFE0E3E2)
private val Neutral6 = Color(0xFF101414)
private val Error40 = Color(0xFFB3261E)
private val Error80 = Color(0xFFF2B8B5)

internal val CalmLightColors: ColorScheme = lightColorScheme(
    primary = Teal40,
    onPrimary = Color.White,
    primaryContainer = Teal90,
    onPrimaryContainer = Teal10,
    secondary = Slate40,
    onSecondary = Color.White,
    tertiary = Sand40,
    onTertiary = Color.White,
    background = Neutral99,
    onBackground = Neutral10,
    surface = Neutral99,
    onSurface = Neutral10,
    error = Error40,
    onError = Color.White,
)

internal val CalmDarkColors: ColorScheme = darkColorScheme(
    primary = Teal80,
    onPrimary = Color(0xFF003737),
    primaryContainer = Color(0xFF124F4F),
    onPrimaryContainer = Teal90,
    secondary = Slate80,
    onSecondary = Color(0xFF1C3437),
    tertiary = Sand80,
    onTertiary = Color(0xFF3B2F15),
    background = Neutral6,
    onBackground = Neutral90,
    surface = Neutral6,
    onSurface = Neutral90,
    error = Error80,
    onError = Color(0xFF601410),
)

/** Типографика с крупным основным текстом: текст согласия и подсказки читаются без напряжения. */
internal val CompanionTypography: Typography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 26.sp),
        bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
        labelLarge = labelLarge.copy(fontSize = 16.sp),
    )
}

/**
 * Тема Companion. [dynamicColor] по умолчанию выключен: своя палитра проверена на контраст,
 * а цвета обоев могут оказаться тревожными или малоконтрастными.
 */
@Composable
fun CompanionTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> CalmDarkColors
        else -> CalmLightColors
    }
    MaterialTheme(colorScheme = colors, typography = CompanionTypography, content = content)
}
