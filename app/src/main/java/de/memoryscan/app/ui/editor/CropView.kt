package de.memoryscan.app.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import de.memoryscan.app.scan.Pt
import de.memoryscan.app.scan.Quad
import de.memoryscan.app.ui.theme.Marker
import kotlin.math.min
import kotlin.math.roundToInt

private val EDGE_SPACE = 28.dp
private val TOUCH_RADIUS = 56.dp
private val LENS_RADIUS = 60.dp
private const val LENS_ZOOM = 2.5f

/** Ganzes Bild mit vier ziehbaren Ecken. Beim Ziehen zeigt eine Lupe die Stelle unter dem Finger. */
@Composable
fun CropView(bitmap: Bitmap, quad: Quad, filter: ColorFilter?, onChange: (Quad) -> Unit, modifier: Modifier) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val currentQuad by rememberUpdatedState(quad)
    val change by rememberUpdatedState(onChange)
    var active by remember { mutableIntStateOf(-1) }
    var finger by remember { mutableStateOf(Offset.Zero) }

    Canvas(
        modifier
            .systemGestureExclusion()
            .semantics { contentDescription = "Zuschnitt, vier verschiebbare Ecken" }
            .pointerInput(bitmap) {
                val area = fitted(image, Size(size.width.toFloat(), size.height.toFloat()), EDGE_SPACE.toPx())
                detectDragGestures(
                    onDragStart = { start ->
                        val corners = currentQuad.points.map { it.on(area) }
                        val nearest = corners.indices.minBy { (corners[it] - start).getDistance() }
                        active = if ((corners[nearest] - start).getDistance() <= TOUCH_RADIUS.toPx()) nearest else -1
                        // Die Ecke wandert relativ zum Finger und springt beim Antippen nicht.
                        finger = corners[nearest]
                    },
                    onDragEnd = { active = -1 },
                    onDragCancel = { active = -1 },
                ) { event, amount ->
                    if (active >= 0) {
                        event.consume()
                        finger += amount
                        val p = Pt((finger.x - area.left) / area.width, (finger.y - area.top) / area.height)
                        change(currentQuad.withPoint(active, p))
                    }
                }
            }
    ) {
        val area = fitted(image, size, EDGE_SPACE.toPx())
        drawPhoto(image, area, filter)
        val corners = quad.points.map { it.on(area) }
        val outline = Path().apply {
            corners.forEachIndexed { i, c -> if (i == 0) moveTo(c.x, c.y) else lineTo(c.x, c.y) }
            close()
        }
        val outside = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(area)
            addPath(outline)
        }
        drawPath(outside, Color.Black.copy(alpha = 0.55f))
        drawPath(outline, Marker, style = Stroke(2.dp.toPx()))
        corners.forEachIndexed { i, c ->
            drawCircle(Color.Black.copy(alpha = 0.35f), 13.dp.toPx(), c)
            drawCircle(if (i == active) Color.White else Marker, 11.dp.toPx(), c, style = Stroke(3.dp.toPx()))
        }
        if (active in corners.indices) drawLens(image, area, filter, corners[active], outline)
    }
}

private fun DrawScope.drawLens(image: ImageBitmap, area: Rect, filter: ColorFilter?, focus: Offset, outline: Path) {
    val radius = LENS_RADIUS.toPx()
    val gap = 12.dp.toPx() + radius
    // Die Lupe weicht dem Finger in die gegenüberliegende obere Ecke aus.
    val center = Offset(if (focus.x < size.width / 2) size.width - gap else gap, gap)
    val circle = Path().apply { addOval(Rect(center, radius)) }
    clipPath(circle) {
        drawRect(Color.Black)
        with(drawContext.transform) {
            translate(center.x - focus.x, center.y - focus.y)
            scale(LENS_ZOOM, LENS_ZOOM, focus)
        }
        drawPhoto(image, area, filter)
        drawPath(outline, Marker, style = Stroke(1.dp.toPx()))
    }
    drawCircle(Color.White, radius, center, style = Stroke(2.dp.toPx()))
}

private fun DrawScope.drawPhoto(image: ImageBitmap, area: Rect, filter: ColorFilter?) {
    drawImage(
        image,
        dstOffset = IntOffset(area.left.roundToInt(), area.top.roundToInt()),
        dstSize = IntSize(area.width.roundToInt(), area.height.roundToInt()),
        colorFilter = filter,
        filterQuality = FilterQuality.Medium,
    )
}

private fun fitted(image: ImageBitmap, size: Size, space: Float): Rect {
    val scale = min((size.width - 2 * space) / image.width, (size.height - 2 * space) / image.height)
        .coerceAtLeast(0.01f)
    val w = image.width * scale
    val h = image.height * scale
    return Rect(Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h))
}

private fun Pt.on(area: Rect) = Offset(area.left + x * area.width, area.top + y * area.height)
