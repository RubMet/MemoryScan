package de.memoryscan.app.scan

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** Wertet die Vorschaubilder der Kamera aus. Erwartet aufrechte RGBA-Bilder. */
class FrameAnalyzer(private val onResult: (FrameInfo) -> Unit) : ImageAnalysis.Analyzer {
    private val tracker = QuadTracker()

    override fun analyze(image: ImageProxy) {
        image.use {
            val plane = it.planes[0]
            val rgba = Mat(it.height, it.width, CvType.CV_8UC4, plane.buffer, plane.rowStride.toLong())
            val bgr = Mat()
            try {
                Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
                onResult(FrameAnalysis.describe(bgr, it.imageInfo.timestamp / 1_000_000, tracker))
            } finally {
                bgr.release()
                rgba.release()
            }
        }
    }
}
