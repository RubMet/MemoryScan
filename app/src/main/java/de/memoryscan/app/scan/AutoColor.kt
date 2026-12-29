package de.memoryscan.app.scan

import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Verstärkung und Verschiebung (0..255) je Farbkanal. */
data class Levels(
    val red: Float, val green: Float, val blue: Float,
    val redOffset: Float, val greenOffset: Float, val blueOffset: Float,
) {
    val gains get() = floatArrayOf(red, green, blue)
    val offsets get() = floatArrayOf(redOffset, greenOffset, blueOffset)
}

/**
 * Entfernt Farbstiche und frischt blasse Fotos auf. Angenommen wird, dass die hellsten Stellen eines Fotos
 * ungefähr weiß und die dunkelsten ungefähr schwarz sein sollen. Weil das nicht immer stimmt, etwa bei einem
 * Sonnenuntergang, ist die Korrektur gedämpft und begrenzt.
 */
object AutoColor {
    private const val WORK_SIZE = 400.0

    /** Anteil der Pixel, der als Ausreißer gilt, zum Beispiel Glanzstellen und Staub. */
    private const val OUTLIERS = 0.01

    private const val CAST_STRENGTH = 0.85f
    private const val MAX_CAST_GAIN = 1.6f
    private const val STRETCH_STRENGTH = 0.7f
    private const val MAX_STRETCH = 1.6f
    private const val WHITE = 245f
    private const val BLACK = 10f

    /** [bgr] ist das zugeschnittene Foto ohne Untergrund. `null`, wenn es keine brauchbaren Anhaltspunkte gibt. */
    fun estimate(bgr: Mat): Levels? {
        // Am Rand liegen oft noch Reste des Tisches.
        val dx = (bgr.cols() * 0.04).roundToInt()
        val dy = (bgr.rows() * 0.04).roundToInt()
        val inner = Rect(dx, dy, bgr.cols() - 2 * dx, bgr.rows() - 2 * dy)
        if (inner.width < 8 || inner.height < 8) return null
        val center = bgr.submat(inner)
        val small = Mat()
        val scale = min(1.0, WORK_SIZE / max(center.cols(), center.rows()))
        Imgproc.resize(center, small, Size(), scale, scale, Imgproc.INTER_AREA)
        val data = ByteArray(small.rows() * small.cols() * 3)
        small.get(0, 0, data)
        center.release()
        small.release()

        val histograms = Array(3) { IntArray(256) }
        // OpenCV speichert Blau zuerst, hier zählt die Reihenfolge Rot, Grün, Blau.
        for (i in data.indices) histograms[2 - i % 3][data[i].toInt() and 0xFF]++
        val cut = (data.size / 3 * OUTLIERS).roundToInt()
        val low = FloatArray(3) { percentile(histograms[it], cut) }
        val high = FloatArray(3) { 255f - percentile(histograms[it].reversedArray(), cut) }

        val brightest = high.max()
        val darkest = low.min()
        if (brightest < 60f || (0..2).any { high[it] - low[it] < 30f }) return null

        // Erst die Kanäle einander angleichen, dann alle gemeinsam auf den vollen Helligkeitsbereich bringen.
        val gains = FloatArray(3)
        val offsets = FloatArray(3)
        for (c in 0..2) {
            val white = high[c] * (brightest / high[c]).pow(CAST_STRENGTH).coerceAtMost(MAX_CAST_GAIN)
            val black = low[c] + (darkest - low[c]) * CAST_STRENGTH
            gains[c] = (white - black) / (high[c] - low[c])
            offsets[c] = black - low[c] * gains[c]
        }
        val range = brightest - darkest
        val roomBelow = max(0f, darkest - BLACK)
        val roomAbove = max(0f, WHITE - brightest)
        val room = max(1f, roomBelow + roomAbove)
        val gain = 1f + (min(MAX_STRETCH, 1f + room / range) - 1f) * STRETCH_STRENGTH
        // Gespreizt wird vor allem dorthin, wo noch Platz ist.
        val newBlack = darkest - range * (gain - 1f) * roomBelow / room
        val shift = newBlack - darkest * gain
        return Levels(
            gains[0] * gain, gains[1] * gain, gains[2] * gain,
            offsets[0] * gain + shift, offsets[1] * gain + shift, offsets[2] * gain + shift,
        )
    }

    /** Wert, unter dem höchstens [cut] Pixel liegen. */
    private fun percentile(histogram: IntArray, cut: Int): Float {
        var sum = 0
        return histogram.indexOfFirst { sum += it; sum > cut }.toFloat()
    }
}
