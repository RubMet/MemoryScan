package de.memoryscan.app.ui.editor

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.memoryscan.app.R
import de.memoryscan.app.data.PhotoType
import de.memoryscan.app.scan.ColorAdjust
import de.memoryscan.app.ui.IconAction
import de.memoryscan.app.ui.SwitchRow
import de.memoryscan.app.ui.theme.Marker
import de.memoryscan.app.ui.theme.DarkScreenTheme

@Composable
fun EditorScreen(source: EditorSource, photoType: PhotoType?, onClose: () -> Unit, onSaved: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val vm = viewModel { EditorViewModel(app, source, photoType) }
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val finished by rememberUpdatedState(onSaved)
    var askDiscard by remember { mutableStateOf(false) }

    LaunchedEffect(state.saved) { if (state.saved) finished() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    fun leave() {
        vm.discard()
        onClose()
    }

    fun requestLeave() {
        when {
            state.saving -> Unit
            vm.isNewCapture && !state.loadFailed -> askDiscard = true
            else -> leave()
        }
    }
    BackHandler { requestLeave() }

    DarkScreenTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(R.drawable.ic_back, "Zurück", onClick = ::requestLeave)
                    Text("Bearbeiten", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconAction(R.drawable.ic_rotate, "Um 90 Grad drehen", state.image != null && !state.saving) {
                        vm.rotate()
                    }
                    Button(onClick = vm::save, enabled = state.image != null && !state.saving) {
                        if (state.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Text("Speichern")
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Photo(state, vm)
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
                if (state.image != null) {
                    PrimaryTabRow(selectedTabIndex = state.tab.ordinal) {
                        EditorTab.entries.forEach { tab ->
                            Tab(state.tab == tab, onClick = { vm.showTab(tab) }, text = { Text(tab.label) })
                        }
                    }
                    // Feste Höhe, damit das Bild beim Wechsel nicht springt.
                    Box(Modifier.fillMaxWidth().height(296.dp).padding(horizontal = 20.dp, vertical = 8.dp)) {
                        when (state.tab) {
                            EditorTab.CROP -> CropControls(state, vm)
                            EditorTab.COLOR -> ColorControls(state.color, state.autoColor, vm::setColor, vm::setAutoColor)
                        }
                    }
                }
            }
        }
        if (askDiscard) {
            AlertDialog(
                onDismissRequest = { askDiscard = false },
                title = { Text("Aufnahme verwerfen?") },
                text = { Text("Das Bild wurde noch nicht gespeichert.") },
                confirmButton = {
                    TextButton(onClick = {
                        askDiscard = false
                        leave()
                    }) { Text("Verwerfen") }
                },
                dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Weiter bearbeiten") } },
            )
        }
    }
}

@Composable
private fun Photo(state: EditorUiState, vm: EditorViewModel) {
    val filter = remember(state.color) {
        if (state.color.isNeutral) null else ColorFilter.colorMatrix(ColorMatrix(state.color.matrix()))
    }
    when {
        state.loadFailed -> Text("Das Bild konnte nicht geladen werden.")
        state.image == null -> CircularProgressIndicator()
        state.tab == EditorTab.COLOR && state.cropped != null -> Image(
            state.cropped.asImageBitmap(), "Vorschau des fertigen Bildes",
            Modifier.fillMaxSize().padding(16.dp), colorFilter = filter,
        )
        else -> CropView(state.image, state.quad, filter, vm::setQuad, Modifier.fillMaxSize())
    }
}

@Composable
private fun CropControls(state: EditorUiState, vm: EditorViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.edgesUncertain) {
            Text("Kanten nicht sicher erkannt. Bitte Ecken prüfen.", color = Marker)
        } else {
            Text("Ecken bei Bedarf auf die Kanten des Fotos ziehen.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row {
            TextButton(onClick = vm::useDetected) { Text("Automatisch") }
            TextButton(onClick = vm::useFullImage) { Text("Ganzes Bild") }
        }
    }
}

@Composable
private fun ColorControls(
    color: ColorAdjust, autoColor: Boolean, onChange: (ColorAdjust) -> Unit, onAutoColor: (Boolean) -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(!color.blackWhite, { onChange(color.copy(blackWhite = false)) }, { Text("Farbe") })
            FilterChip(color.blackWhite, { onChange(color.copy(blackWhite = true)) }, { Text("Schwarzweiß") })
            Box(Modifier.weight(1f))
            TextButton(onClick = { onChange(ColorAdjust(blackWhite = color.blackWhite, auto = color.auto)) }) { Text("Zurücksetzen") }
        }
        SwitchRow("Farben automatisch", autoColor, onAutoColor)
        Adjust("Helligkeit", color.brightness) { onChange(color.copy(brightness = it)) }
        Adjust("Kontrast", color.contrast) { onChange(color.copy(contrast = it)) }
        Adjust("Sättigung", color.saturation, !color.blackWhite) { onChange(color.copy(saturation = it)) }
        Adjust("Farbtemperatur", color.warmth, !color.blackWhite) { onChange(color.copy(warmth = it)) }
    }
}

@Composable
private fun Adjust(label: String, value: Float, enabled: Boolean = true, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(120.dp),
        )
        Slider(
            value = value, onValueChange = onChange, valueRange = -1f..1f, enabled = enabled,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
        )
    }
}
