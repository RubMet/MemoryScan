package de.memoryscan.app.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadTrackerTest {
    private val tracker = QuadTracker()
    private val outer = Quad.full(.1f)
    private val inner = Quad.full(.25f)

    private fun shifted(quad: Quad, by: Float) = Quad(quad.points.map { Pt(it.x + by, it.y + by) })

    /** Spielt Einzelergebnisse im Abstand von 60 ms ab und liefert die angezeigten Rahmen. */
    private fun play(from: Int, frames: List<Quad?>) = frames.mapIndexed { i, q -> tracker.update((from + i) * 60L, q) }

    @Test
    fun appearsAfterTwoMatchingFrames() {
        assertNull(tracker.update(0, outer))
        assertEquals(outer, tracker.update(60, outer))
    }

    @Test
    fun doesNotJumpBetweenTwoCandidates() {
        play(0, List(3) { outer })
        val shown = play(3, List(40) { if (it % 3 == 0) outer else inner })
        assertTrue(shown.all { it != null && it.maxDistanceTo(outer) < 0.01f })
    }

    @Test
    fun followsRealChangeQuickly() {
        play(0, List(5) { outer })
        assertEquals(inner, play(5, List(3) { inner }).last())
    }

    @Test
    fun bridgesShortDropoutButDisappearsWithoutPhoto() {
        play(0, List(3) { outer })
        assertNotNull(play(3, List(4) { null }).last())
        assertNull(play(7, List(10) { null }).last())
    }

    @Test
    fun dampsJitter() {
        play(0, List(3) { outer })
        val shown = play(3, List(30) { shifted(outer, if (it % 2 == 0) .006f else -.006f) }).filterNotNull()
        val swing = shown.zipWithNext { a, b -> a.maxDistanceTo(b) }.drop(3).max()
        assertTrue("Schwankung $swing", swing < 0.008f) // Rohwerte schwanken um 0,017
    }

    @Test
    fun followsSlowMovement() {
        play(0, List(3) { outer })
        val target = shifted(outer, .08f)
        play(3, List(16) { shifted(outer, .005f * (it + 1)) })
        assertTrue(tracker.update(19 * 60L, target)!!.maxDistanceTo(target) < 0.02f)
    }
}
