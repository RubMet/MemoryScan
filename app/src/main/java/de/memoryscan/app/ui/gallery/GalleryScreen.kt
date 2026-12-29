package de.memoryscan.app.ui.gallery

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import de.memoryscan.app.R
import de.memoryscan.app.data.StoredImage
import de.memoryscan.app.ui.IconAction
import de.memoryscan.app.ui.ZoomState
import de.memoryscan.app.ui.zoomable
import de.memoryscan.app.ui.theme.Marker
import de.memoryscan.app.ui.theme.DarkScreenTheme
import de.memoryscan.app.ui.theme.OnMarker

/** Kantenlänge, mit der ein vergrößertes Bild geladen wird. */
private const val SHARP_SIZE = 3000

private val READ_PERMISSION =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE

@Composable
fun GalleryScreen(onBack: () -> Unit, onReview: (Long) -> Unit, onEdit: (Uri) -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val vm = viewModel { GalleryViewModel(app) }
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var openedUri by rememberSaveable { mutableStateOf<String?>(null) }

    val confirmDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.confirmed(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(vm) {
        vm.confirmations.collect { confirmDelete.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
    }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose {}
    }

    var album by rememberSaveable { mutableStateOf<String?>(null) }
    val albums = remember(state.images) {
        state.images.orEmpty().mapNotNull { it.album }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
    }
    // Verschwindet das letzte Bild eines Albums, wieder alle zeigen.
    val shownAlbum = album?.takeIf { it in albums }
    val images = remember(state.images, shownAlbum) {
        state.images?.filter { shownAlbum == null || it.album == shownAlbum }
    }
    val openedIndex = images?.indexOfFirst { it.uri.toString() == openedUri } ?: -1
    Box(Modifier.fillMaxSize()) {
        if (images != null && openedIndex >= 0) {
            BackHandler { openedUri = null }
            Viewer(
                images = images,
                startIndex = openedIndex,
                state = state,
                onPageChanged = { openedUri = it.uri.toString() },
                onClose = { openedUri = null },
                onEdit = { image -> state.toReview[image.uri]?.let(onReview) ?: onEdit(image.uri) },
                onAccept = vm::accept,
                onRotate = vm::rotate,
                onDelete = { image ->
                    // Nach dem Löschen beim Nachbarbild bleiben.
                    val index = images.indexOf(image)
                    openedUri = (images.getOrNull(index + 1) ?: images.getOrNull(index - 1))?.uri?.toString()
                    vm.delete(image)
                },
            )
        } else {
            Overview(
                state, images, albums, shownAlbum, onAlbum = { album = it },
                onBack, onRefresh = vm::refresh, onOpen = { openedUri = it.uri.toString() },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Overview(
    state: GalleryUiState,
    images: List<StoredImage>?,
    albums: List<String>,
    album: String?,
    onAlbum: (String?) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (StoredImage) -> Unit,
) {
    val context = LocalContext.current
    var canReadAll by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, READ_PERMISSION) == PackageManager.PERMISSION_GRANTED)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canReadAll = it
        onRefresh()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Gescannte Bilder")
                        Text(
                            state.folder,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.StartEllipsis,
                        )
                    }
                },
                navigationIcon = { IconAction(R.drawable.ic_back, "Zurück", onClick = onBack) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.folderUnavailable) {
                Notice("Der gewählte Ordner ist nicht erreichbar. Angezeigt wird der Standardordner.")
            }
            if (state.pending > 0) Notice("${state.pending} Scans werden noch verarbeitet.")
            if (state.toReview.isNotEmpty()) Notice("${state.toReview.size} Bilder warten auf die Prüfung des Zuschnitts.")
            // Nach einer Neuinstallation gehören ältere Bilder nicht mehr der App und brauchen das Leserecht.
            if (state.usesDefaultFolder && !canReadAll) {
                TextButton(onClick = { request.launch(READ_PERMISSION) }, Modifier.padding(horizontal = 8.dp)) {
                    Text("Scans aus früherer Installation anzeigen")
                }
            }
            if (albums.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(album == null, { onAlbum(null) }, { Text("Alle") })
                    albums.forEach { name -> FilterChip(album == name, { onAlbum(name) }, { Text(name) }) }
                }
            }
            when {
                images == null -> Centered { CircularProgressIndicator() }
                images.isEmpty() -> Centered {
                    Text(
                        "Noch keine Bilder in diesem Ordner. Scanne dein erstes Foto auf der Startseite.",
                        textAlign = TextAlign.Center,
                    )
                }
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(110.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(images, key = { it.uri.toString() }) { image ->
                        Box(
                            Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { onOpen(image) },
                        ) {
                            Photo(image, state.turns[image.uri] ?: 0, ContentScale.Crop)
                            if (image.uri in state.toReview) {
                                Text(
                                    "Zuschnitt prüfen",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = OnMarker,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                        .background(Marker).padding(vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Viewer(
    images: List<StoredImage>,
    startIndex: Int,
    state: GalleryUiState,
    onPageChanged: (StoredImage) -> Unit,
    onClose: () -> Unit,
    onEdit: (StoredImage) -> Unit,
    onAccept: (Long) -> Unit,
    onRotate: (StoredImage) -> Unit,
    onDelete: (StoredImage) -> Unit,
) {
    val context = LocalContext.current
    val pager = rememberPagerState(startIndex) { images.size }
    var askDelete by remember { mutableStateOf<StoredImage?>(null) }
    LaunchedEffect(startIndex) { if (pager.currentPage != startIndex) pager.scrollToPage(startIndex) }
    LaunchedEffect(pager.settledPage) { images.getOrNull(pager.settledPage)?.let(onPageChanged) }
    val image = images.getOrNull(pager.currentPage) ?: return

    DarkScreenTheme {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Column(Modifier.safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconAction(R.drawable.ic_back, "Zurück zur Übersicht", onClick = onClose)
                    Text("${pager.currentPage + 1} von ${images.size}", Modifier.weight(1f))
                    // Beim Prüfen des Zuschnitts dreht der Editor, er arbeitet mit der Originalaufnahme.
                    if (image.uri !in state.toReview) {
                        IconAction(R.drawable.ic_rotate, "Um 90 Grad drehen") { onRotate(image) }
                    }
                    IconAction(R.drawable.ic_edit, "Bearbeiten") { onEdit(image) }
                    IconAction(R.drawable.ic_share, "Teilen") { share(context, image.uri) }
                    IconAction(R.drawable.ic_delete, "Löschen") { askDelete = image }
                }
                HorizontalPager(pager, Modifier.weight(1f), key = { images[it].uri.toString() }) { page ->
                    val zoom = remember { ZoomState() }
                    val shown = images.getOrNull(page) ?: return@HorizontalPager
                    val turns = state.turns[shown.uri] ?: 0
                    // Nach dem Blättern oder Drehen wieder das ganze Bild zeigen.
                    LaunchedEffect(pager.settledPage, turns) { zoom.reset() }
                    Box(Modifier.fillMaxSize().zoomable(zoom)) {
                        Photo(shown, turns, ContentScale.Fit, sharp = zoom.isZoomed)
                    }
                }
                state.toReview[image.uri]?.let { scanId ->
                    Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(12.dp)) {
                        Text("Die Kanten wurden nicht sicher erkannt, das Bild ist unbeschnitten.")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { onEdit(image) }) { Text("Zuschneiden") }
                            OutlinedButton(onClick = { onAccept(scanId) }) { Text("Passt so") }
                        }
                    }
                }
            }
        }
        askDelete?.let { target ->
            AlertDialog(
                onDismissRequest = { askDelete = null },
                title = { Text("Bild löschen?") },
                text = { Text("${target.name} wird endgültig vom Gerät gelöscht.") },
                confirmButton = {
                    TextButton(onClick = {
                        askDelete = null
                        onDelete(target)
                    }) { Text("Löschen") }
                },
                dismissButton = { TextButton(onClick = { askDelete = null }) { Text("Behalten") } },
            )
        }
    }
}

@Composable
private fun Photo(image: StoredImage, turns: Int, scale: ContentScale, sharp: Boolean = false) {
    // Mit Änderungsdatum und Drehung im Schlüssel erscheint nach dem Bearbeiten nicht das alte Bild.
    val key = "${image.uri}-${image.modified}-$turns-$scale"
    val request = ImageRequest.Builder(LocalContext.current).data(image.uri).apply {
        if (sharp) memoryCacheKey("$key-sharp").placeholderMemoryCacheKey(key).size(SHARP_SIZE)
        else memoryCacheKey(key)
    }.build()
    AsyncImage(request, contentDescription = image.name, Modifier.fillMaxSize(), contentScale = scale)
}

@Composable
private fun Notice(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) { content() }
}

private fun share(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}
