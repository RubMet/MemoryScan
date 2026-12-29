package de.memoryscan.app.scan

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

/** Punkt in relativen Bildkoordinaten: (0,0) ist oben links, (1,1) unten rechts. */
data class Pt(val x: Float, val y: Float)

/** Viereck mit den Ecken in der Reihenfolge oben links, oben rechts, unten rechts, unten links. */
data class Quad(val points: List<Pt>) {
    init {
        require(points.size == 4)
    }

    /** Dreht das Viereck zusammen mit dem Bild um 90° im Uhrzeigersinn. */
    fun rotatedClockwise(): Quad {
        val r = points.map { Pt(1f - it.y, it.x) }
        return Quad(listOf(r[3], r[0], r[1], r[2]))
    }

    fun withPoint(index: Int, p: Pt): Quad =
        Quad(points.toMutableList().also { it[index] = Pt(p.x.coerceIn(0f, 1f), p.y.coerceIn(0f, 1f)) })

    /** Zieht alle Ecken um den Anteil [fraction] zur Mitte, damit kein Untergrund am Rand bleibt. */
    fun inset(fraction: Float): Quad {
        val cx = points.sumOf { it.x.toDouble() }.toFloat() / 4
        val cy = points.sumOf { it.y.toDouble() }.toFloat() / 4
        return Quad(points.map { Pt(it.x + (cx - it.x) * fraction, it.y + (cy - it.y) * fraction) })
    }

    /** Größte Verschiebung einer Ecke gegenüber [other]. */
    fun maxDistanceTo(other: Quad): Float =
        points.indices.maxOf { hypot(points[it].x - other.points[it].x, points[it].y - other.points[it].y) }

    /** True, wenn die Ecken im Uhrzeigersinn ein konvexes Viereck mit Mindestgröße bilden. */
    fun isValid(): Boolean = (0..3).all { i ->
        val a = points[i]
        val b = points[(i + 1) % 4]
        val c = points[(i + 2) % 4]
        (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > MIN_CROSS
    }

    companion object {
        private const val MIN_CROSS = 0.0005f

        fun full(margin: Float = 0f) = Quad(
            listOf(
                Pt(margin, margin), Pt(1 - margin, margin),
                Pt(1 - margin, 1 - margin), Pt(margin, 1 - margin),
            )
        )

        /** Bringt vier beliebig angeordnete Punkte in die Reihenfolge OL, OR, UR, UL. */
        fun ordered(pts: List<Pt>): Quad {
            require(pts.size == 4)
            val cx = pts.sumOf { it.x.toDouble() } / 4
            val cy = pts.sumOf { it.y.toDouble() } / 4
            // Bildkoordinaten: y zeigt nach unten, steigender Winkel läuft also im Uhrzeigersinn.
            val clockwise = pts.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }
            val start = clockwise.indices.minBy { clockwise[it].x + clockwise[it].y }
            return Quad(List(4) { clockwise[(start + it) % 4] })
        }

        /** Größte Abweichung eines Innenwinkels von 90° (in Grad), Punkte in Pixelkoordinaten. */
        fun maxAngleDeviation(p: List<Pt>): Float = (0..3).maxOf { i ->
            val a = p[(i + 3) % 4]
            val b = p[i]
            val c = p[(i + 1) % 4]
            val ux = a.x - b.x
            val uy = a.y - b.y
            val vx = c.x - b.x
            val vy = c.y - b.y
            val len = hypot(ux, uy) * hypot(vx, vy)
            if (len < 1e-3f) 90f
            else abs(90f - Math.toDegrees(acos(((ux * vx + uy * vy) / len).coerceIn(-1f, 1f)).toDouble()).toFloat())
        }
    }
}

data class Detection(val quad: Quad, val confidence: Float) {
    val isConfident: Boolean get() = confidence >= CONFIDENT

    companion object {
        const val CONFIDENT = 0.78f
    }
}
