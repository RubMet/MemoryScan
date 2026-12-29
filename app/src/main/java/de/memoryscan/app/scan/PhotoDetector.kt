package de.memoryscan.app.scan

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sucht das abfotografierte Papierfoto im Kamerabild.
 *
 * Mehrere Verfahren liefern Kandidaten, die danach alle nach demselben Maßstab bewertet werden:
 * Wie gut liegen die vier Seiten auf echten Kanten, wie rechtwinklig und wie vollständig ist die Form?
 */
object PhotoDetector {
    private const val WORK_SIZE = 720.0
    private const val MIN_AREA = 0.06
    private const val OUTER_BONUS = 0.12f

    /** Kantenschwelle, ab der der Untergrund als gemustert gilt. */
    private const val TEXTURED = 6f
    private const val UNSURE = 0.6f

    /** Unter diesem Anteil der Helligkeit des Untergrunds gilt eine Fläche als Schatten. */
    private const val SHADED = 0.9f

    /** Nur so dunkle Schatten haben eine Kante, die mit der des Fotos verwechselt wird. Hellere Streifen
     * gehören eher zum Motiv, etwa eine weiße Wand auf cremefarbenem Tisch. */
    private const val HARD_SHADOW = 0.76f

    /** So viele weiter außen liegende Kanten werden je Seite ausprobiert. */
    private const val MAX_LINES = 1
    private const val MAX_AREA = 0.97
    private const val SAMPLES = 64

    /** Über so viele benachbarte Messpunkte wird gemittelt. Eine schwache Kante bleibt, Rauschen verschwindet. */
    private const val WINDOW = 7

    /** Pixel-Viereck im verkleinerten Bild samt Anteil der Fläche, den die gefundene Kontur ausfüllt. */
    private class Candidate(val points: List<Pt>, val fill: Float)

    private class Scored(val points: List<Pt>, val confidence: Float, val area: Double)

    /** [bgr] ist ein aufrechtes 8-Bit-BGR-Bild. Liefert den besten Kandidaten, auch wenn er unsicher ist. */
    fun detect(bgr: Mat): Detection? {
        val mats = mutableListOf<Mat>()
        fun mat() = Mat().also { mats += it }
        try {
            val scale = min(1.0, WORK_SIZE / max(bgr.cols(), bgr.rows()))
            val small = mat()
            Imgproc.resize(bgr, small, Size(), scale, scale, Imgproc.INTER_AREA)
            val lab = mat()
            Imgproc.cvtColor(small, lab, Imgproc.COLOR_BGR2Lab)
            Imgproc.GaussianBlur(lab, lab, Size(5.0, 5.0), 0.0)
            val channels = mutableListOf<Mat>()
            Core.split(lab, channels)
            mats += channels

            val candidates = mutableListOf<Candidate>()
            val masks = edgeMasks(channels, ::mat) + backgroundMasks(lab, channels, ::mat)
            masks.forEach { collectQuads(it, candidates) }
            if (candidates.isEmpty()) return null

            val gradients = Gradients(channels, ::mat)
            val w0 = small.cols()
            val h0 = small.rows()
            val direct = distinct(candidates.mapNotNull { score(it, gradients, w0, h0) })
            val widened = direct.take(3).flatMap { widen(it, gradients) }.mapNotNull { score(it, gradients, w0, h0) }
            // Auf gemustertem Untergrund liegt neben jeder Seite irgendeine Linie. Eine weiter außen gefundene
            // Kante muss dort besser sein als der direkte Fund, nicht nur fast so gut.
            val textured = gradients.threshold > TEXTURED
            val handicap = if (textured) OUTER_BONUS + 0.02f else 0f
            val scored = distinct(direct + widened.map { Scored(it.points, it.confidence - handicap, it.area) })
            val best = scored.firstOrNull() ?: return null
            // Rechtecke im Motiv und weiße Fotoränder: Liegt ein fast gleich guter Kandidat außen herum,
            // ist er das ganze Foto.
            val outermost = scored
                .filter { it.confidence >= best.confidence - OUTER_BONUS && encloses(it.points, best.points) }
                .maxByOrNull { it.area } ?: best
            // Unter einer Lampe wirft ein gewölbtes Foto einen harten Schatten, dessen Kante oft deutlicher ist
            // als die des Fotos.
            val colors = Colors(small, ::mat)
            val chosen = trimShadow(outermost, colors, gradients, w0, h0)

            val w = small.cols().toFloat()
            val h = small.rows().toFloat()
            val quad = Quad.ordered(
                chosen.points.map { Pt((it.x / w).coerceIn(0f, 1f), (it.y / h).coerceIn(0f, 1f)) }
            )
            // Gewinnt dort trotz deutlicherer innerer Kante der äußere Kandidat, soll das Bild geprüft werden.
            val ambiguous = textured && best.confidence > outermost.confidence + 0.06f
            val doubtful = ambiguous || (!textured && hasFaintFrame(chosen.points, gradients, colors))
            val confidence = if (doubtful) min(chosen.confidence, UNSURE) else chosen.confidence
            return if (quad.isValid()) Detection(quad, confidence) else null
        } finally {
            mats.forEach { it.release() }
        }
    }

