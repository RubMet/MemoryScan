package de.memoryscan.app.scan

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Erzeugt Kamerabilder mit bekannten Foto-Ecken. */
object SyntheticPhotos {
    const val W = 1536
    const val H = 2048

    enum class Table { DARK, WHITE, WOOD, GRAY, CREAM, BLACK }

    fun table(kind: Table, seed: Int = 1): Mat {
        val color = when (kind) {
            Table.DARK -> Scalar(40.0, 42.0, 45.0)
            Table.WHITE -> Scalar(225.0, 228.0, 230.0)
            Table.WOOD -> Scalar(70.0, 110.0, 150.0)
            Table.GRAY -> Scalar(140.0, 140.0, 140.0)
            Table.CREAM -> Scalar(200.0, 220.0, 230.0)
            Table.BLACK -> Scalar(22.0, 24.0, 26.0)
        }
        val mat = Mat(H, W, CvType.CV_8UC3, color)
        if (kind == Table.WOOD) {
            val r = Random(seed)
            repeat(90) {
                val y = r.nextDouble() * H
                val tone = r.nextDouble(-18.0, 18.0)
                Imgproc.line(
                    mat, Point(0.0, y), Point(W.toDouble(), y + r.nextDouble(-60.0, 60.0)),
                    Scalar(70 + tone, 110 + tone, 150 + tone), r.nextInt(2, 14), Imgproc.LINE_AA,
                )
            }
        }
        return mat
    }

    /** Landschaft mit Himmel, Wiese, Haus und Baum, wahlweise mit weißem Rand. */
    fun photo(seed: Int = 1, whiteBorder: Boolean = false): Mat {
        val r = Random(seed)
        val mat = Mat(800, 1200, CvType.CV_8UC3)
        val horizon = r.nextInt(300, 520)
        for (y in 0 until 800) {
            val c = if (y < horizon) Scalar(200.0 - y * 0.1, 150.0 + y * 0.1, 110.0 + y * 0.15)
            else Scalar(50.0, 120.0 - (y - horizon) * 0.1, 70.0)
            Imgproc.line(mat, Point(0.0, y.toDouble()), Point(1200.0, y.toDouble()), c)
        }
        val x = r.nextInt(150, 700)
        Imgproc.rectangle(mat, Point(x.toDouble(), 250.0), Point(x + 280.0, 600.0), Scalar(90.0, 110.0, 190.0), -1)
        Imgproc.rectangle(mat, Point(x + 60.0, 330.0), Point(x + 130.0, 420.0), Scalar(40.0, 40.0, 50.0), -1)
        repeat(12) {
            Imgproc.circle(
                mat, Point(r.nextInt(900, 1100).toDouble(), r.nextInt(200, 420).toDouble()), r.nextInt(30, 80),
                Scalar(40.0, r.nextInt(70, 130).toDouble(), 50.0), -1,
            )
        }
        if (whiteBorder) Imgproc.rectangle(mat, Point(0.0, 0.0), Point(1199.0, 799.0), Scalar(242.0, 244.0, 245.0), 80)
        return mat
    }

    /** Innenraum mit Türrahmen: viele gerade Kanten im Motiv und rechts eine sehr dunkle Bildpartie. */
    fun interior(seed: Int = 1): Mat {
        val r = Random(seed)
        val mat = Mat(800, 1200, CvType.CV_8UC3, Scalar(150.0, 180.0, 200.0))
        val left = 80.0 + r.nextInt(120)
        val right = 640.0 + r.nextInt(200)
        Imgproc.rectangle(mat, Point(left, 60.0), Point(right, 640.0), Scalar(50.0, 90.0, 160.0), 45)
        Imgproc.rectangle(mat, Point(0.0, 640.0), Point(1200.0, 800.0), Scalar(90.0, 130.0, 180.0), -1)
        Imgproc.rectangle(mat, Point(1200.0 - 60 - r.nextInt(160), 0.0), Point(1200.0, 800.0), Scalar(24.0, 30.0, 48.0), -1)
        Imgproc.ellipse(
            mat, Point(right - 60, 560.0), Size(190.0, 120.0), 10.0, 0.0, 360.0, Scalar(45.0, 60.0, 80.0), -1,
        )
        Imgproc.GaussianBlur(mat, mat, Size(5.0, 5.0), 0.0)
        return mat
    }

    /** Lampenlicht: warm und auf einer Seite deutlich dunkler. */
    fun lamp(scene: Mat): Mat {
        val light = Mat(1, W, CvType.CV_32FC3)
        for (x in 0 until W) {
            val f = 1.0 - 0.45 * x / W
            light.put(0, x, floatArrayOf((0.62 * f).toFloat(), (0.82 * f).toFloat(), f.toFloat()))
        }
        val full = Mat()
        Core.repeat(light, H, 1, full)
        val wide = Mat()
        scene.convertTo(wide, CvType.CV_32FC3)
        Core.multiply(wide, full, wide)
        wide.convertTo(scene, CvType.CV_8UC3)
        return scene
    }

