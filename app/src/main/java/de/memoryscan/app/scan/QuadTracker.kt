package de.memoryscan.app.scan

/**
 * Macht aus den Einzelergebnissen der Vorschaubilder einen ruhigen Rahmen: Kleine Schwankungen werden
 * geglättet, kurze Aussetzer überbrückt, und ein Sprung an eine andere Stelle muss sich erst bestätigen.
 */
class QuadTracker(
    private val confirmFrames: Int = 3,
    private val holdMs: Long = 500,
    private val jump: Float = 0.04f,
) {
    private var current: Quad? = null
    private var lastSeen = 0L
    private var pending: Quad? = null
    private var pendingCount = 0

    fun update(timeMs: Long, measured: Quad?): Quad? {
        val shown = current
        when {
            measured == null -> clearPending()
            shown != null && measured.maxDistanceTo(shown) <= jump -> {
                current = smooth(shown, measured)
                lastSeen = timeMs
                clearPending()
            }
            else -> {
                val same = pending?.let { measured.maxDistanceTo(it) <= jump } == true
                pendingCount = if (same) pendingCount + 1 else 1
                pending = measured
                // Ohne sichtbaren Rahmen genügt ein Bild weniger, damit er zügig erscheint.
                if (pendingCount >= if (shown == null) confirmFrames - 1 else confirmFrames) {
                    current = measured
                    lastSeen = timeMs
                    clearPending()
                }
            }
        }
        if (current != null && timeMs - lastSeen > holdMs) current = null
        return current
    }

    private fun clearPending() {
        pending = null
        pendingCount = 0
    }

    /** Zittern wird stark gedämpft, echter Bewegung folgt der Rahmen fast ohne Verzögerung. */
    private fun smooth(from: Quad, to: Quad): Quad {
        val weight = (0.25f + 0.75f * from.maxDistanceTo(to) / jump).coerceAtMost(1f)
        return Quad(from.points.zip(to.points) { a, b -> Pt(a.x + (b.x - a.x) * weight, a.y + (b.y - a.y) * weight) })
    }
}