    private fun edgeMasks(channels: List<Mat>, mat: () -> Mat): List<Mat> {
        val kernel = mat().also {
            Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)).copyTo(it)
        }
        val thresholds = listOf(0 to 8.0, 0 to 20.0, 0 to 60.0, 1 to 7.0, 1 to 14.0, 2 to 7.0, 2 to 14.0)
        return thresholds.map { (channel, low) ->
            val edges = mat()
            Imgproc.Canny(channels[channel], edges, low, low * 2.5)
            Imgproc.dilate(edges, edges, kernel)
            edges
        }
    }

    /** Trennt alles ab, was sich farblich vom Bildrand (= Untergrund) unterscheidet. */
    private fun backgroundMasks(lab: Mat, channels: List<Mat>, mat: () -> Mat): List<Mat> {
        val background = borderMedian(lab)
        val distance = mat()
        channels.forEachIndexed { i, channel ->
            val diff = mat()
            Core.absdiff(channel, Scalar(background[i].toDouble()), diff)
            if (i == 0) diff.copyTo(distance)
            else Core.addWeighted(distance, 1.0, diff, 2.0, 0.0, distance)
        }
        val open = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
        val close = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
        val otsuMask = mat()
        val otsu = Imgproc.threshold(distance, otsuMask, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        val masks = listOf(otsuMask) + listOf(0.5, 0.25).map { factor ->
            mat().also { Imgproc.threshold(distance, it, max(8.0, otsu * factor), 255.0, Imgproc.THRESH_BINARY) }
        }
        masks.forEach {
            Imgproc.morphologyEx(it, it, Imgproc.MORPH_CLOSE, close)
            Imgproc.morphologyEx(it, it, Imgproc.MORPH_OPEN, open)
        }
        open.release()
        close.release()
        return masks
    }

    private fun borderMedian(lab: Mat): IntArray {
        val w = lab.cols()
        val h = lab.rows()
        val data = ByteArray(w * h * 3)
        lab.get(0, 0, data)
        val strip = max(2, (min(w, h) * 0.03).roundToInt())
        val histograms = Array(3) { IntArray(256) }
        var count = 0
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            if (x >= strip && x < w - strip && y >= strip && y < h - strip) continue
            val i = (y * w + x) * 3
            for (c in 0..2) histograms[c][data[i + c].toInt() and 0xFF]++
            count++
        }
        return IntArray(3) { c ->
            var sum = 0
            histograms[c].indexOfFirst { sum += it; sum * 2 >= count }
        }
    }

    private fun collectQuads(mask: Mat, out: MutableList<Candidate>) {
        val imageArea = mask.cols().toDouble() * mask.rows()
        val contours = mutableListOf<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()
        for (contour in contours) {
            if (Imgproc.boundingRect(contour).area() >= imageArea * MIN_AREA) addQuads(contour, imageArea, out)
            contour.release()
        }
    }

    private fun addQuads(contour: MatOfPoint, imageArea: Double, out: MutableList<Candidate>) {
        val indices = MatOfInt()
        Imgproc.convexHull(contour, indices)
        val all = contour.toArray()
        val hull = MatOfPoint2f(*indices.toArray().map { all[it] }.toTypedArray())
        indices.release()
        val hullArea = Imgproc.contourArea(hull)
        if (hull.rows() >= 4 && hullArea >= imageArea * MIN_AREA) {
            val perimeter = Imgproc.arcLength(hull, true)
            for (epsilon in doubleArrayOf(0.01, 0.02, 0.03, 0.05, 0.07)) {
                val approx = MatOfPoint2f()
                Imgproc.approxPolyDP(hull, approx, epsilon * perimeter, true)
                val points = approx.toArray()
                approx.release()
                if (points.size < 4) break
                if (points.size == 4) {
                    add(points, hullArea, imageArea, out)
                    break
                }
            }
            val corners = arrayOfNulls<Point>(4)
            Imgproc.minAreaRect(hull).points(corners)
            add(corners.requireNoNulls(), hullArea, imageArea, out)
        }
        hull.release()
    }

    private fun add(points: Array<Point>, hullArea: Double, imageArea: Double, out: MutableList<Candidate>) {
        val quad = points.map { Pt(it.x.toFloat(), it.y.toFloat()) }
        val area = area(quad)
        if (area < imageArea * MIN_AREA || area > imageArea * MAX_AREA) return
        val fill = (min(area, hullArea) / max(area, hullArea)).toFloat()
        if (fill < 0.8f) return
        out += Candidate(Quad.ordered(quad).points, fill)
    }

    private fun area(p: List<Pt>): Double {
        var sum = 0.0
        for (i in p.indices) {
            val a = p[i]
            val b = p[(i + 1) % p.size]
            sum += a.x.toDouble() * b.y - b.x.toDouble() * a.y
        }
        return abs(sum) / 2
    }

    /** Helligkeits- und Farbverläufe des Bildes, abfragbar quer zu einer beliebigen Linie. */
    private class Gradients(channels: List<Mat>, mat: () -> Mat) {
        val width = channels[0].cols()
        val height = channels[0].rows()
        private val dx = channels.map { sobel(it, 1, 0, mat) }
        private val dy = channels.map { sobel(it, 0, 1, mat) }

        private fun sobel(channel: Mat, x: Int, y: Int, mat: () -> Mat): FloatArray {
            val result = mat()
            Imgproc.Sobel(channel, result, CvType.CV_32F, x, y, 3, 0.25)
            return FloatArray(width * height).also { result.get(0, 0, it) }
        }

        /**
         * Ab dieser Stärke gilt eine Stelle als Kante. Maßstab ist der Untergrund am Bildrand: Auf glattem
         * Tisch zählt schon ein schwacher Übergang, bei Holzmaserung nur ein deutlicher.
         */
        val threshold: Float = run {
            val strip = max(4, (min(width, height) * 0.06f).roundToInt())
            val sample = ArrayList<Float>()
            for (y in 3 until height - 3 step 3) for (x in 3 until width - 3 step 3) {
                if (x in strip until width - strip && y in strip until height - strip) continue
                val p = y * width + x
                sample += max(hypot(dx[0][p], dy[0][p]), 2f * max(hypot(dx[1][p], dy[1][p]), hypot(dx[2][p], dy[2][p])))
            }
            sample.sort()
            (sample[(sample.size * 0.9f).toInt()] * 1.3f).coerceIn(2.5f, 10f)
        }

        fun signed(channel: Int, x: Float, y: Float, nx: Float, ny: Float): Float {
            val xi = x.roundToInt()
            val yi = y.roundToInt()
            if (xi < 0 || yi < 0 || xi >= width || yi >= height) return 0f
            val i = yi * width + xi
            // Farbkanäle haben einen kleineren Wertebereich als die Helligkeit.
            return (if (channel == 0) 1f else 2f) * (dx[channel][i] * nx + dy[channel][i] * ny)
        }

        fun across(x: Float, y: Float, nx: Float, ny: Float): Float =
            max(abs(signed(0, x, y, nx, ny)), max(abs(signed(1, x, y, nx, ny)), abs(signed(2, x, y, nx, ny))))

        /**
         * Anteil der Strecke von [a] nach [b], der auf einer Kante liegt, wenn man sie um die Abstände
         * [offsets] quer verschiebt. Gemittelt wird mit Vorzeichen, zufällige Struktur hebt sich dadurch auf.
         */
        fun support(a: Pt, b: Pt, offsets: IntRange, limit: Float = threshold): Float {
            val length = hypot(b.x - a.x, b.y - a.y)
            if (length < 10f) return 0f
            val nx = -(b.y - a.y) / length
            val ny = (b.x - a.x) / length
            val hit = BooleanArray(SAMPLES)
            val sums = FloatArray(SAMPLES + 1)
            for (offset in offsets) for (c in 0..2) {
                for (s in 0 until SAMPLES) {
                    val t = 0.03f + 0.94f * s / (SAMPLES - 1)
                    val x = a.x + (b.x - a.x) * t + nx * offset
                    val y = a.y + (b.y - a.y) * t + ny * offset
                    sums[s + 1] = sums[s] + signed(c, x, y, nx, ny)
                }
                for (s in 0 until SAMPLES) {
                    if (hit[s]) continue
                    val from = max(0, s - WINDOW / 2)
                    val to = min(SAMPLES, s + WINDOW / 2 + 1)
                    if (abs(sums[to] - sums[from]) / (to - from) > limit) hit[s] = true
                }
            }
            return hit.count { it }.toFloat() / SAMPLES
        }
    }

    /** Sortiert nach Bewertung und entfernt fast gleiche Vierecke. */
    private fun distinct(all: List<Scored>): List<Scored> {
        val result = mutableListOf<Scored>()
        for (s in all.sortedByDescending { it.confidence }) {
            if (result.none { r -> r.points.indices.all { hypot(r.points[it].x - s.points[it].x, r.points[it].y - s.points[it].y) < 3f } }) {
                result += s
            }
        }
        return result
    }

    /**
     * Sucht außerhalb jeder Seite nach weiteren parallelen Kanten. So werden aus einem Türrahmen im Motiv
     * oder dem Bild innerhalb eines weißen Randes Vorschläge für das ganze Foto.
     */
    private fun widen(quad: Scored, g: Gradients): List<Candidate> {
        val p = quad.points
        val sides = (0..3).map { p[it] to p[(it + 1) % 4] }
        val reach = (sides.maxOf { (a, b) -> hypot(b.x - a.x, b.y - a.y) } * 0.2f).roundToInt()
        // Die Ecken laufen im Uhrzeigersinn, außen liegt deshalb in negativer Richtung der Normalen.
        val outer = sides.map { (a, b) ->
            // Jeder zweite Pixel genügt, weil die Weichzeichnung Kanten auf mehrere Pixel verteilt.
            val support = FloatArray(reach + 3) { if (it < 4 || it % 2 == 1) 0f else g.support(a, b, -it..-it) }
            (6..reach step 2)
                .filter { support[it] >= 0.6f && support[it] >= support[it - 2] && support[it] > support[it + 2] }
                .sortedByDescending { support[it] }
                .fold(mutableListOf<Int>()) { found, o ->
                    if (found.size < MAX_LINES && found.none { abs(it - o) < 5 }) found += o
                    found
                }
        }
        val options = outer.map { listOf(0) + it }
        val result = mutableListOf<Candidate>()
        for (a in options[0]) for (b in options[1]) for (c in options[2]) for (d in options[3]) {
            val offsets = listOf(a, b, c, d)
            if (offsets.all { it == 0 }) continue
            val lines = sides.mapIndexed { i, (from, to) ->
                val length = max(1f, hypot(to.x - from.x, to.y - from.y))
                val ux = (to.x - from.x) / length
                val uy = (to.y - from.y) / length
                floatArrayOf(from.x + uy * offsets[i], from.y - ux * offsets[i], ux, uy)
            }
            val points = (0..3).mapNotNull { intersect(lines[(it + 3) % 4], lines[it]) }
            if (points.size == 4 && points.all { it.x in 0f..g.width - 1f && it.y in 0f..g.height - 1f }) {
                result += Candidate(points, 0.95f)
            }
        }
        return result
    }

    /**
     * Prüft, ob weiter außen noch eine zu schwache Kante liegt: durchgehend neben einer Seite oder
     * lückenhaft neben dreien. Typisch für einen weißen Fotorand auf weißem Tisch: Dann ist womöglich
     * nur das innere Bild gefunden worden.
     */
    private fun hasFaintFrame(p: List<Pt>, g: Gradients, colors: Colors): Boolean {
        val reach = (max(g.width, g.height) * 0.12f).roundToInt()
        val strongest = (0..3).map { i ->
            val a = p[i]
            val b = p[(i + 1) % 4]
            (8..reach step 2).maxOf { offset ->
                val support = g.support(a, b, -offset..-offset, g.threshold * 0.5f)
                // Der Rand eines Schattens neben dem Foto ist kein übersehener Fotorand.
                if (support >= 0.6f && colors.isShadow(a, b, offset)) 0f else support
            }
        }
        return strongest.any { it >= 0.9f } || strongest.count { it >= 0.6f } >= 3
    }

    /** Bildfarben, abfragbar quer zu einer Seite. Positive Abstände liegen innerhalb des Vierecks. */
    private class Colors(bgr: Mat, mat: () -> Mat) {
        val width = bgr.cols()
        val height = bgr.rows()
        private val data = ByteArray(width * height * 3)

        init {
            val smooth = mat()
            Imgproc.GaussianBlur(bgr, smooth, Size(3.0, 3.0), 0.0)
            smooth.get(0, 0, data)
        }

        /** Mittlere Farbe entlang der Normalen, `null` außerhalb des Bildes. */
        fun mean(x: Float, y: Float, nx: Float, ny: Float, offsets: IntProgression): FloatArray? {
            val sum = FloatArray(3)
            var n = 0
            for (offset in offsets) {
                val xi = (x + nx * offset).roundToInt()
                val yi = (y + ny * offset).roundToInt()
                if (xi !in 0 until width || yi !in 0 until height) continue
                for (c in 0..2) sum[c] += (data[(yi * width + xi) * 3 + c].toInt() and 0xFF).toFloat()
                n++
            }
            return if (n == 0) null else FloatArray(3) { sum[it] / n }
        }

        /**
         * Verhältnis zur Farbe des Untergrunds, wenn [color] derselbe Untergrund mit weniger Licht sein kann,
         * sonst `null`. Schatten senkt alle Farbanteile etwa gleich stark.
         */
        fun shade(ground: FloatArray, color: FloatArray): Float? {
            // Der Zuschlag verhindert, dass Rauschen auf dunklem Tisch wie eine Farbänderung wirkt.
            val ratios = FloatArray(3) { (color[it] + 6f) / (ground[it] + 6f) }
            val mean = ratios.average().toFloat()
            return if (mean in 0.3f..1.06f && ratios.max() - ratios.min() < 0.22f * mean) mean else null
        }

        /** Ob der Streifen, der [offset] Pixel vor der Seite beginnt, nur abgedunkelter Untergrund ist. */
        fun isShadow(a: Pt, b: Pt, offset: Int): Boolean {
            val length = max(1f, hypot(b.x - a.x, b.y - a.y))
            val nx = -(b.y - a.y) / length
            val ny = (b.x - a.x) / length
            val inside = (1..19).count { s ->
                val x = a.x + (b.x - a.x) * s / 20f
                val y = a.y + (b.y - a.y) * s / 20f
                val ground = mean(x, y, nx, ny, -offset - 7..-offset - 4)
                val strip = mean(x, y, nx, ny, -offset + 3..min(-offset + 6, -2))
                ground != null && strip != null && (shade(ground, strip) ?: 1f) < SHADED
            }
            return inside >= 11
        }
    }

    /** Fotokante hinter einem Schatten samt dessen Helligkeit. Ohne [line] ist der Befund widersprüchlich. */
    private class ShadowSide(val line: FloatArray?, val shade: Float)

    /**
     * Rückt Seiten nach innen, die auf der Kante eines Schlagschattens liegen. Entlang jeder Seite wird von
     * außen die erste Stelle gesucht, die nicht mehr wie Untergrund oder abgedunkelter Untergrund aussieht.
     */
    private fun trimShadow(found: Scored, colors: Colors, g: Gradients, w: Int, h: Int): Scored {
        val p = found.points
        val sides = (0..3).map { shadowSide(p[it], p[(it + 1) % 4], colors) }.toMutableList()
        // Ein Schatten fällt nie auf gegenüberliegende Seiten. Der hellere Streifen gehört dann zum Motiv.
        for (i in 0..1) {
            val one = sides[i] ?: continue
            val other = sides[i + 2] ?: continue
            if (one.shade < other.shade) sides[i + 2] = null else sides[i] = null
        }
        if (sides.all { it == null }) return found
        val unsure = Scored(p, min(found.confidence, UNSURE), found.area)
        if (sides.any { it != null && it.line == null }) return unsure
        val lines = sides.mapIndexed { i, side -> side?.line ?: lineThrough(p[i], p[(i + 1) % 4]) }
        val points = (0..3).map { intersect(lines[(it + 3) % 4], lines[it]) ?: return unsure }
        val trimmed = score(Candidate(points, 0.95f), g, w, h, 0.005f) ?: return unsure
        return if (trimmed.confidence >= found.confidence - 0.15f) trimmed else unsure
    }

    private fun lineThrough(a: Pt, b: Pt): FloatArray {
        val length = max(1e-3f, hypot(b.x - a.x, b.y - a.y))
        return floatArrayOf(a.x, a.y, (b.x - a.x) / length, (b.y - a.y) / length)
    }

    /** `null`, wenn an dieser Seite kein Schatten liegt. */
    private fun shadowSide(a: Pt, b: Pt, colors: Colors): ShadowSide? {
        val reach = (max(colors.width, colors.height) * 0.06f).roundToInt()
        val length = max(1f, hypot(b.x - a.x, b.y - a.y))
        val nx = -(b.y - a.y) / length
        val ny = (b.x - a.x) / length
        val edge = mutableListOf<Point>()
        val strips = mutableListOf<Float>()
        val shades = mutableListOf<Float>()
        var valid = 0
        for (s in 0 until SAMPLES) {
            val t = 0.04f + 0.92f * s / (SAMPLES - 1)
            val x = a.x + (b.x - a.x) * t
            val y = a.y + (b.y - a.y) * t
            val ground = colors.mean(x, y, nx, ny, -18..-8) ?: continue
            valid++
            shades.clear()
            var darkest = 1f
            var run = 0
            for (offset in -6..reach) {
                val color = colors.mean(x, y, nx, ny, offset..offset) ?: break
                val shade = colors.shade(ground, color)
                // Hinter dem Schatten wird es wieder heller: Auch dort beginnt das Foto.
                if (shade == null || (darkest < SHADED && shade > darkest + 0.07f)) {
                    if (++run < 3) continue
                    val at = offset - 2
                    edge += Point((x + nx * at).toDouble(), (y + ny * at).toDouble())
                    // Die letzten Pixel vor der Fotokante sind schon mit dem Foto vermischt.
                    val strip = shades.dropLast(2).drop(6).sorted()
                    if (at > 2 && strip.isNotEmpty() && strip[strip.size / 2] < HARD_SHADOW) strips += strip[strip.size / 2]
                    break
                }
                run = 0
                shades += shade
                darkest = min(darkest, shade)
            }
        }
        if (valid < SAMPLES / 2 || strips.size < valid * 0.25f) return null
        val shade = strips.sorted()[strips.size / 2]
        if (edge.size < valid * 0.7f) return ShadowSide(null, shade)
        val input = MatOfPoint2f(*edge.toTypedArray())
        val output = MatOfFloat()
        Imgproc.fitLine(input, output, Imgproc.DIST_HUBER, 0.0, 0.01, 0.01)
        val v = output.toArray()
        input.release()
        output.release()
        val near = edge.count { abs((it.x - v[2]) * v[1] - (it.y - v[3]) * v[0]) < 3 }
        if (near < valid * 0.7f) return ShadowSide(null, shade)
        // Gleiche Laufrichtung wie die Seite behalten.
        val sign = if (v[0] * (b.x - a.x) + v[1] * (b.y - a.y) < 0) -1f else 1f
        return ShadowSide(floatArrayOf(v[2], v[3], v[0] * sign, v[1] * sign), shade)
    }

    private fun score(candidate: Candidate, g: Gradients, w: Int, h: Int, reach: Float = 0.012f): Scored? {
        val points = refine(candidate.points, g, reach)
        val deviation = Quad.maxAngleDeviation(points)
        if (deviation > 40f) return null
        val support = (0..3).map { g.support(points[it], points[(it + 1) % 4], -2..2) }
        val worst = support.min()
        var confidence = 0.40f * support.average().toFloat() +
            0.30f * worst +
            0.15f * (1f - deviation / 40f) +
            0.15f * ((candidate.fill - 0.8f) / 0.2f)
        // Eine Seite ohne erkennbare Kante ist geraten, eine Seite auf dem Bildrand abgeschnitten.
        if (worst < 0.5f) confidence *= 0.75f
        if ((0..3).any { onImageBorder(points[it], points[(it + 1) % 4], w, h) }) confidence *= 0.7f
        return Scored(points, confidence, area(points))
    }

    private fun onImageBorder(a: Pt, b: Pt, w: Int, h: Int): Boolean {
        val m = max(w, h) * 0.006f
        return (a.x < m && b.x < m) || (a.y < m && b.y < m) ||
            (a.x > w - 1 - m && b.x > w - 1 - m) || (a.y > h - 1 - m && b.y > h - 1 - m)
    }

    /** Legt durch die stärksten Kantenpunkte jeder Seite eine Gerade und schneidet benachbarte Geraden. */
    private fun refine(points: List<Pt>, g: Gradients, reach: Float): List<Pt> {
        val radius = (max(g.width, g.height) * reach).roundToInt()
        val lines = (0..3).map { fitSide(points[it], points[(it + 1) % 4], g, radius) }
        val refined = (0..3).map { i ->
            val p = intersect(lines[(i + 3) % 4], lines[i])
            if (p != null && hypot(p.x - points[i].x, p.y - points[i].y) <= radius * 2.5f) p else points[i]
        }
        return refined
    }

    /** Gerade als (x, y, Richtung x, Richtung y). */
    private fun fitSide(a: Pt, b: Pt, g: Gradients, radius: Int): FloatArray {
        val length = max(1f, hypot(b.x - a.x, b.y - a.y))
        val ux = (b.x - a.x) / length
        val uy = (b.y - a.y) / length
        val hits = mutableListOf<Point>()
        for (s in 0 until SAMPLES) {
            val t = 0.06f + 0.88f * s / (SAMPLES - 1)
            val x = a.x + (b.x - a.x) * t
            val y = a.y + (b.y - a.y) * t
            var bestWeight = 0f
            var best: Point? = null
            for (offset in -radius..radius) {
                val px = x - uy * offset
                val py = y + ux * offset
                val strength = g.across(px, py, -uy, ux)
                val weight = strength * (1f - 0.6f * abs(offset) / radius)
                if (strength > g.threshold && weight > bestWeight) {
                    bestWeight = weight
                    best = Point(px.toDouble(), py.toDouble())
                }
            }
            best?.let { hits += it }
        }
        if (hits.size < SAMPLES / 2) return floatArrayOf(a.x, a.y, ux, uy)
        val input = MatOfPoint2f(*hits.toTypedArray())
        val line = MatOfFloat()
        Imgproc.fitLine(input, line, Imgproc.DIST_HUBER, 0.0, 0.01, 0.01)
        val v = line.toArray()
        input.release()
        line.release()
        return floatArrayOf(v[2], v[3], v[0], v[1])
    }

    private fun intersect(a: FloatArray, b: FloatArray): Pt? {
        val det = a[2] * b[3] - a[3] * b[2]
        if (abs(det) < 0.2f) return null
        val t = ((b[0] - a[0]) * b[3] - (b[1] - a[1]) * b[2]) / det
        return Pt(a[0] + a[2] * t, a[1] + a[3] * t)
    }

    private fun encloses(outer: List<Pt>, inner: List<Pt>): Boolean {
        val polygon = MatOfPoint2f(*outer.map { Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray())
        val result = inner.all {
            Imgproc.pointPolygonTest(polygon, Point(it.x.toDouble(), it.y.toDouble()), true) >= -4.0
        }
        polygon.release()
        return result
    }
}
