package de.memoryscan.app.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.memoryscan.app.R
import de.memoryscan.app.container
import de.memoryscan.app.ui.ScanCorners
import de.memoryscan.app.ui.theme.Marker
import kotlinx.coroutines.flow.map

@Composable
fun HomeScreen(
    onSingleScan: () -> Unit,
    onMassScan: () -> Unit,
    onSettings: () -> Unit,
    onGallery: () -> Unit,
) {
    val scans = LocalContext.current.container.scans
    val reviewCount by remember { scans.toReview.map { it.size } }.collectAsStateWithLifecycle(0)

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.padding(top = 40.dp), contentAlignment = Alignment.Center) {
                Text(
                    "MemoryScan",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 18.dp),
                )
                ScanCorners(Marker, Modifier.matchParentSize())
            }
            Spacer(Modifier.weight(1f))
            Column(
                Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MainButton("Einzelfoto scannen", "Zuschnitt und Farben selbst anpassen", onSingleScan)
                MainButton("Massenscan", "Viele Fotos nacheinander, ohne Unterbrechung", onMassScan)
            }
            Spacer(Modifier.weight(1.4f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                RoundButton(R.drawable.ic_settings, "Einstellungen", onClick = onSettings)
                RoundButton(
                    R.drawable.ic_images, "Gescannte Bilder",
                    note = if (reviewCount > 0) "$reviewCount zu prüfen" else null,
                    onClick = onGallery,
                )
            }
        }
    }
}

@Composable
private fun MainButton(title: String, subtitle: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp),
        contentPadding = ButtonDefaults.ContentPadding,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun RoundButton(@DrawableRes icon: Int, label: String, note: String? = null, onClick: () -> Unit) {
    Column(Modifier.widthIn(min = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(onClick = onClick, shape = CircleShape, modifier = Modifier.size(68.dp)) {
            Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(28.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        // Leerer Text hält beide Buttons auf gleicher Höhe.
        Text(note.orEmpty(), style = MaterialTheme.typography.labelMedium)
    }
}
