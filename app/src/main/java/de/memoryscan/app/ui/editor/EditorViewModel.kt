package de.memoryscan.app.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.memoryscan.app.container
import de.memoryscan.app.data.PhotoType
import de.memoryscan.app.scan.AutoColor
import de.memoryscan.app.scan.ColorAdjust
import de.memoryscan.app.scan.Levels
import de.memoryscan.app.scan.PhotoDetector
import de.memoryscan.app.scan.PhotoProcessor
import de.memoryscan.app.scan.Quad
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.IOException
import kotlin.math.max

/** Genau eine Angabe ist gesetzt: frische Aufnahme, zu prüfender Massenscan oder gespeichertes Bild. */
data class EditorSource(val file: String?, val scanId: Long?, val imageUri: String?)

enum class EditorTab(val label: String) { CROP("Zuschnitt"), COLOR("Farbe") }

data class EditorUiState(
    /** Vorschau des ganzen Bildes, bereits gedreht. */
    val image: Bitmap? = null,
    /** Vorschau des Zuschnitts für die Farbeinstellungen. */
    val cropped: Bitmap? = null,
    val quad: Quad = Quad.full(),
    val color: ColorAdjust = ColorAdjust(),
    val autoColor: Boolean = false,
    val tab: EditorTab = EditorTab.CROP,
    val edgesUncertain: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val loadFailed: Boolean = false,
    val message: String? = null,
)

