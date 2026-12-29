package de.memoryscan.app.ui.camera

import android.app.Application
import android.media.AudioManager
import android.media.ToneGenerator
import android.util.Log
import android.util.Size
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import de.memoryscan.app.container
import de.memoryscan.app.data.CameraSettings
import de.memoryscan.app.data.LightMode
import de.memoryscan.app.data.PhotoLabel
import de.memoryscan.app.data.PhotoType
import de.memoryscan.app.data.Resolution
import de.memoryscan.app.data.ScanResult
import de.memoryscan.app.scan.AutoCapture
import de.memoryscan.app.scan.FrameAnalyzer
import de.memoryscan.app.scan.FrameInfo
import de.memoryscan.app.scan.Quad
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CameraUiState(
    /** Null, solange die Standardwerte noch geladen werden. */
    val settings: CameraSettings? = null,
    val auto: Boolean = false,
    val autoState: AutoCapture.State = AutoCapture.State.SEARCHING,
    /** Live-Erkennung verfügbar. Sehr einfache Kameras schaffen das nicht neben Vorschau und Aufnahme. */
    val liveDetection: Boolean = true,
    val hasFlash: Boolean = false,
    val ready: Boolean = false,
    val capturing: Boolean = false,
    val detected: Quad? = null,
    /** Aufnahmen seit dem Öffnen der Kamera. */
    val captured: Int = 0,
    val pending: Int = 0,
    val label: PhotoLabel = PhotoLabel(),
    /** Letztes fertiges Ergebnis seit dem Öffnen der Kamera. */
    val last: ScanResult? = null,
    /** Dieses Ergebnis wird gerade groß angezeigt. */
    val reviewing: ScanResult? = null,
    val editingLabel: Boolean = false,
) {
    /** Solange etwas die Kamera verdeckt, darf nichts von selbst auslösen. */
    val covered: Boolean get() = reviewing != null || editingLabel
}

sealed interface CameraEvent {
    data class Captured(val draft: File?, val photoType: PhotoType) : CameraEvent
    data class Failed(val message: String) : CameraEvent
}

class CameraViewModel(app: Application, private val massScan: Boolean) : AndroidViewModel(app) {
    private val scans = app.container.scans
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val captureExecutor = Executors.newSingleThreadExecutor()
    private val autoCapture = AutoCapture()
    private val openedAt = System.currentTimeMillis()
    private var autoColor = true
    private var sound = true

