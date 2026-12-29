package de.memoryscan.app.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadTest {
    private val quad = Quad(listOf(Pt(.1f, .2f), Pt(.9f, .1f), Pt(.8f, .9f), Pt(.2f, .8f)))

    @Test
    fun ordersCornersFromAnySequence() {
        val p = quad.points
        assertEquals(quad, Quad.ordered(listOf(p[2], p[0], p[3], p[1])))
        assertEquals(quad, Quad.ordered(p.reversed()))
    }

    @Test
    fun fourRotationsAreIdentity() {
        val turned = (1..4).fold(quad) { q, _ -> q.rotatedClockwise() }
        assertTrue(turned.maxDistanceTo(quad) < 1e-5f)
        // Nach einer Drehung liegt die frühere untere linke Ecke oben links.
        assertEquals(1f - .8f, quad.rotatedClockwise().points[0].x, 1e-5f)
        assertEquals(.2f, quad.rotatedClockwise().points[0].y, 1e-5f)
    }

    @Test
    fun rejectsCrossedCorners() {
        assertTrue(quad.isValid())
        assertTrue(Quad.full().isValid())
        assertFalse(quad.withPoint(0, Pt(.95f, .95f)).isValid())
    }
}