class EditorViewModel(
    app: Application,
    private val source: EditorSource,
    private val photoType: PhotoType?,
) : AndroidViewModel(app) {
    private val scans = app.container.scans
    private val settings = app.container.settings
    private var file: File? = null
    private var replaces: Uri? = null
    private var takenAt = System.currentTimeMillis()
    private var quarterTurns = 0
    private var detected: Quad? = null
    private var album: String? = null
    private var photoDate: String? = null

    private val _state = MutableStateFlow(EditorUiState())
    val state = _state.asStateFlow()

    val isNewCapture get() = source.file != null

    init {
        viewModelScope.launch {
            try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("EditorViewModel", "Bild konnte nicht geladen werden", e)
                _state.update { it.copy(loadFailed = true) }
            }
        }
    }

    private suspend fun load() {
        var type = photoType
        var autoColor = false
        val input: File
        when {
            source.file != null -> {
                input = File(source.file)
                takenAt = input.nameWithoutExtension.toLongOrNull() ?: takenAt
                val current = settings.settings.first()
                album = current.label.album
                photoDate = current.label.exifDate(takenAt)
                autoColor = current.autoColor
            }
            source.scanId != null -> {
                val scan = scans.scan(source.scanId) ?: throw IOException("Scan nicht gefunden")
                input = File(scan.originalPath)
                replaces = scan.outputUri?.let(Uri::parse)
                takenAt = scan.takenAt
                type = scan.photoType
                album = scan.album
                photoDate = scan.photoDate
                autoColor = scan.autoColor
            }
            else -> {
                val uri = Uri.parse(source.imageUri)
                input = scans.draftOf(uri)
                replaces = uri
                takenAt = scans.takenAt(input)
                album = scans.albumOf(uri)
                photoDate = scans.photoDate(input)
            }
        }
        file = input
        val bitmap = withContext(Dispatchers.IO) { decode(input) }
        // Gespeicherte Bilder sind schon zugeschnitten, dort würde die Erkennung nur stören.
        val detection = if (source.imageUri != null) null else withContext(Dispatchers.Default) {
            bitmap.withBgr { PhotoDetector.detect(it) }
        }
        detected = detection?.quad
        val quad = detection?.quad ?: if (source.imageUri != null) Quad.full() else Quad.full(UNSURE_MARGIN)
        val levels = if (autoColor) estimateLevels(bitmap, quad) else null
        _state.update {
            it.copy(
                image = bitmap,
                quad = quad,
                edgesUncertain = source.imageUri == null && detection?.isConfident != true,
                color = ColorAdjust(blackWhite = type == PhotoType.BLACK_WHITE, auto = levels),
                autoColor = autoColor,
            )
        }
    }

    fun setQuad(quad: Quad) {
        if (quad.isValid()) _state.update { it.copy(quad = quad) }
    }

    fun useDetected() = setQuad(detected ?: Quad.full(UNSURE_MARGIN))

    fun useFullImage() = setQuad(Quad.full())

    fun setColor(color: ColorAdjust) = _state.update { it.copy(color = color) }

    fun setAutoColor(enabled: Boolean) {
        val current = _state.value
        val image = current.image ?: return
        _state.update { it.copy(autoColor = enabled) }
        viewModelScope.launch {
            val levels = if (enabled) estimateLevels(image, current.quad) else null
            // Wurde inzwischen wieder umgeschaltet, gilt das neuere Ergebnis.
            _state.update { if (it.autoColor == enabled) it.copy(color = it.color.copy(auto = levels)) else it }
        }
    }

    private suspend fun estimateLevels(image: Bitmap, quad: Quad): Levels? = withContext(Dispatchers.Default) {
        image.withBgr { bgr ->
            val crop = PhotoProcessor.crop(bgr, quad)
            AutoColor.estimate(crop).also { crop.release() }
        }
    }

    fun rotate() {
        val image = _state.value.image ?: return
        quarterTurns = (quarterTurns + 1) % 4
        detected = detected?.rotatedClockwise()
        val turned = image.rotated()
        val cropped = _state.value.cropped?.rotated()
        _state.update { it.copy(image = turned, cropped = cropped, quad = it.quad.rotatedClockwise()) }
    }

    fun showTab(tab: EditorTab) {
        val current = _state.value
        val image = current.image ?: return
        if (tab == EditorTab.CROP) {
            _state.update { it.copy(tab = tab, cropped = null) }
            return
        }
        viewModelScope.launch {
            val cropped = withContext(Dispatchers.Default) {
                image.withBgr { bgr ->
                    val crop = PhotoProcessor.crop(bgr, current.quad)
                    Imgproc.cvtColor(crop, crop, Imgproc.COLOR_BGR2RGBA)
                    createBitmap(crop.cols(), crop.rows()).also {
                        Utils.matToBitmap(crop, it)
                        crop.release()
                    }
                }
            }
            // Mit neuen Ecken gehören andere Bildteile zum Foto.
            val levels = if (current.autoColor) estimateLevels(image, current.quad) else null
            _state.update {
                // Wurde die Automatik währenddessen umgeschaltet, kümmert sich setAutoColor() darum.
                val color = if (it.autoColor == current.autoColor) it.color.copy(auto = levels) else it.color
                it.copy(tab = tab, cropped = cropped, color = color)
            }
        }
    }

    fun save() {
        val input = file ?: return
        val current = _state.value
        val image = current.image
        if (current.saving || current.saved || image == null) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                val levels = if (current.autoColor) estimateLevels(image, current.quad) else null
                scans.saveEdited(
                    input, quarterTurns, current.quad, current.color.copy(auto = levels), takenAt,
                    replaces, source.scanId, album, photoDate,
                )
                _state.update { it.copy(saved = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("EditorViewModel", "Speichern fehlgeschlagen", e)
                _state.update {
                    it.copy(saving = false, message = "Speichern fehlgeschlagen. Ist noch genug Speicher frei?")
                }
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    /** Aufnahme oder Arbeitskopie wegwerfen. Originale aus dem Massenscan bleiben erhalten. */
    fun discard() {
        if (source.scanId == null && !_state.value.saving) file?.delete()
    }

    private fun decode(file: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > PREVIEW_SIZE) {
                val scale = PREVIEW_SIZE.toFloat() / longest
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
        }

    private fun Bitmap.rotated(): Bitmap =
        Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(90f) }, true)

    private fun <T> Bitmap.withBgr(block: (Mat) -> T): T {
        val mat = Mat()
        try {
            Utils.bitmapToMat(this, mat)
            Imgproc.cvtColor(mat, mat, Imgproc.COLOR_RGBA2BGR)
            return block(mat)
        } finally {
            mat.release()
        }
    }

    private companion object {
        const val PREVIEW_SIZE = 1800
        const val UNSURE_MARGIN = 0.08f
    }
}
