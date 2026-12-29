package de.memoryscan.app.scan

import de.memoryscan.app.scan.SyntheticPhotos.Table
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import kotlin.random.Random

class AutoCaptureTest {
    private val auto = AutoCapture()
    private val quad = Quad.full(.2f)
    private val moved = Quad(quad.points.map { Pt(it.x + .1f, it.y + .1f) })

    private fun pattern(seed: Int) = Random(seed).let { r -> FloatArray(100) { r.nextFloat() * 255 } }

    private fun frame(t: Long, photo: Int?, at: Quad = quad, sharp: Boolean = true, scene: Int = photo ?: 0) =
        FrameInfo(t, at.takeIf { photo != null }, sharp, pattern(scene), photo?.let(::pattern))

    /** Zeitpunkte aller Auslösungen, wenn alle 100 ms ein Bild kommt. */
    private fun play(from: Long, to: Long, make: (Long) -> FrameInfo) =
        (from..to step 100).filter { auto.onFrame(make(it)) }

    @Test
    fun triggersOnceWhenPhotoIsStill() = assertEquals(listOf(800L), play(0, 5000) { frame(it, 1) })

    @Test
    fun waitsForMovementAndBlurToEnd() {
        assertTrue(play(0, 2000) { frame(it, 1, if (it % 200 == 0L) quad else moved) }.isEmpty())
        assertTrue(play(2100, 4000) { frame(it, 1, sharp = false) }.isEmpty())
        assertEquals(1, play(4100, 6000) { frame(it, 1) }.size)
    }

    @Test
    fun capturesEachNewPhotoOnce() {
        assertEquals(1, play(0, 2000) { frame(it, 1) }.size)
        play(2100, 2500) { frame(it, null) }
        assertEquals(1, play(2600, 5000) { frame(it, 2) }.size)
        // Auch ohne sichtbare Lücke zwischen zwei Fotos.
        assertEquals(1, play(5100, 7000) { frame(it, 3) }.size)
    }

    @Test
    fun ignoresSamePhotoAfterHandOrShift() {
        play(0, 2000) { frame(it, 1) }
        play(2100, 2500) { frame(it, null) }
        assertTrue(play(2600, 5000) { frame(it, 1, moved, scene = 9) }.isEmpty())
        assertEquals(AutoCapture.State.ALREADY_CAPTURED, auto.state)
    }

    @Test
    fun retriesAfterFailedCapture() {
        play(0, 2000) { frame(it, 1) }
        auto.reset()
        assertEquals(1, play(2100, 4000) { frame(it, 1) }.size)
    }

    @Test
    fun waitsWhileHandIsInTheFrame() {
        // Rahmen bleibt gleich, aber der Inhalt ändert sich in jedem Bild.
        val hand = play(0, 3000) { t -> FrameInfo(t, quad, true, pattern(t.toInt() + 500), pattern(t.toInt() + 900)) }
        assertTrue(hand.isEmpty())
        assertEquals(1, play(3100, 5000) { frame(it, 1) }.size)
    }

    @Test
    fun shortDropoutDoesNotRestartWaiting() {
        val shots = play(0, 2000) { t -> FrameInfo(t, quad, true, pattern(1), pattern(1), measured = t != 400L) }
        assertEquals(listOf(800L), shots)
    }

    @Test
    fun worksWithRealFrames() {
        fun describe(photo: Int, noise: Int, corners: Quad, t: Long): FrameInfo {
            val scene = SyntheticPhotos.place(
                SyntheticPhotos.table(Table.WOOD), SyntheticPhotos.photo(photo), corners, noise
            )
            return FrameAnalysis.describe(scene, t).also { scene.release() }
        }
        val a = Quad(listOf(Pt(.12f, .3f), Pt(.88f, .3f), Pt(.88f, .68f), Pt(.12f, .68f)))
        val b = Quad(listOf(Pt(.15f, .35f), Pt(.91f, .36f), Pt(.90f, .74f), Pt(.14f, .73f)))
        var t = 0L
        fun run(photo: Int, corners: Quad) = (1..8).count { auto.onFrame(describe(photo, it, corners, t.also { t += 200 })) }
        assertEquals("erstes Foto", 1, run(1, a))
        assertEquals("dasselbe Foto verschoben", 0, run(1, b))
        assertEquals("zweites Foto an gleicher Stelle", 1, run(2, b))
        assertFalse(auto.onFrame(describe(2, 99, b, t)))
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun loadOpenCv() = DesktopOpenCv.load()
    }
}