    /** Auf dem Kanal für Systemtöne, damit ein stummgeschaltetes Handy still bleibt. */
    private val tones by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_SYSTEM, ToneGenerator.MAX_VOLUME) }.getOrNull()
    }
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    @Volatile
    private var lastFrame: FrameInfo? = null

    private val _state = MutableStateFlow(CameraUiState())
    val state = _state.asStateFlow()

    private val _surface = MutableStateFlow<SurfaceRequest?>(null)
    val surface = _surface.asStateFlow()

    private val _events = Channel<CameraEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            val defaults = app.container.settings.settings.first().camera
            _state.update { it.copy(settings = defaults) }
        }
        viewModelScope.launch {
            app.container.settings.settings.collect { settings ->
                autoColor = settings.autoColor
                sound = settings.sound
                _state.update { it.copy(label = settings.label) }
            }
        }
        viewModelScope.launch {
            scans.lastResult.collect { result ->
                _state.update { it.copy(last = result?.takeIf { r -> massScan && r.takenAt >= openedAt }) }
            }
        }
        viewModelScope.launch {
            scans.pendingCount.collect { count -> _state.update { it.copy(pending = count) } }
        }
    }

    /** Gilt nur, solange die Kamera offen ist. Die Standardwerte ändert man in den Einstellungen. */
    fun changeSettings(settings: CameraSettings) {
        _state.update { it.copy(settings = settings) }
        applyLight(settings.light)
    }

    fun editLabel(open: Boolean) = _state.update { it.copy(editingLabel = open) }

    fun setLabel(label: PhotoLabel) {
        editLabel(false)
        viewModelScope.launch { getApplication<Application>().container.settings.setLabel(label) }
    }

    fun review(open: Boolean) = _state.update { it.copy(reviewing = if (open) it.last else null) }

    /** Wirft das gezeigte Ergebnis weg. "Auto" nimmt dasselbe Foto danach nicht sofort wieder auf. */
    fun discardReviewed() {
        val result = _state.value.reviewing ?: return
        review(false)
        viewModelScope.launch {
            try {
                scans.discard(result)
                _state.update { it.copy(captured = (it.captured - 1).coerceAtLeast(0)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Verwerfen fehlgeschlagen", e)
                _events.send(CameraEvent.Failed("Das Bild konnte nicht gelöscht werden."))
            }
        }
    }

    fun setAuto(enabled: Boolean) = _state.update { it.copy(auto = enabled) }

    /** Hält die Kamera offen, bis die aufrufende Coroutine abgebrochen wird. */
    suspend fun runCamera(owner: LifecycleOwner, resolution: Resolution) {
        val provider = ProcessCameraProvider.awaitInstance(getApplication<Application>())
        val preview = Preview.Builder().setResolutionSelector(selector(null)).build().apply {
            setSurfaceProvider { request -> _surface.value = request }
        }
        val capture = ImageCapture.Builder()
            .setResolutionSelector(selector(resolution))
            .setCaptureMode(
                if (massScan) ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            )
            .setJpegQuality(95)
            .build()
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(RATIO)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1024, 768), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .build()
            .apply { setAnalyzer(analysisExecutor, FrameAnalyzer(::onFrame)) }

        val bound = mutableListOf<UseCase>()
        try {
            val selector =
                if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
                else CameraSelector.DEFAULT_FRONT_CAMERA
            val opened = try {
                provider.bindToLifecycle(owner, selector, preview, capture, analysis)
                    .also { bound += listOf(preview, capture, analysis) }
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Live-Erkennung auf dieser Kamera nicht möglich", e)
                provider.bindToLifecycle(owner, selector, preview, capture)
                    .also { bound += listOf(preview, capture) }
            }
            camera = opened
            imageCapture = capture
            _state.update {
                it.copy(
                    ready = true,
                    hasFlash = opened.cameraInfo.hasFlashUnit(),
                    liveDetection = analysis in bound,
                    auto = it.auto && analysis in bound,
                )
            }
            _state.value.settings?.let { applyLight(it.light) }
            awaitCancellation()
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Kamera konnte nicht geöffnet werden", e)
            _events.send(CameraEvent.Failed("Die Kamera konnte nicht geöffnet werden."))
        } finally {
            provider.unbind(*bound.toTypedArray())
            analysis.clearAnalyzer()
            camera = null
            imageCapture = null
            _surface.value = null
            _state.update { it.copy(ready = false, detected = null) }
        }
    }

    fun capture() = capture(automatic = false)

    private fun capture(automatic: Boolean) {
        val capture = imageCapture ?: return
        val settings = _state.value.settings ?: return
        val label = _state.value.label
        if (_state.value.capturing) return
        if (!scans.hasFreeSpace()) {
            _events.trySend(CameraEvent.Failed("Der Speicher ist fast voll. Bitte erst Platz schaffen."))
            return
        }
        _state.update { it.copy(capturing = true) }
        synchronized(autoCapture) { lastFrame?.let(autoCapture::onCaptured) }
        viewModelScope.launch {
            val takenAt = System.currentTimeMillis()
            val file = if (massScan) scans.newOriginal(takenAt) else scans.newDraft(takenAt)
            try {
                capture.saveTo(file)
                if (massScan) scans.enqueue(file, settings.photoType, takenAt, label, autoColor)
                if (automatic && sound) tones?.startTone(ToneGenerator.TONE_PROP_ACK, 200)
                _state.update { it.copy(captured = it.captured + 1) }
                _events.send(CameraEvent.Captured(file.takeUnless { massScan }, settings.photoType))
            } catch (e: ImageCaptureException) {
                Log.w(TAG, "Aufnahme fehlgeschlagen", e)
                file.delete()
                synchronized(autoCapture) { autoCapture.reset() }
                _events.send(CameraEvent.Failed("Aufnahme fehlgeschlagen. Bitte noch einmal versuchen."))
            } finally {
                _state.update { it.copy(capturing = false) }
            }
        }
    }

    /** Läuft auf dem Analyse-Thread. */
    private fun onFrame(frame: FrameInfo) {
        lastFrame = frame
        val current = _state.value
        val trigger = current.auto && !current.covered && !current.capturing &&
            synchronized(autoCapture) { autoCapture.onFrame(frame) }
        _state.update { it.copy(detected = frame.quad, autoState = autoCapture.state) }
        if (trigger) viewModelScope.launch {
            // Wurde die Kamera genau jetzt verdeckt, gilt das Foto noch nicht als aufgenommen.
            if (_state.value.covered) synchronized(autoCapture) { autoCapture.reset() } else capture(automatic = true)
        }
    }

    private fun applyLight(light: LightMode) {
        val opened = camera ?: return
        if (!opened.cameraInfo.hasFlashUnit()) return
        imageCapture?.flashMode =
            if (light == LightMode.FLASH) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        opened.cameraControl.enableTorch(light == LightMode.TORCH)
    }

    private suspend fun ImageCapture.saveTo(file: File) = suspendCancellableCoroutine { continuation ->
        takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            captureExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) = continuation.resume(Unit)
                override fun onError(e: ImageCaptureException) = continuation.resumeWithException(e)
            },
        )
    }

    override fun onCleared() {
        analysisExecutor.shutdown()
        captureExecutor.shutdown()
        tones?.release()
    }

    private companion object {
        const val TAG = "CameraViewModel"

        // Vorschau, Analyse und Aufnahme nutzen alle 4:3. Dadurch zeigen sie denselben Ausschnitt,
        // und erkannte Ecken lassen sich ohne Umrechnung über die Vorschau zeichnen.
        val RATIO = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)

        fun selector(resolution: Resolution?): ResolutionSelector {
            val target = when (resolution) {
                Resolution.MEDIUM -> Size(3264, 2448)
                Resolution.SMALL -> Size(2048, 1536)
                else -> null
            }
            val builder = ResolutionSelector.Builder().setAspectRatioStrategy(RATIO)
            if (target != null) {
                builder.setResolutionStrategy(
                    ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                )
            } else if (resolution == Resolution.MAX) {
                builder.setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            }
            return builder.build()
        }
    }
}
