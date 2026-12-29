package de.memoryscan.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** Jede verwendete Kombination aus Schrift und Hintergrund braucht mindestens den Kontrast 4,5:1. */
class ContrastTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun pairs(c: ColorScheme) = listOf(
        Triple("Text", c.onBackground, c.background),
        Triple("Text auf Fläche", c.onSurface, c.surface),
        Triple("Nebentext", c.onSurfaceVariant, c.surface),
        Triple("Button", c.onPrimary, c.primary),
        Triple("Textbutton", c.primary, c.surface),
        Triple("Auswahl", c.onSecondaryContainer, c.secondaryContainer),
        Triple("Fehler", c.error, c.surface),
        Triple("Menü", c.onSurface, c.surfaceContainer),
        Triple("Dialogtext", c.onSurfaceVariant, c.surfaceContainerHigh),
        Triple("Dialogbutton", c.primary, c.surfaceContainerHigh),
        Triple("Meldung", c.inverseOnSurface, c.inverseSurface),
    )

    @Test
    fun allTextIsReadable() {
        val all = pairs(Light).map { "hell" to it } + pairs(Dark).map { "dunkel" to it } + listOf(
            "dunkel" to Triple("Hinweis im Editor", Marker, Dark.surface),
            "dunkel" to Triple("gewählter Menüpunkt", Marker, Dark.surfaceContainer),
            "dunkel" to Triple("Text auf Schwarz", Dark.onBackground, Color.Black),
            "dunkel" to Triple("Nebentext auf Schwarz", Dark.onSurfaceVariant, Color.Black),
            "beide" to Triple("Markierung", OnMarker, Marker),
        )
        val weak = all.map { (mode, p) -> "$mode ${p.first}" to contrast(p.second, p.third) }.filter { it.second < 4.5f }
        assertTrue("Zu wenig Kontrast: $weak", weak.isEmpty())
    }
}
