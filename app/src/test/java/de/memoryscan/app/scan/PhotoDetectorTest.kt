package de.memoryscan.app.scan

import de.memoryscan.app.scan.SyntheticPhotos.Table
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar

class PhotoDetectorTest {
    private val straight = Quad(listOf(Pt(.12f, .3f), Pt(.88f, .3f), Pt(.88f, .68f), Pt(.12f, .68f)))
    private val rotated = Quad(listOf(Pt(.20f, .22f), Pt(.90f, .34f), Pt(.80f, .74f), Pt(.10f, .62f)))
    private val tilted = Quad(listOf(Pt(.20f, .30f), Pt(.80f, .31f), Pt(.92f, .72f), Pt(.08f, .70f)))
    private val small = Quad(listOf(Pt(.3f, .4f), Pt(.72f, .41f), Pt(.71f, .61f), Pt(.29f, .6f)))

    private fun check(name: String, table: Table, corners: Quad, border: Boolean = false, seed: Int = 1): String? {
        val scene = SyntheticPhotos.place(SyntheticPhotos.table(table, seed), SyntheticPhotos.photo(seed, border), corners, seed)
        val found = PhotoDetector.detect(scene)
        scene.release()
        val error = found?.quad?.maxDistanceTo(corners)
        println("%-32s Sicherheit=%.2f Abweichung=%.4f".format(name, found?.confidence ?: 0f, error ?: 9f))
        return if (found == null || !found.isConfident || error!! > 0.012f) name else null
    }

    @Test
    fun findsPhotosOnDifferentTables() {
        val failures = mutableListOf<String>()
        for (table in listOf(Table.DARK, Table.WHITE, Table.WOOD, Table.GRAY)) {
            for ((name, quad) in listOf("gerade" to straight, "gedreht" to rotated, "schräg" to tilted, "klein" to small)) {
                for (seed in 1..3) check("$table $name $seed", table, quad, seed = seed)?.let { failures += it }
            }
        }
        assertTrue("Nicht erkannt: $failures", failures.isEmpty())
    }

    @Test
    fun keepsWhiteBorderOfPhoto() {
        val failures = listOf(Table.DARK, Table.WOOD, Table.GRAY).flatMap { table ->
            listOf(straight, rotated, tilted).mapIndexedNotNull { i, quad -> check("Rand $table $i", table, quad, true) }
        }
        assertTrue("Nicht erkannt: $failures", failures.isEmpty())
    }

    /** Heller Fotorand auf fast gleich hellem Tisch, in mehreren Kontraststufen. Der Rand ist etwa 243 hell. */
    @Test
    fun keepsWhiteBorderOnBrightTable() {
        val failures = mutableListOf<String>()
        for (level in listOf(200.0, 215.0, 225.0)) for ((i, quad) in listOf(straight, rotated, tilted).withIndex()) {
            val table = Mat(SyntheticPhotos.H, SyntheticPhotos.W, CvType.CV_8UC3, Scalar(level, level + 2, level + 4))
            val scene = SyntheticPhotos.place(table, SyntheticPhotos.photo(1, true), quad)
            val found = PhotoDetector.detect(scene)
            val error = found?.quad?.maxDistanceTo(quad) ?: 9f
            println("Tisch %.0f %d Sicherheit=%.2f Abweichung=%.4f".format(level, i, found?.confidence ?: 0f, error))
            // Auf hellem Tisch ist der Schlagschatten so deutlich wie der Rand, daher etwas mehr Toleranz.
            if (found?.isConfident != true || error > 0.015f) failures += "$level/$i"
        }
        assertTrue("Nicht erkannt: $failures", failures.isEmpty())
    }

    /**
     * Kaum sichtbarer Rand: Das Ergebnis darf unsicher sein, aber nie sicher und falsch.
     * Ab etwa 243 sind Tisch und Rand gleich hell. Dann gibt es im Bild keine Kante, die man finden könnte.
     */
    @Test
    fun neverConfidentlyWrongOnBarelyVisibleBorder() {
        for (level in listOf(230.0, 232.0, 235.0, 238.0)) for (quad in listOf(straight, rotated, tilted)) {
            val table = Mat(SyntheticPhotos.H, SyntheticPhotos.W, CvType.CV_8UC3, Scalar(level, level + 1, level + 2))
            val found = PhotoDetector.detect(SyntheticPhotos.place(table, SyntheticPhotos.photo(1, true), quad))
            val error = found?.quad?.maxDistanceTo(quad) ?: 9f
            println("Tisch $level ${found?.confidence} $error")
            assertTrue("$level: $error", found?.isConfident != true || error < 0.015f)
        }
    }

