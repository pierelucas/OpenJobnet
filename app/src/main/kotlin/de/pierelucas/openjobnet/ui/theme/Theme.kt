package de.pierelucas.openjobnet.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import de.pierelucas.openjobnet.session.Accent
import de.pierelucas.openjobnet.session.ThemeMode

private fun android.content.Context.findActivity(): Activity? {
    var context: android.content.Context = this
    while (context is android.content.ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

private fun darkScheme(accent: Accent) = darkColorScheme(
    primary = if (accent == Accent.Blue) BlueDark else GreenDark,
    onPrimary = DarkBackground,
    primaryContainer = if (accent == Accent.Blue) Color(0xFF223D62) else Color(0xFF214736),
    onPrimaryContainer = DarkOnBackground,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnBackground,
    surfaceVariant = DarkSurfaceHigh,
    onSurfaceVariant = DarkMuted,
    outline = DarkOutline,
    outlineVariant = Color(0xFF36494B),
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = DarkSurfaceHigh,
    surfaceContainerHighest = DarkSurfaceHigh,
    surfaceTint = if (accent == Accent.Blue) BlueDark else GreenDark,
    error = DarkError,
    onError = DarkBackground,
    secondaryContainer = if (accent == Accent.Blue) Color(0xFF223D62) else Color(0xFF214736),
    onSecondaryContainer = DarkOnBackground,
)

private fun lightScheme(accent: Accent) = lightColorScheme(
    primary = if (accent == Accent.Blue) BlueLight else GreenLight,
    onPrimary = Color.White,
    primaryContainer = if (accent == Accent.Blue) Color(0xFFDCE9FF) else Color(0xFFD8F1E3),
    onPrimaryContainer = LightOnBackground,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnBackground,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightMuted,
    outline = LightOutline,
    outlineVariant = Color(0xFFD4E1E2),
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = LightSurfaceHigh,
    surfaceTint = if (accent == Accent.Blue) BlueLight else GreenLight,
    error = LightError,
    onError = Color.White,
    secondaryContainer = if (accent == Accent.Blue) Color(0xFFDCE9FF) else Color(0xFFD8F1E3),
    onSecondaryContainer = LightOnBackground,
)

@Composable
fun OpenJobnetTheme(
    themeMode: ThemeMode = ThemeMode.System,
    accent: Accent = Accent.Green,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity()
            val window = activity?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(
        colorScheme = if (dark) darkScheme(accent) else lightScheme(accent),
        shapes = Shapes(
            small = RoundedCornerShape(8.dp),
            medium = RoundedCornerShape(12.dp),
            large = RoundedCornerShape(16.dp),
            extraLarge = RoundedCornerShape(24.dp),
        ),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            content = content,
        )
    }
}
