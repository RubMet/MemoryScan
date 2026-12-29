package de.memoryscan.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.activity.compose.LocalActivity

/** Signalfarbe für alles, was die App erkennt oder zur Prüfung markiert. */
val Marker = Color(0xFFF0AE3C)
val OnMarker = Color(0xFF2B1D00)

internal val Light = lightColorScheme(
    primary = Color(0xFF17403F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE3E1),
    onPrimaryContainer = Color(0xFF0B2625),
    secondaryContainer = Color(0xFFCFE3E1),
    onSecondaryContainer = Color(0xFF0B2625),
    background = Color(0xFFF2F5F5),
    onBackground = Color(0xFF142020),
    surface = Color(0xFFF2F5F5),
    onSurface = Color(0xFF142020),
    onSurfaceVariant = Color(0xFF465655),
    outline = Color(0xFF6F807E),
)

internal val Dark = darkColorScheme(
    primary = Color(0xFF9CCFCB),
    onPrimary = Color(0xFF0B2625),
    primaryContainer = Color(0xFF24504E),
    onPrimaryContainer = Color(0xFFD9EEEC),
    secondaryContainer = Color(0xFF24504E),
    onSecondaryContainer = Color(0xFFD9EEEC),
    background = Color(0xFF0F1717),
    onBackground = Color(0xFFE2EAE9),
    surface = Color(0xFF0F1717),
    onSurface = Color(0xFFE2EAE9),
    onSurfaceVariant = Color(0xFFB3C2C0),
    outline = Color(0xFF7F908E),
)

@Composable
fun MemoryScanTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) Dark else Light
    MaterialTheme(colorScheme = colors) {
        // Ohne diese Vorgabe bleibt Text schwarz, sobald eine Fläche eine Farbe außerhalb des Schemas hat.
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
    }
}

/** Beim Übergang zwischen zwei dunklen Bildschirmen sind kurz beide offen. Nur vom UI-Thread benutzt. */
private var openDarkScreens = 0

/**
 * Kamera, Editor und Bildansicht sind immer dunkel, damit das Foto im Mittelpunkt steht.
 * Uhr und Symbole der Systemleisten werden solange hell dargestellt.
 */
@Composable
fun DarkScreenTheme(content: @Composable () -> Unit) {
    val window = LocalActivity.current?.window
    val view = LocalView.current
    val systemDark = isSystemInDarkTheme()
    DisposableEffect(window, view, systemDark) {
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        fun update() {
            val darkIcons = !systemDark && openDarkScreens == 0
            bars?.isAppearanceLightStatusBars = darkIcons
            bars?.isAppearanceLightNavigationBars = darkIcons
        }
        openDarkScreens++
        update()
        onDispose {
            openDarkScreens--
            update()
        }
    }
    MemoryScanTheme(dark = true, content = content)
}