    /** Randlose Fotos mit Türrahmen und dunkler Seite, leicht gewellt, unter Lampenlicht. */
    @Test
    fun findsWholePhotoDespiteFramesInMotif() {
        val failures = mutableListOf<String>()
        for (table in listOf(Table.BLACK, Table.DARK, Table.GRAY, Table.WHITE, Table.CREAM)) {
            for (lamp in listOf(false, true)) for ((i, quad) in listOf(straight, rotated, tilted).withIndex()) {
                val scene = SyntheticPhotos.place(
                    SyntheticPhotos.table(table), SyntheticPhotos.interior(i + 1), quad, i, bow = 0.006, lamp = lamp,
                )
                val found = PhotoDetector.detect(scene)
                val error = found?.quad?.maxDistanceTo(quad) ?: 9f
                if (found?.isConfident != true || error > 0.02f) failures += "$table lamp=$lamp $i: ${found?.confidence} $error"
            }
        }
        assertTrue("Nicht erkannt: $failures", failures.isEmpty())
    }

    /** Ein gewölbtes Foto unter einer Lampe wirft einen harten Schatten. Er gehört nicht zum Foto. */
    @Test
    fun ignoresCastShadow() {
        val topRight = listOf(Point(20.0, -6.0), Point(42.0, -44.0), Point(16.0, -12.0), Point(4.0, -3.0))
        val bottomRight = listOf(Point(30.0, 24.0), Point(30.0, 24.0), Point(34.0, 28.0), Point(28.0, 26.0))
        val failures = mutableListOf<String>()
        var unsure = 0
        for (table in listOf(Table.DARK, Table.GRAY, Table.WHITE, Table.CREAM)) {
            for (photo in listOf(SyntheticPhotos.interior(1), SyntheticPhotos.photo(2), SyntheticPhotos.photo(1, true))) {
                for ((c, cast) in listOf(topRight, bottomRight).withIndex()) for ((i, quad) in listOf(straight, rotated, tilted).withIndex()) {
                    val scene = SyntheticPhotos.place(SyntheticPhotos.table(table), photo, quad, i, cast = cast)
                    val found = PhotoDetector.detect(scene)
                    scene.release()
                    val error = found?.quad?.maxDistanceTo(quad) ?: 9f
                    if (found?.isConfident != true) unsure++
                    else if (error > 0.02f) failures += "$table $c $i: $error"
                }
            }
        }
        assertTrue("Falsch: $failures", failures.isEmpty())
        assertTrue("Zu oft unsicher: $unsure von 72", unsure <= 3)
    }

    @Test
    fun isNotConfidentWithoutPhoto() {
        for (table in Table.entries) for (seed in 1..4) {
            val scene = SyntheticPhotos.noisy(SyntheticPhotos.table(table, seed), seed)
            val found = PhotoDetector.detect(scene)
            scene.release()
            println("$table leer $seed: ${found?.confidence}")
            assertTrue("$table $seed: ${found?.confidence}", found?.isConfident != true)
        }
    }

    @Test
    fun isNotConfidentWhenPhotoIsCutOff() {
        val cutOff = Quad(listOf(Pt(-.2f, .3f), Pt(.7f, .3f), Pt(.7f, .7f), Pt(-.2f, .7f)))
        val scene = SyntheticPhotos.place(SyntheticPhotos.table(Table.DARK), SyntheticPhotos.photo(), cutOff)
        val found = PhotoDetector.detect(scene)
        println("abgeschnitten: ${found?.confidence}")
        assertTrue("${found?.confidence}", found?.isConfident != true)
    }

    @Test
    fun cropHasProportionsOfPhoto() {
        val scene = SyntheticPhotos.place(SyntheticPhotos.table(Table.DARK), SyntheticPhotos.photo(), straight)
        val crop = PhotoProcessor.crop(scene, straight)
        assertEquals(.76 * SyntheticPhotos.W, crop.cols().toDouble(), 2.0)
        assertEquals(.38 * SyntheticPhotos.H, crop.rows().toDouble(), 2.0)
    }

    /** Drehen im Editor und Drehen der Ecken müssen denselben Bildausschnitt ergeben. */
    @Test
    fun rotatingImageAndCornersKeepsContent() {
        val scene = SyntheticPhotos.place(SyntheticPhotos.table(Table.DARK), SyntheticPhotos.photo(), rotated)
        var quad = rotated
        for (turns in 1..3) {
            quad = quad.rotatedClockwise()
            val expected = PhotoProcessor.rotate(PhotoProcessor.crop(scene, rotated), turns)
            val actual = PhotoProcessor.crop(PhotoProcessor.rotate(scene.clone(), turns), quad)
            assertEquals(expected.size(), actual.size())
            val difference = Core.norm(expected, actual, Core.NORM_L1) / (expected.total() * 3)
            assertTrue("$turns: $difference", difference < 4)
        }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun loadOpenCv() = DesktopOpenCv.load()
    }
}
