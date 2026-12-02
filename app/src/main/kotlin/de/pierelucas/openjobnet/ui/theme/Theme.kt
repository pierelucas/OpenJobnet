package de.pierelucas.openjobnet.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
    onPrimary = if (accent == Accent.Blue) DarkBackground else androidx.compose.ui.graphics.Color.White,
    primaryContainer = DarkSurfaceHigh,
    onPrimaryContainer = DarkOnBackground,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnBackground,
    surfaceVariant = DarkSurfaceHigh,
    onSurfaceVariant = DarkMuted,
    outline = DarkOutline,
    outlineVariant = DarkOutline,
    error = DarkError,
    onError = androidx.compose.ui.graphics.Color.White,
    secondaryContainer = DarkSurfaceHigh,
    onSecondaryContainer = DarkOnBackground,
)

private fun lightScheme(accent: Accent) = lightColorScheme(
    primary = if (accent == Accent.Blue) BlueLight else GreenLight,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = LightSurfaceHigh,
    onPrimaryContainer = LightOnBackground,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnBackground,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightMuted,
    outline = LightOutline,
    outlineVariant = LightOutline,
    error = LightError,
    onError = androidx.compose.ui.graphics.Color.White,
    secondaryContainer = LightSurfaceHigh,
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
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            content = content,
        )
    }
}
