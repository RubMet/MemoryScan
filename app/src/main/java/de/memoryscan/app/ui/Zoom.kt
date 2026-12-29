package de.memoryscan.app.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs

/** Vergrößerung und Verschiebung eines Bildes. */
@Stable
class ZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    internal var size = IntSize.Zero

    val isZoomed: Boolean get() = scale > 1.01f

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    /** Vergrößert um [zoom], wobei der Punkt [focus] unter den Fingern bleibt. Liefert die wirksame Verschiebung. */
    fun transform(focus: Offset, pan: Offset, zoom: Float): Offset {
        val next = (scale * zoom).coerceIn(1f, MAX)
        val fromCenter = focus - Offset(size.width / 2f, size.height / 2f)
        val before = offset
        offset = limit(fromCenter - (fromCenter - offset) * (next / scale) + pan, next)
        scale = next
        return offset - before
    }

    fun toggle(focus: Offset) = if (isZoomed) reset() else transform(focus, Offset.Zero, DOUBLE_TAP).let {}

    private fun limit(value: Offset, scale: Float): Offset {
        val x = size.width * (scale - 1) / 2
        val y = size.height * (scale - 1) / 2
        return Offset(value.x.coerceIn(-x, x), value.y.coerceIn(-y, y))
    }

    private companion object {
        const val MAX = 6f
        const val DOUBLE_TAP = 2.5f
    }
}

/**
 * Zoomen mit zwei Fingern oder Doppeltippen. Unvergrößert, und am Rand eines vergrößerten Bildes, bleiben
 * Wischbewegungen für das Blättern übrig.
 */
fun Modifier.zoomable(state: ZoomState): Modifier = this
    .clipToBounds()
    .onSizeChanged { state.size = it }
    .pointerInput(state) { detectTapGestures(onDoubleTap = state::toggle) }
    .pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val event = awaitPointerEvent()
                val pinching = event.changes.count { it.pressed } >= 2
                if (pinching || state.isZoomed) {
                    val pan = event.calculatePan()
                    // Beim Loslassen gibt es keinen Mittelpunkt mehr, dann ändert sich auch nichts.
                    val centroid = event.calculateCentroid().takeIf { it != Offset.Unspecified } ?: Offset.Zero
                    val moved = state.transform(centroid, pan, event.calculateZoom())
                    val atEdge = !pinching && abs(pan.x) > abs(pan.y) && moved.x == 0f
                    if (!atEdge) event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
    .graphicsLayer {
        scaleX = state.scale
        scaleY = state.scale
        translationX = state.offset.x
        translationY = state.offset.y
    }
