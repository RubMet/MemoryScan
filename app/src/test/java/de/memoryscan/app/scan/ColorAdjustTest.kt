package de.memoryscan.app.scan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar

class ColorAdjustTest {
    private fun preview(m: FloatArray, r: Float, g: Float, b: Float) =
        List(3) { (m[it * 5] * r + m[it * 5 + 1] * g + m[it * 5 + 2] * b + m[it * 5 + 4]).coerceIn(0f, 255f) }

    @Test
    fun neutralChangesNothing() {
        val identity = FloatArray(20).also { m -> listOf(0, 6, 12, 18).forEach { m[it] = 1f } }
        assertArrayEquals(identity, ColorAdjust().matrix(), 1e-4f)
    }

    @Test
    fun blackWhiteIsGrayEvenWithWarmth() {
        val (r, g, b) = preview(ColorAdjust(blackWhite = true, warmth = 1f).matrix(), 200f, 80f, 20f)
        assertEquals(r, g, 0.01f)
        assertEquals(g, b, 0.01f)
    }

    @Test
    fun brightnessAndWarmthPointInTheRightDirection() {
        assertTrue(preview(ColorAdjust(brightness = .5f).matrix(), 100f, 100f, 100f)[0] > 100f)
        val warm = preview(ColorAdjust(warmth = .5f).matrix(), 100f, 100f, 100f)
        assertTrue(warm[0] > warm[2])
    }

    @Test
    fun savedImageMatchesPreview() {
        val color = ColorAdjust(brightness = .2f, contrast = .3f, saturation = -.4f, warmth = .5f)
        val bgr = Mat(1, 1, CvType.CV_8UC3, Scalar(60.0, 120.0, 180.0))
        PhotoProcessor.applyColor(bgr, color)
        val saved = bgr.get(0, 0)
        val expected = preview(color.matrix(), 180f, 120f, 60f)
        for (c in 0..2) assertEquals(expected[c].toDouble(), saved[2 - c], 1.0)
    }

    /** Die automatische Korrektur wirkt zuerst, die Regler auf deren Ergebnis. */
    @Test
    fun automaticLevelsComeBeforeSliders() {
        val levels = Levels(1.1f, 1.2f, 1.5f, -5f, 3f, 8f)
        val sliders = ColorAdjust(brightness = .1f, contrast = .2f, saturation = -.3f, warmth = .4f)
        val expected = preview(sliders.matrix(), 100 * 1.1f - 5, 90 * 1.2f + 3, 60 * 1.5f + 8)
        val actual = preview(sliders.copy(auto = levels).matrix(), 100f, 90f, 60f)
        for (c in 0..2) assertEquals(expected[c], actual[c], 0.01f)
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun loadOpenCv() = DesktopOpenCv.load()
    }
}
