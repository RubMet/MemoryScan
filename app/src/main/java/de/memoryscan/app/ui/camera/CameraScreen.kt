package de.memoryscan.app.ui.camera

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import de.memoryscan.app.R
import de.memoryscan.app.data.LightMode
import de.memoryscan.app.data.PhotoType
import de.memoryscan.app.data.Resolution
import de.memoryscan.app.data.ScanResult
import de.memoryscan.app.scan.AutoCapture
import de.memoryscan.app.scan.Quad
import de.memoryscan.app.ui.IconAction
import de.memoryscan.app.ui.theme.Marker
import de.memoryscan.app.ui.theme.DarkScreenTheme
import java.io.File

@Composable
fun CameraScreen(
    massScan: Boolean,
    justSaved: Boolean,
    onSavedShown: () -> Unit,
    onBack: () -> Unit,
    onCaptured: (File, PhotoType) -> Unit,
) {
    val context = LocalContext.current
    fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(hasPermission()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val appSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        granted = hasPermission()
    }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            request.launch(Manifest.permission.CAMERA)
        }
    }

    DarkScreenTheme {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            if (granted) {
                CameraContent(massScan, justSaved, onSavedShown, onBack, onCaptured)
            } else {
                PermissionHint(onBack) {
                    appSettings.launch(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionHint(onBack: () -> Unit, onOpenSettings: () -> Unit) {
    Column(Modifier.safeDrawingPadding().fillMaxSize()) {
        IconAction(R.drawable.ic_back, "Zurück", onClick = onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Zum Scannen braucht MemoryScan die Kamera.", textAlign = TextAlign.Center)
            Button(onClick = onOpenSettings) { Text("Berechtigung erteilen") }
        }
    }
}

@Composable
private fun CameraContent(
    massScan: Boolean,
    justSaved: Boolean,
    onSavedShown: () -> Unit,
    onBack: () -> Unit,
    onCaptured: (File, PhotoType) -> Unit,
) {
    val app = LocalContext.current.applicationContext as Application
    val vm = viewModel { CameraViewModel(app, massScan) }
    val state by vm.state.collectAsStateWithLifecycle()
    val surface by vm.surface.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val snackbar = remember { SnackbarHostState() }
    val shutterFlash = remember { Animatable(0f) }
    val openEditor by rememberUpdatedState(onCaptured)

    val view = LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        // Beim Massenscan mit Auto-Auslösung berührt lange niemand den Bildschirm.
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    state.settings?.resolution?.let { resolution ->
        LaunchedEffect(owner, resolution) { vm.runCamera(owner, resolution) }
    }
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is CameraEvent.Captured -> {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (event.draft != null) {
                        openEditor(event.draft, event.photoType)
                    } else {
                        shutterFlash.snapTo(0.7f)
                        shutterFlash.animateTo(0f, tween(250))
                    }
                }
                is CameraEvent.Failed -> snackbar.showSnackbar(event.message)
            }
        }
    }
    LaunchedEffect(justSaved) {
        if (justSaved) {
            snackbar.showSnackbar("Bild gespeichert")
            onSavedShown()
        }
    }

    if (state.editingLabel) LabelDialog(state.label, vm::setLabel) { vm.editLabel(false) }
    Column(Modifier.safeDrawingPadding().fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, "Zurück", onClick = onBack)
            Text(
                if (massScan) "Massenscan" else "Einzelfoto",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (massScan) Counter(state)
        }
        AssistChip(
            onClick = { vm.editLabel(true) },
            label = {
                Text(state.label.text.ifEmpty { "Album und Jahr angeben" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            leadingIcon = { Icon(painterResource(R.drawable.ic_label), null, Modifier.size(18.dp)) },
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.aspectRatio(3f / 4f).clip(RoundedCornerShape(12.dp))) {
                surface?.let { CameraXViewfinder(surfaceRequest = it, modifier = Modifier.fillMaxSize()) }
                state.detected?.let { DetectedFrame(it) }
                Box(Modifier.fillMaxSize().alpha(shutterFlash.value).background(Color.White))
                if (state.liveDetection) {
                    Hint(hintText(state), Modifier.align(Alignment.BottomCenter).padding(12.dp))
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }

        Row(
            Modifier.fillMaxWidth().padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                state.last?.let { LastScan(it) { vm.review(true) } }
            }
            ShutterButton(enabled = state.ready && !state.capturing, onClick = vm::capture)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (massScan && state.liveDetection) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Switch(
                            checked = state.auto,
                            onCheckedChange = vm::setAuto,
                            modifier = Modifier.semantics { contentDescription = "Automatisch auslösen" },
                        )
                        Text("Auto", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        state.settings?.let { settings ->
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val cell = Modifier.weight(1f)
                Picker("Auflösung", Resolution.entries, settings.resolution, { it.label }, cell) {
                    vm.changeSettings(settings.copy(resolution = it))
                }
                Picker("Foto-Art", PhotoType.entries, settings.photoType, { it.label }, cell) {
                    vm.changeSettings(settings.copy(photoType = it))
                }
                if (state.hasFlash) {
                    Picker("Licht", LightMode.entries, settings.light, { it.label }, cell) {
                        vm.changeSettings(settings.copy(light = it))
                    }
                }
            }
        }
    }
    state.reviewing?.let { LastScanViewer(it, onKeep = { vm.review(false) }, onDiscard = vm::discardReviewed) }
}

/** Vorschaubild des letzten Ergebnisses. Mit gelbem Rahmen, wenn der Zuschnitt geprüft werden soll. */
@Composable
private fun LastScan(result: ScanResult, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    AsyncImage(
        result.uri, "Letzten Scan ansehen", contentScale = ContentScale.Crop,
        modifier = Modifier.size(64.dp).clip(shape)
            .border(2.dp, if (result.scanId != null) Marker else Color.White, shape)
            .clickable(role = Role.Button, onClick = onClick),
    )
}

@Composable
private fun LastScanViewer(result: ScanResult, onKeep: () -> Unit, onDiscard: () -> Unit) {
    BackHandler(onBack = onKeep)
    // Eigene Fläche über der Kamera, die auch alle Berührungen abfängt.
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        Column(Modifier.safeDrawingPadding().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Letzter Scan", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
            AsyncImage(result.uri, "Letzter Scan", Modifier.weight(1f).fillMaxWidth())
            if (result.scanId != null) {
                Text(
                    "Die Kanten wurden nicht sicher erkannt, das Bild ist unbeschnitten. " +
                        "Zuschneiden kannst du es später unter \"Gescannte Bilder\".",
                    Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDiscard) { Text("Verwerfen") }
                Button(onClick = onKeep) { Text("Behalten") }
            }
        }
    }
}

private fun hintText(state: CameraUiState): String = when {
    state.auto && state.autoState == AutoCapture.State.ALREADY_CAPTURED -> "Aufgenommen, nächstes Foto auflegen"
    state.auto && state.autoState == AutoCapture.State.HOLDING -> "Foto erkannt, ruhig halten"
    state.detected != null -> "Foto erkannt"
    else -> "Suche Foto im Bild"
}

@Composable
private fun Counter(state: CameraUiState) {
    val waiting = if (state.pending > 0) ", ${state.pending} in Arbeit" else ""
    Text("${state.captured} aufgenommen$waiting", style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Hint(text: String, modifier: Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
private fun DetectedFrame(quad: Quad) {
    Canvas(Modifier.fillMaxSize()) {
        val path = Path().apply {
            quad.points.forEachIndexed { i, p ->
                if (i == 0) moveTo(p.x * size.width, p.y * size.height)
                else lineTo(p.x * size.width, p.y * size.height)
            }
            close()
        }
        drawPath(path, Marker, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
    }
}

@Composable
private fun ShutterButton(enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(76.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .border(4.dp, Color.White, CircleShape)
            .padding(9.dp)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Foto aufnehmen" }
    )
}

@Composable
private fun <T> Picker(
    title: String, options: List<T>, selected: T, label: (T) -> String,
    modifier: Modifier, onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(role = Role.DropdownList) { open = true }
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label(selected), style = MaterialTheme.typography.titleSmall)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option), color = if (option == selected) Marker else Color.Unspecified) },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}