    /**
     * Legt [photo] so auf den Tisch, dass seine Ecken bei [corners] liegen, plus Unschärfe und Rauschen.
     * [bow] wölbt die Seiten nach innen (Anteil der Fotogröße), wie bei einem nicht ganz flachen Foto.
     * [cast] verschiebt die Ecken eines harten Schlagschattens in Pixeln, wie ihn ein abstehendes Foto unter
     * einer Lampe wirft.
     */
    fun place(
        table: Mat, photo: Mat, corners: Quad, seed: Int = 1, bow: Double = 0.0, lamp: Boolean = false,
        cast: List<Point>? = null,
    ): Mat {
        val from = MatOfPoint2f(
            Point(0.0, 0.0), Point(photo.cols().toDouble(), 0.0),
            Point(photo.cols().toDouble(), photo.rows().toDouble()), Point(0.0, photo.rows().toDouble()),
        )
        val points = corners.points.map { Point(it.x * W.toDouble(), it.y * H.toDouble()) }.toTypedArray()
        // Leichter Schlagschatten, wie ihn ein aufliegendes Papierfoto wirft.
        val shadow = Mat.zeros(H, W, CvType.CV_8UC3)
        Imgproc.fillConvexPoly(
            shadow, MatOfPoint(*points.map { Point(it.x + 5, it.y + 6) }.toTypedArray()), Scalar.all(28.0)
        )
        Imgproc.GaussianBlur(shadow, shadow, Size(15.0, 15.0), 0.0)
        val scene = Mat()
        Core.subtract(table, shadow, scene)
        cast?.let { darken(scene, points.zip(it) { p, d -> Point(p.x + d.x, p.y + d.y) }) }
        val m = Imgproc.getPerspectiveTransform(from, MatOfPoint2f(*points))
        val size = Size(W.toDouble(), H.toDouble())
        val placed = Mat()
        Imgproc.warpPerspective(photo, placed, m, size, Imgproc.INTER_AREA, Core.BORDER_REPLICATE)
        val mask = Mat()
        Imgproc.warpPerspective(outline(photo, bow), mask, m, size, Imgproc.INTER_NEAREST)
        placed.copyTo(scene, mask)
        if (lamp) lamp(scene)
        listOf(placed, mask, shadow).forEach { it.release() }
        return noisy(scene, seed)
    }

    /** Im Schatten kommt noch gut die Hälfte des Lichts an. */
    private fun darken(scene: Mat, corners: List<Point>) {
        val light = Mat(H, W, CvType.CV_32FC3, Scalar.all(1.0))
        Imgproc.fillConvexPoly(light, MatOfPoint(*corners.toTypedArray()), Scalar.all(0.55))
        Imgproc.GaussianBlur(light, light, Size(9.0, 9.0), 0.0)
        val wide = Mat()
        scene.convertTo(wide, CvType.CV_32FC3)
        Core.multiply(wide, light, wide)
        wide.convertTo(scene, CvType.CV_8UC3)
        listOf(light, wide).forEach { it.release() }
    }

    private fun outline(photo: Mat, bow: Double): Mat {
        val w = photo.cols().toDouble()
        val h = photo.rows().toDouble()
        val steps = (0..40).map { it / 40.0 }
        fun inward(t: Double) = bow * sin(PI * t)
        val points = steps.map { Point(it * w, inward(it) * h) } +
            steps.map { Point(w - inward(it) * w, it * h) } +
            steps.map { Point(w - it * w, h - inward(it) * h) } +
            steps.map { Point(inward(it) * w, h - it * h) }
        val mask = Mat.zeros(photo.rows(), photo.cols(), CvType.CV_8U)
        Imgproc.fillPoly(mask, listOf(MatOfPoint(*points.toTypedArray())), Scalar(255.0))
        return mask
    }

    fun noisy(scene: Mat, seed: Int = 1): Mat {
        Imgproc.GaussianBlur(scene, scene, Size(3.0, 3.0), 0.0)
        Core.setRNGSeed(seed)
        val noise = Mat(scene.size(), CvType.CV_16SC3)
        Core.randn(noise, 0.0, 5.0)
        val wide = Mat()
        scene.convertTo(wide, CvType.CV_16SC3)
        Core.add(wide, noise, wide)
        wide.convertTo(scene, CvType.CV_8UC3)
        return scene
    }
}
