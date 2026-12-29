package de.memoryscan.app.scan

import androidx.exifinterface.media.ExifInterface
import de.memoryscan.app.data.PhotoLabel
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** Rechnet aus der Kameraaufnahme das fertige JPG. */
object PhotoProcessor {
    private const val JPEG_QUALITY = 95

    /** Kleiner Sicherheitsabstand nach innen, nur beim automatischen Zuschnitt. */
    private const val AUTO_INSET = 0.006f

    /**
     * Automatischer Zuschnitt. Liefert false, wenn das Bild mangels sicherer Kanten unbeschnitten blieb.
     * [photoDate] ist das Aufnahmedatum des Papierfotos, falls bekannt.
     */
    fun processAutomatically(
        input: File, output: File, color: ColorAdjust, takenAt: Long,
        photoDate: String? = null, autoColor: Boolean = false,
    ): Boolean {
        val source = read(input)
        try {
            val detection = PhotoDetector.detect(source)?.takeIf { it.isConfident }
            val result = crop(source, detection?.quad?.inset(AUTO_INSET) ?: Quad.full())
            try {
                // Unbeschnitten würde der Untergrund die Farbkorrektur verfälschen.
                val levels = if (autoColor && detection != null) AutoColor.estimate(result) else null
                write(result, output, color.copy(auto = levels), takenAt, photoDate)
            } finally {
                result.release()
            }
            return detection != null
        } finally {
            source.release()
        }
    }

    /** Zuschnitt nach Vorgabe aus dem Editor. [quad] bezieht sich auf das bereits gedrehte Bild. */
    fun process(
        input: File, output: File, quarterTurns: Int, quad: Quad, color: ColorAdjust, takenAt: Long,
        photoDate: String? = null,
    ) {
        val source = rotate(read(input), quarterTurns)
        try {
            val result = crop(source, quad)
            try {
                write(result, output, color, takenAt, photoDate)
            } finally {
                result.release()
            }
        } finally {
            source.release()
        }
    }

    /** Dreht um Vielfache von 90° im Uhrzeigersinn und gibt [source] dabei frei. */
    fun rotate(source: Mat, quarterTurns: Int): Mat {
        val code = when (quarterTurns.mod(4)) {
            1 -> Core.ROTATE_90_CLOCKWISE
            2 -> Core.ROTATE_180
            3 -> Core.ROTATE_90_COUNTERCLOCKWISE
            else -> return source
        }
        val result = Mat()
        Core.rotate(source, result, code)
        source.release()
        return result
    }

    /** Schneidet das Viereck aus und entzerrt es zu einem Rechteck. */
    fun crop(source: Mat, quad: Quad): Mat {
        if (quad == Quad.full()) return source.clone()
        val w = source.cols()
        val h = source.rows()
        val p = quad.points.map { Point(it.x * w.toDouble(), it.y * h.toDouble()) }
        fun side(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
        val outW = max(side(p[0], p[1]), side(p[3], p[2])).coerceAtLeast(1.0)
        val outH = max(side(p[1], p[2]), side(p[0], p[3])).coerceAtLeast(1.0)
        val from = MatOfPoint2f(*p.toTypedArray())
        val to = MatOfPoint2f(Point(0.0, 0.0), Point(outW, 0.0), Point(outW, outH), Point(0.0, outH))
        val transform = Imgproc.getPerspectiveTransform(from, to)
        val result = Mat()
        Imgproc.warpPerspective(
            source, result, transform,
            Size(outW.roundToInt().toDouble(), outH.roundToInt().toDouble()),
            Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE,
        )
        listOf(from, to, transform).forEach { it.release() }
        return result
    }

    /** Wendet die Farbmatrix auf ein BGR-Bild an. */
    fun applyColor(bgr: Mat, color: ColorAdjust) {
        if (color.isNeutral) return
        val rgb = color.matrix()
        val m = Mat(3, 4, CvType.CV_32F)
        for (row in 0..2) {
            val r = (2 - row) * 5
            m.put(row, 0, floatArrayOf(rgb[r + 2], rgb[r + 1], rgb[r], rgb[r + 4]))
        }
        Core.transform(bgr, bgr, m)
        m.release()
    }

    private fun read(file: File): Mat {
        // imread berücksichtigt die in der Datei vermerkte Drehung.
        val mat = Imgcodecs.imread(file.path, Imgcodecs.IMREAD_COLOR)
        if (mat.empty()) throw UnreadableImageException(file)
        return mat
    }

    private fun write(bgr: Mat, output: File, color: ColorAdjust, takenAt: Long, photoDate: String?) {
        applyColor(bgr, color)
        val params = MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, JPEG_QUALITY)
        val ok = Imgcodecs.imwrite(output.path, bgr, params)
        params.release()
        if (!ok) throw IOException("JPG konnte nicht geschrieben werden: ${output.name}")
        ExifInterface(output).apply {
            val date = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(takenAt))
            setAttribute(ExifInterface.TAG_DATETIME, date)
            setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, date)
            if (photoDate != null) {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, photoDate)
                // Ohne Zeitzone übernimmt Android ein Datum nicht, das weit vor dem Speichern liegt.
                setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, PhotoLabel.exifOffset(photoDate))
            }
            setAttribute(ExifInterface.TAG_SOFTWARE, "MemoryScan")
            saveAttributes()
        }
    }
}

class UnreadableImageException(file: File) : IOException("Aufnahme nicht lesbar: ${file.name}")
