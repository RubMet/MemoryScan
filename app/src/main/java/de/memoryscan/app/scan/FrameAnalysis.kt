package de.memoryscan.app.scan

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** Fasst ein Vorschaubild zu den Merkmalen zusammen, die das automatische Auslösen braucht. */
object FrameAnalysis {
    private const val GRID = 24
    private const val MIN_SHARPNESS = 15.0

    /** Mit [tracker] gelten alle Merkmale für den beruhigten Rahmen statt für das Einzelergebnis. */
    fun describe(bgr: Mat, timeMs: Long, tracker: QuadTracker? = null): FrameInfo {
        val measured = PhotoDetector.detect(bgr)?.takeIf { it.isConfident }?.quad
        val quad = if (tracker != null) tracker.update(timeMs, measured) else measured
        val content = quad?.let { PhotoProcessor.crop(bgr, it) }
        val info = FrameInfo(
            timeMs = timeMs,
            quad = quad,
            sharp = content != null && sharpness(content) > MIN_SHARPNESS,
            scene = grid(bgr),
            content = content?.let(::grid),
            measured = measured != null,
        )
        content?.release()
        return info
    }

    private fun grid(bgr: Mat): FloatArray {
        val gray = Mat()
        Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)
        Imgproc.resize(gray, gray, Size(GRID.toDouble(), GRID.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        gray.convertTo(gray, CvType.CV_32F)
        return FloatArray(GRID * GRID).also {
            gray.get(0, 0, it)
            gray.release()
        }
    }

    private fun sharpness(bgr: Mat): Double {
        val gray = Mat()
        val edges = Mat()
        val mean = MatOfDouble()
        val deviation = MatOfDouble()
        Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)
        // Ein- und Ausgabe müssen hier verschiedene Objekte sein, sonst liefert OpenCV nur Nullen.
        Imgproc.Laplacian(gray, edges, CvType.CV_32F)
        Core.meanStdDev(edges, mean, deviation)
        val sigma = deviation.toArray()[0]
        listOf(gray, edges, mean, deviation).forEach { it.release() }
        return sigma * sigma
    }
}
