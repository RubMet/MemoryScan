package de.memoryscan.app.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc

class AutoColorTest {
    private val motifs = listOf(
        "Landschaft" to { SyntheticPhotos.photo(1) }, "Rand" to { SyntheticPhotos.photo(2, true) },
        "Innenraum" to { SyntheticPhotos.interior(1) }, "Innenraum 2" to { SyntheticPhotos.interior(4) },
    )

    /** Multipliziert Blau, Grün, Rot und verschiebt alle Kanäle. */
    private fun change(source: Mat, b: Double, g: Double, r: Double, offset: Double = 0.0): Mat {
        val wide = Mat()
        source.convertTo(wide, CvType.CV_32FC3)
        Core.multiply(wide, Scalar(b, g, r), wide)
        Core.add(wide, Scalar.all(offset), wide)
        return Mat().also { wide.convertTo(it, CvType.CV_8UC3) }
    }

    private fun corrected(source: Mat) = source.clone().also {
        PhotoProcessor.applyColor(it, ColorAdjust(auto = AutoColor.estimate(it)))
    }

    private fun distance(a: Mat, b: Mat) = Core.norm(a, b, Core.NORM_L1) / (a.total() * 3)

    /** Farbstich, gemessen als Unterschied zwischen mittlerem Rot und Blau gegenüber dem Vorbild. */
    private fun cast(image: Mat, original: Mat): Double {
        val a = Core.mean(image).`val`
        val b = Core.mean(original).`val`
        return Math.log(a[2] / a[0]) - Math.log(b[2] / b[0])
    }

    @Test
    fun removesLampLight() {
        for ((name, photo) in motifs) {
            val original = photo()
            val scan = change(original, 0.62, 0.82, 1.0)
            val before = cast(scan, original)
            val after = cast(corrected(scan), original)
            println("$name: Farbstich vorher %.2f, nachher %.2f".format(before, after))
            assertTrue("$name: $before -> $after", Math.abs(after) < before * 0.6)
        }
    }

    @Test
    fun refreshesFadedPhotos() {
        for ((name, photo) in motifs) {
            val original = photo()
            val scan = change(original, 0.45, 0.45, 0.45, 80.0)
            fun range(m: Mat) = Core.minMaxLoc(m.reshape(1)).let { it.maxVal - it.minVal }
            val result = corrected(scan)
            println("$name: Umfang ${range(scan)} -> ${range(result)}, Abstand ${distance(scan, original)} -> ${distance(result, original)}")
            assertTrue(name, range(result) > range(scan) * 1.2)
            assertTrue(name, distance(result, original) < distance(scan, original))
        }
    }

    /** Ein Foto mit weißen und schwarzen Stellen ist in Ordnung und bleibt es. */
    @Test
    fun keepsGoodPhotos() {
        val photo = SyntheticPhotos.photo(2, true)
        Imgproc.rectangle(photo, Point(300.0, 300.0), Point(600.0, 500.0), Scalar.all(8.0), -1)
        val change = distance(corrected(photo), photo)
        println("Änderung am guten Foto: $change")
        assertTrue("$change", change < 4)
    }

    /** Ohne weiße Stelle ist nicht erkennbar, ob Rot gewollt ist. Die Stimmung muss erhalten bleiben. */
    @Test
    fun sunsetStaysWarm() {
        val sunset = Mat(600, 900, CvType.CV_8UC3)
        for (y in 0 until 600) {
            val f = y / 600.0
            Imgproc.line(sunset, Point(0.0, y.toDouble()), Point(899.0, y.toDouble()), Scalar(60 - 40 * f, 130 - 90 * f, 245 - 160 * f))
        }
        val mean = Core.mean(corrected(sunset)).`val`
        println("Sonnenuntergang: Rot ${mean[2]}, Grün ${mean[1]}, Blau ${mean[0]}")
        assertTrue(mean[2] > mean[0] * 1.8 && mean[2] > mean[1] * 1.2)
    }

    @Test
    fun ignoresImagesWithoutClues() {
        for (value in listOf(5.0, 128.0, 250.0)) {
            assertNull(AutoColor.estimate(Mat(400, 600, CvType.CV_8UC3, Scalar(value * 0.8, value, value))))
        }
        val dark = change(SyntheticPhotos.interior(1), 0.12, 0.12, 0.12)
        assertNull(AutoColor.estimate(dark))
        assertNull(AutoColor.estimate(Mat(4, 4, CvType.CV_8UC3, Scalar.all(100.0))))
    }

    /** Einzelne Glanzpunkte dürfen nicht als Weiß des Fotos gelten. */
    @Test
    fun ignoresSmallGlare() {
        val scan = change(SyntheticPhotos.interior(1), 0.62, 0.82, 1.0)
        val before = AutoColor.estimate(scan)!!
        Imgproc.circle(scan, Point(400.0, 300.0), 40, Scalar.all(255.0), -1)
        val after = AutoColor.estimate(scan)!!
        assertEquals(before.blue, after.blue, 0.12f)
    }

    /** Vorschau (halbe Größe) und Datei bekommen dieselbe Korrektur. */
    @Test
    fun sizeDoesNotMatter() {
        val scan = change(SyntheticPhotos.photo(1), 0.62, 0.82, 1.0)
        val half = Mat()
        Imgproc.resize(scan, half, Size(), .5, .5, Imgproc.INTER_AREA)
        val full = AutoColor.estimate(scan)!!
        val small = AutoColor.estimate(half)!!
        for (c in 0..2) {
            assertEquals(full.gains[c], small.gains[c], 0.03f)
            assertEquals(full.offsets[c], small.offsets[c], 4f)
        }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun loadOpenCv() = DesktopOpenCv.load()
    }
}
