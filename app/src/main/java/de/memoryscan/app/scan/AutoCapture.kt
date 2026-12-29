package de.memoryscan.app.scan

import kotlin.math.sqrt

/** Was die Kamera-Analyse über ein einzelnes Vorschaubild weiß. */
class FrameInfo(
    val timeMs: Long,
    /** Sicher erkanntes Foto oder null. */
    val quad: Quad?,
    val sharp: Boolean,
    /** Grobe Helligkeitsraster vom ganzen Bild und vom Inhalt des Fotos, zum Wiedererkennen. */
    val scene: FloatArray,
    val content: FloatArray?,
    /** False, wenn der Rahmen nur einen kurzen Aussetzer der Erkennung überbrückt. */
    val measured: Boolean = true,
)

/**
 * Entscheidet, wann der Massenscan selbst auslöst: Ein Foto muss ruhig und scharf im Bild liegen
 * und darf nicht das zuletzt aufgenommene sein.
 */
class AutoCapture(
    private val stableMs: Long = 800,
    private val tolerance: Float = 0.02f,
    private val sameContent: Float = 0.9f,
) {
    enum class State { SEARCHING, HOLDING, ALREADY_CAPTURED }

    var state = State.SEARCHING
        private set

    private var reference: FrameInfo? = null
    private var stableSince = 0L
    private var last: FrameInfo? = null

    /** Verarbeitet ein Vorschaubild. True bedeutet: jetzt auslösen. */
    fun onFrame(frame: FrameInfo): Boolean {
        val quad = frame.quad
        if (quad == null || frame.content == null) {
            reference = null
            state = State.SEARCHING
            return false
        }
        if (isLastCaptured(frame)) {
            reference = null
            state = State.ALREADY_CAPTURED
            return false
        }
        state = State.HOLDING
        val ref = reference
        // Auch der Inhalt muss gleich bleiben: Solange eine Hand im Bild ist, liegt das Foto nicht bereit.
        val still = ref?.quad != null && ref.content != null && quad.maxDistanceTo(ref.quad) <= tolerance &&
            similarity(ref.content, frame.content) >= sameContent
        if (!still) {
            reference = frame
            stableSince = frame.timeMs
            return false
        }
        if (!frame.measured || !frame.sharp || frame.timeMs - stableSince < stableMs) return false
        onCaptured(frame)
        return true
    }

    /** Merkt sich das Foto, auch wenn von Hand ausgelöst wurde. */
    fun onCaptured(frame: FrameInfo) {
        last = frame
        reference = null
        state = State.ALREADY_CAPTURED
    }

    /** Vergisst das letzte Foto, etwa wenn die Aufnahme fehlgeschlagen ist. */
    fun reset() {
        last = null
        reference = null
        state = State.SEARCHING
    }

    private fun isLastCaptured(frame: FrameInfo): Boolean {
        val previous = last ?: return false
        // Inhalt gleich: dasselbe Foto wurde nur verschoben. Szene gleich: Es liegt noch unverändert da,
        // auch wenn die Erkennung diesmal andere Ecken liefert.
        val before = previous.content
        val now = frame.content
        return similarity(previous.scene, frame.scene) >= SAME_SCENE ||
            (before != null && now != null && similarity(before, now) >= sameContent)
    }

    companion object {
        private const val SAME_SCENE = 0.97f

        /** Korrelation zweier Raster von -1 bis 1, unabhängig von Helligkeit und Kontrast. */
        fun similarity(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 0f
            val meanA = a.average().toFloat()
            val meanB = b.average().toFloat()
            var ab = 0f
            var aa = 0f
            var bb = 0f
            for (i in a.indices) {
                val da = a[i] - meanA
                val db = b[i] - meanB
                ab += da * db
                aa += da * da
                bb += db * db
            }
            // Einfarbige Flächen haben kein Muster zum Vergleichen, dort zählt die Helligkeit.
            if (aa < a.size || bb < a.size) return if (kotlin.math.abs(meanA - meanB) < 6f) 1f else 0f
            return ab / sqrt(aa * bb)
        }
    }
}
