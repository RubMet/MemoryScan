package de.memoryscan.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.memoryscan.app.R
import de.memoryscan.app.container
import de.memoryscan.app.data.CameraSettings
import de.memoryscan.app.data.LightMode
import de.memoryscan.app.data.PhotoType
import de.memoryscan.app.data.Resolution
import de.memoryscan.app.ui.IconAction
import de.memoryscan.app.ui.SwitchRow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val settings by container.settings.settings.collectAsStateWithLifecycle(null)

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            scope.launch { container.settings.setFolder(uri.toString()) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Einstellungen") },
                navigationIcon = { IconAction(R.drawable.ic_back, "Zurück", onClick = onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val current = settings ?: return@Scaffold
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Speicherort", style = MaterialTheme.typography.titleMedium)
            Text(container.images.folderLabel(current.folderUri), style = MaterialTheme.typography.bodyLarge)
            if (current.folderUnavailable) {
                Text(
                    "Dieser Ordner ist nicht mehr erreichbar. Neue Scans landen in Pictures/MemoryScan, " +
                        "bis du einen anderen Ordner wählst.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "Ein neuer Ordner gilt für kommende Scans. Vorhandene Bilder bleiben, wo sie sind.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    try {
                        pickFolder.launch(null)
                    } catch (_: ActivityNotFoundException) {
                        scope.launch { snackbar.showSnackbar("Auf diesem Gerät gibt es keine Ordnerauswahl.") }
                    }
                }) { Text("Ordner wählen") }
                if (current.folderUri != null) {
                    TextButton(onClick = { scope.launch { container.settings.setFolder(null) } }) {
                        Text("Standardordner nutzen")
                    }
                }
            }

            Text(
                "Scannen",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp),
            )
            SwitchRow("Farben automatisch", current.autoColor) { scope.launch { container.settings.setAutoColor(it) } }
            Text(
                "Entfernt Farbstiche, zum Beispiel durch Lampenlicht, und frischt blasse Fotos auf.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SwitchRow("Ton, wenn \"Auto\" ausgelöst hat", current.sound) {
                scope.launch { container.settings.setSound(it) }
            }

            Text(
                "Kamera-Standardwerte",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp),
            )
            val camera = current.camera
            fun save(value: CameraSettings) {
                scope.launch { container.settings.setCamera(value) }
            }
            Choice("Auflösung", Resolution.entries, camera.resolution, { it.label }) {
                save(camera.copy(resolution = it))
            }
            Choice("Foto-Art", PhotoType.entries, camera.photoType, { it.label }) {
                save(camera.copy(photoType = it))
            }
            Choice("Licht", LightMode.entries, camera.light, { it.label }) { save(camera.copy(light = it)) }
            Text(
                "Blitz kann auf glänzenden Fotos spiegeln. Gleichmäßiges Tageslicht liefert meist bessere Scans.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(title: String, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(label(option), maxLines = 1) }
        }
    }
}
