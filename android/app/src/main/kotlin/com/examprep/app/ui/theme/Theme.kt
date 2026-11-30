package com.examprep.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF2E5AAC),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E2FF),
    onPrimaryContainer = Color(0xFF001A43),
    secondary = Color(0xFF00796B),
    secondaryContainer = Color(0xFFB2DFDB),
    tertiary = Color(0xFF8E4EC6),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB0C6FF),
    onPrimary = Color(0xFF002D6E),
    primaryContainer = Color(0xFF0F428F),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFF80CBC4),
    secondaryContainer = Color(0xFF00504A),
    tertiary = Color(0xFFDDB8FF),
)

/** Right / wrong answer colours, separate from the Material palette so they never change meaning. */
@Immutable
data class AnswerColors(
    val correctContainer: Color,
    val onCorrectContainer: Color,
    val correct: Color,
    val wrongContainer: Color,
    val onWrongContainer: Color,
    val wrong: Color,
)

private val LightAnswer = AnswerColors(
    correctContainer = Color(0xFFD4EDDA), onCorrectContainer = Color(0xFF0B3D1B), correct = Color(0xFF2E7D32),
    wrongContainer = Color(0xFFF8D7DA), onWrongContainer = Color(0xFF5C1219), wrong = Color(0xFFC62828),
)
private val DarkAnswer = AnswerColors(
    correctContainer = Color(0xFF1E4D2B), onCorrectContainer = Color(0xFFCDEFD6), correct = Color(0xFF81C784),
    wrongContainer = Color(0xFF5C1F24), onWrongContainer = Color(0xFFF8D7DA), wrong = Color(0xFFEF9A9A),
)

val LocalAnswerColors = staticCompositionLocalOf { LightAnswer }

@Composable
fun ExamPrepTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalAnswerColors provides if (dark) DarkAnswer else LightAnswer) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
