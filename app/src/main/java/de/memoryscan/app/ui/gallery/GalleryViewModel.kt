package de.memoryscan.app.ui.gallery

import android.app.Application
import android.app.PendingIntent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.memoryscan.app.container
import de.memoryscan.app.data.StoredImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GalleryUiState(
    /** Null, solange noch geladen wird. */
    val images: List<StoredImage>? = null,
    /** Bilder, deren Zuschnitt geprüft werden soll, mit der Nummer des Scans. */
    val toReview: Map<Uri, Long> = emptyMap(),
    val folder: String = "",
    val usesDefaultFolder: Boolean = true,
    val folderUnavailable: Boolean = false,
    val pending: Int = 0,
    /** Wie oft ein Bild hier gedreht wurde. Das Änderungsdatum ist dafür zu ungenau. */
    val turns: Map<Uri, Int> = emptyMap(),
)

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val images = app.container.images
    private val scans = app.container.scans

    private val _state = MutableStateFlow(GalleryUiState())
    val state = _state.asStateFlow()

    /** Anfragen zum Löschen oder Ändern, die Android vom Nutzer bestätigen lassen will. */
    private val _confirmations = Channel<PendingIntent>(Channel.BUFFERED)
    val confirmations = _confirmations.receiveAsFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(app.container.settings.settings, scans.toReview) { settings, review ->
                _state.update { state ->
                    state.copy(
                        folder = images.folderLabel(settings.folderUri.takeUnless { settings.folderUnavailable }),
                        usesDefaultFolder = settings.folderUri == null || settings.folderUnavailable,
                        folderUnavailable = settings.folderUnavailable,
                        toReview = review.filter { it.outputUri != null }.associate { Uri.parse(it.outputUri) to it.id },
                    )
                }
            }.collect {}
        }
        viewModelScope.launch {
            scans.pendingCount.collect { count -> _state.update { it.copy(pending = count) } }
        }
        // Während der Massenscan noch arbeitet, erscheinen fertige Bilder von selbst.
        viewModelScope.launch { scans.pendingCount.drop(1).collect { refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            val list = try {
                images.list()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("GalleryViewModel", "Ordner nicht lesbar", e)
                _messages.send("Der Ordner konnte nicht gelesen werden.")
                emptyList()
            }
            _state.update { it.copy(images = list) }
        }
    }

    fun accept(scanId: Long) {
        viewModelScope.launch { scans.finishReview(scanId) }
    }

    /** Drehung, die auf die Erlaubnis von Android wartet. */
    private var waitingRotation: StoredImage? = null
    private var rotating = false

    fun rotate(image: StoredImage) {
        if (rotating) return
        rotating = true
        viewModelScope.launch {
            try {
                val confirmation = scans.rotateImage(image.uri)
                waitingRotation = if (confirmation != null) image else null
                if (confirmation != null) {
                    _confirmations.send(confirmation)
                } else {
                    _state.update { it.copy(turns = it.turns + (image.uri to (it.turns[image.uri] ?: 0) + 1)) }
                    refresh()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("GalleryViewModel", "Drehen fehlgeschlagen", e)
                _messages.send("Das Bild konnte nicht gedreht werden.")
            } finally {
                rotating = false
            }
        }
    }

    /** Antwort auf eine Anfrage aus [confirmations]. */
    fun confirmed(granted: Boolean) {
        val image = waitingRotation
        waitingRotation = null
        if (!granted) return
        if (image != null) rotate(image) else refresh()
    }

    fun delete(image: StoredImage) {
        viewModelScope.launch {
            try {
                val confirmation = scans.deleteImage(image.uri)
                if (confirmation != null) {
                    _confirmations.send(confirmation)
                } else {
                    _state.value.toReview[image.uri]?.let { scans.finishReview(it) }
                    refresh()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("GalleryViewModel", "Löschen fehlgeschlagen", e)
                _messages.send("Das Bild konnte nicht gelöscht werden.")
            }
        }
    }
}
