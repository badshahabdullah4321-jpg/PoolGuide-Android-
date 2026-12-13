package com.poolguide.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.os.SystemClock
import com.poolguide.app.model.BallKind
import com.poolguide.app.model.DetectedBall
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Frame-local ball proposals with temporal cue-ball identity lock.
 *
 * The detector deliberately separates white-core proposals from general coloured
 * components: a striped ball must not steal the cue identity simply because its
 * white band is bright. Partial proposals are retained only for a short grace
 * interval and are always marked with decayed confidence.
 */
class FrameDetector {
    data class Detection(val quad: PoolVisionAndTrajectoryEngine.Quad?, val balls: List<DetectedBall>)
    private data class Sample(val x: Int, val y: Int, val color: Int)

    private var previousBalls: List<DetectedBall> = emptyList()
    private var previousAtMs: Long = 0L
    private var previousCue: DetectedBall? = null
    private var previousCueAtMs: Long = 0L

    fun detect(bitmap: Bitmap, nowMs: Long = SystemClock.elapsedRealtime()): Detection {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 160 || height < 90) return holdPrevious(null, nowMs)

        // Work at a stable sampling scale; all candidate centres remain in screen pixels.
        val stride = max(2, min(width, height) / 360)
        val feltPoints = ArrayList<PointF>()
        val sampled = ArrayList<Sample>()
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val color = bitmap.getPixel(x, y)
                if (isFelt(color)) feltPoints.add(PointF(x.toFloat(), y.toFloat()))
                sampled.add(Sample(x, y, color))
                x += stride
            }
            y += stride
        }

        val quad = fitFeltQuad(feltPoints, width, height)
        if (quad == null) return holdPrevious(null, nowMs)

        val tableWidth = (distance(quad.tl, quad.tr) + distance(quad.bl, quad.br)) * .5f
        val expectedRadius = (tableWidth * .0125f).coerceIn(7f, 26f)
        val gridWidth = (width + stride - 1) / stride
        val gridHeight = (height + stride - 1) / stride
        val active = BooleanArray(gridWidth * gridHeight)
        val colors = IntArray(gridWidth * gridHeight)
        for (sample in sampled) {
            if (isBallPixel(sample.color) && insideQuad(PointF(sample.x.toFloat(), sample.y.toFloat()), quad)) {
                val gx = sample.x / stride
                val gy = sample.y / stride
                val index = gy * gridWidth + gx
                active[index] = true
                colors[index] = sample.color
            }
        }

        val visited = BooleanArray(active.size)
        val queue = IntArray(active.size)
        val proposals = ArrayList<DetectedBall>()
        for (index in active.indices) {
            if (!active[index] || visited[index]) continue
            var head = 0
            var tail = 0
            queue[tail++] = index
            visited[index] = true
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var count = 0
            var white = 0
            var saturated = 0
            while (head < tail) {
                val current = queue[head++]
                val px = (current % gridWidth) * stride
                val py = (current / gridWidth) * stride
                minX = min(minX, px.toFloat()); maxX = max(maxX, px.toFloat())
                minY = min(minY, py.toFloat()); maxY = max(maxY, py.toFloat())
                val c = colors[current]
                count++
                if (isWhite(c)) white++
                if (saturation(c) > .34f) saturated++
                val gx = current % gridWidth
                val gy = current / gridWidth
                for (oy in -1..1) for (ox in -1..1) {
                    if (ox == 0 && oy == 0) continue
                    val nx = gx + ox
                    val ny = gy + oy
                    if (nx !in 0 until gridWidth || ny !in 0 until gridHeight) continue
                    val next = ny * gridWidth + nx
                    if (active[next] && !visited[next]) {
                        visited[next] = true
                        queue[tail++] = next
                    }
                }
            }
            if (count < 3 || count > 260) continue
            val boxW = max(stride.toFloat(), maxX - minX + stride)
            val boxH = max(stride.toFloat(), maxY - minY + stride)
            val aspect = boxW / boxH
            val diameter = (boxW + boxH) * .5f
            // Permit moderately clipped circles; reject cue shafts and HUD strips.
            if (aspect !in .70f..1.40f || diameter !in expectedRadius * 1.10f..expectedRadius * 3.35f) continue
            val center = PointF((minX + maxX) * .5f, (minY + maxY) * .5f)
            if (!insideQuad(center, quad)) continue
            val whiteRatio = white.toFloat() / count
            val saturatedRatio = saturated.toFloat() / count
            val fill = (count.toFloat() / ((boxW / stride) * (boxH / stride)).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val roundness = 1f - abs(1f - aspect).coerceAtMost(1f)
            val kind = when {
                whiteRatio >= .42f && saturatedRatio < .24f -> BallKind.CUE
                whiteRatio >= .14f && saturatedRatio >= .10f -> BallKind.STRIPED
                else -> BallKind.SOLID
            }
            var confidence = (.30f * fill + .28f * roundness + .42f * if (kind == BallKind.CUE) whiteRatio else saturatedRatio)
                .coerceIn(.12f, .98f)
            if (kind == BallKind.CUE) {
                val prior = previousCue
                if (prior != null && nowMs - previousCueAtMs <= 600L) {
                    val d = distance(prior.center, center)
                    if (d <= expectedRadius * 3.0f) confidence = (confidence + .28f * (1f - d / (expectedRadius * 3f))).coerceAtMost(.99f)
                }
                // A white core is required; a white stripe on a saturated ball is not enough.
                if (whiteRatio < .42f || saturatedRatio >= .24f) confidence *= .45f
            }
            proposals.add(DetectedBall(center, (diameter * .5f).coerceIn(expectedRadius * .55f, expectedRadius * 1.8f), kind, confidence))
        }

        // If a white component was merged with a cue/UI line, preserve a nearby prior
        // cue candidate rather than switching identity to a striped ball.
        val cueProposals = proposals.filter { it.kind == BallKind.CUE && it.confidence >= .30f }
        val fallbackCue = findCueFallback(bitmap, quad, expectedRadius, stride, nowMs)
        val lockedCue = chooseCue(cueProposals + listOfNotNull(fallbackCue), expectedRadius, tableWidth, nowMs)
        val nonCue = proposals.filter { it.kind != BallKind.CUE }
        val current = (nonCue + listOfNotNull(lockedCue)).sortedByDescending { it.confidence }.take(16)
        return smoothAndHold(quad, current, nowMs)
    }

    /**
     * Second-pass cue-ball lock: scans only plausible table pixels and scores a
     * bright circular core plus a closed outer boundary. This recovers a clipped
     * white ball when its connected component was joined to the cue shaft/UI.
     */
    private fun findCueFallback(
        bitmap: Bitmap,
        quad: PoolVisionAndTrajectoryEngine.Quad,
        radius: Float,
        stride: Int,
        nowMs: Long
    ): DetectedBall? {
        val minX = listOf(quad.tl.x, quad.bl.x).minOrNull()!!.toInt().coerceAtLeast(0)
        val maxX = listOf(quad.tr.x, quad.br.x).maxOrNull()!!.toInt().coerceAtMost(bitmap.width - 1)
        val minY = listOf(quad.tl.y, quad.tr.y).minOrNull()!!.toInt().coerceAtLeast(0)
        val maxY = listOf(quad.bl.y, quad.br.y).maxOrNull()!!.toInt().coerceAtMost(bitmap.height - 1)
        val step = max(stride * 3, (radius * .62f).toInt()).coerceAtLeast(5)
        val coreOffsets = ArrayList<Pair<Float, Float>>()
        val innerOffsets = ArrayList<Pair<Float, Float>>()
        val outerOffsets = ArrayList<Pair<Float, Float>>()
        for (i in 0 until 8) {
            val a = 2.0 * Math.PI * i / 8.0
            coreOffsets.add(kotlin.math.cos(a).toFloat() * radius * .32f to kotlin.math.sin(a).toFloat() * radius * .32f)
        }
        for (i in 0 until 12) {
            val a = 2.0 * Math.PI * i / 12.0
            innerOffsets.add(kotlin.math.cos(a).toFloat() * radius * .76f to kotlin.math.sin(a).toFloat() * radius * .76f)
            outerOffsets.add(kotlin.math.cos(a).toFloat() * radius * 1.22f to kotlin.math.sin(a).toFloat() * radius * 1.22f)
        }
        var best: DetectedBall? = null
        var bestScore = .60f
        // Search all the way to the inner-rail edge. A cue ball may be clipped
        // by the rail; requiring a full radius of inset silently discarded it.
        var y = minY
        while (y <= maxY) {
            var x = minX
            while (x <= maxX) {
                if (isWhite(bitmap.getPixel(x, y))) {
                    var coreWhite = 0
                    var innerWhite = 0
                    var outerBoundary = 0
                    for ((ox, oy) in coreOffsets) {
                        val sx = (x + ox).toInt().coerceIn(0, bitmap.width - 1)
                        val sy = (y + oy).toInt().coerceIn(0, bitmap.height - 1)
                        if (isWhite(bitmap.getPixel(sx, sy))) coreWhite++
                    }
                    if (coreWhite >= 5) {
                        for ((ox, oy) in innerOffsets) {
                            val sx = (x + ox).toInt().coerceIn(0, bitmap.width - 1)
                            val sy = (y + oy).toInt().coerceIn(0, bitmap.height - 1)
                            if (isWhite(bitmap.getPixel(sx, sy))) innerWhite++
                        }
                        for ((ox, oy) in outerOffsets) {
                            val sx = (x + ox).toInt().coerceIn(0, bitmap.width - 1)
                            val sy = (y + oy).toInt().coerceIn(0, bitmap.height - 1)
                            // Ignore samples outside the image/table footprint: a
                            // clipped circle cannot provide a complete outer ring.
                            if (sx in minX..maxX && sy in minY..maxY &&
                                !isWhite(bitmap.getPixel(sx, sy))) outerBoundary++
                        }
                        val score = .42f * (coreWhite / 8f) + .36f * (innerWhite / 12f) + .22f * (outerBoundary / 12f)
                        val prior = previousCue
                        val priorBoost = if (prior != null && nowMs - previousCueAtMs <= 500L) {
                            val d = distance(prior.center, PointF(x.toFloat(), y.toFloat()))
                            val maxJump = radius * 3.6f
                            if (d <= maxJump) .12f * (1f - d / maxJump) else 0f
                        } else 0f
                        val adjusted = score + priorBoost
                        if (adjusted > bestScore && insideQuad(PointF(x.toFloat(), y.toFloat()), quad)) {
                            bestScore = adjusted
                            best = DetectedBall(PointF(x.toFloat(), y.toFloat()), radius, BallKind.CUE, adjusted.coerceAtMost(.96f))
                        }
                    }
                }
                x += step
            }
            y += step
        }
        return best
    }

    private fun chooseCue(candidates: List<DetectedBall>, radius: Float, tableWidth: Float, nowMs: Long): DetectedBall? {
        val prior = previousCue
        val maxJump = (tableWidth * .04f).coerceAtMost(radius * 2.0f).coerceAtLeast(radius * 1.5f)
        val best = candidates.maxByOrNull { candidate ->
            var score = candidate.confidence
            if (prior != null && nowMs - previousCueAtMs <= 500L) {
                val d = distance(prior.center, candidate.center)
                score += if (d <= maxJump) .42f * (1f - d / maxJump) else -1.0f
            }
            score
        }
        if (best != null && (prior == null || nowMs - previousCueAtMs > 500L ||
                distance(prior.center, best.center) <= maxJump)) {
            previousCue = best
            previousCueAtMs = nowMs
            return best
        }
        if (prior != null && nowMs - previousCueAtMs <= 500L) {
            val age = nowMs - previousCueAtMs
            return prior.copy(confidence = (prior.confidence * (1f - age / 1000f)).coerceAtLeast(.20f))
        }
        return null
    }

    private fun smoothAndHold(
        quad: PoolVisionAndTrajectoryEngine.Quad,
        current: List<DetectedBall>,
        nowMs: Long
    ): Detection {
        if (current.isEmpty()) return holdPrevious(quad, nowMs)
        val used = HashSet<Int>()
        val smoothed = ArrayList<DetectedBall>()
        for (ball in current) {
            val matchIndex = previousBalls.indices
                .filter { it !in used && previousBalls[it].kind == ball.kind }
                .minByOrNull { distance(previousBalls[it].center, ball.center) }
            if (matchIndex != null) {
                val prior = previousBalls[matchIndex]
                val maxJump = max(ball.radius * 3.2f, 18f)
                if (distance(prior.center, ball.center) <= maxJump) {
                    used.add(matchIndex)
                    val alpha = if (ball.kind == BallKind.CUE) .28f else .42f
                    smoothed.add(ball.copy(center = PointF(
                        prior.center.x + (ball.center.x - prior.center.x) * alpha,
                        prior.center.y + (ball.center.y - prior.center.y) * alpha
                    )))
                } else smoothed.add(ball)
            } else smoothed.add(ball)
        }
        if (nowMs - previousAtMs <= 550L) {
            previousBalls.indices.filter { it !in used }.forEach { i ->
                val old = previousBalls[i]
                if (old.kind == BallKind.CUE && nowMs - previousCueAtMs <= 550L) return@forEach
                smoothed.add(old.copy(confidence = old.confidence * .78f))
            }
        }
        previousBalls = smoothed.sortedByDescending { it.confidence }.take(16)
        previousAtMs = nowMs
        return Detection(quad, previousBalls)
    }

    private fun holdPrevious(quad: PoolVisionAndTrajectoryEngine.Quad?, nowMs: Long): Detection {
        val held = if (nowMs - previousAtMs <= 550L) previousBalls.map {
            it.copy(confidence = (it.confidence * .82f).coerceAtLeast(.15f))
        } else emptyList()
        if (held.isEmpty() && nowMs - previousCueAtMs > 500L) previousCue = null
        return Detection(quad, held)
    }

    private fun fitFeltQuad(points: List<PointF>, width: Int, height: Int): PoolVisionAndTrajectoryEngine.Quad? {
        if (points.size < 100) return null
        fun percentile(key: (PointF) -> Float, p: Float): PointF {
            val sorted = points.sortedBy(key)
            return sorted[(sorted.lastIndex * p).toInt().coerceIn(0, sorted.lastIndex)]
        }
        // Quantiles suppress isolated green HUD pixels and single-frame sparkle noise.
        val tl = percentile({ it.x + it.y }, .012f)
        val tr = percentile({ it.x - it.y }, .988f)
        val br = percentile({ it.x + it.y }, .988f)
        val bl = percentile({ it.x - it.y }, .012f)
        val q = PoolVisionAndTrajectoryEngine.Quad(tl, tr, br, bl)
        val top = distance(tl, tr)
        val bottom = distance(bl, br)
        val left = distance(tl, bl)
        val right = distance(tr, br)
        val ratio = ((top + bottom) * .5f) / ((left + right) * .5f).coerceAtLeast(1f)
        val area = abs((tl.x * tr.y + tr.x * br.y + br.x * bl.y + bl.x * tl.y) -
            (tl.y * tr.x + tr.y * br.x + br.y * bl.x + bl.y * tl.x)) * .5f
        if (ratio !in 1.30f..2.65f || area < width * height * .12f || area > width * height * .92f) return null
        if (listOf(tl, tr, br, bl).any { it.x !in 0f..width.toFloat() || it.y !in 0f..height.toFloat() }) return null
        return insetQuad(q, .04f, .06f)
    }

    /** Inset the detected felt footprint so every subsequent ball scan stays inside the inner rails. */
    private fun insetQuad(q: PoolVisionAndTrajectoryEngine.Quad, marginX: Float, marginY: Float): PoolVisionAndTrajectoryEngine.Quad {
        fun point(u: Float, v: Float): PointF {
            val top = PointF(q.tl.x + (q.tr.x - q.tl.x) * u, q.tl.y + (q.tr.y - q.tl.y) * u)
            val bottom = PointF(q.bl.x + (q.br.x - q.bl.x) * u, q.bl.y + (q.br.y - q.bl.y) * u)
            return PointF(top.x + (bottom.x - top.x) * v, top.y + (bottom.y - top.y) * v)
        }
        return PoolVisionAndTrajectoryEngine.Quad(
            point(marginX, marginY), point(1f - marginX, marginY),
            point(1f - marginX, 1f - marginY), point(marginX, 1f - marginY)
        )
    }

    fun screenToNormalizedTable(screen: PointF, q: PoolVisionAndTrajectoryEngine.Quad): PointF? {
        var u = .5f
        var v = .5f
        repeat(12) {
            val p = bilinear(u, v, q)
            val du = bilinear(u + .001f, v, q)
            val dv = bilinear(u, v + .001f, q)
            val ex = screen.x - p.x
            val ey = screen.y - p.y
            val ax = (du.x - p.x) / .001f
            val ay = (du.y - p.y) / .001f
            val bx = (dv.x - p.x) / .001f
            val by = (dv.y - p.y) / .001f
            val determinant = ax * by - ay * bx
            if (abs(determinant) < .0001f) return null
            u = (u + (ex * by - ey * bx) / determinant).coerceIn(-.1f, 1.1f)
            v = (v + (ey * ax - ex * bx) / determinant).coerceIn(-.1f, 1.1f)
        }
        return if (u in 0f..1f && v in 0f..1f) PointF(u, v) else null
    }

    private fun bilinear(u: Float, v: Float, q: PoolVisionAndTrajectoryEngine.Quad): PointF {
        val top = PointF(q.tl.x + (q.tr.x - q.tl.x) * u, q.tl.y + (q.tr.y - q.tl.y) * u)
        val bottom = PointF(q.bl.x + (q.br.x - q.bl.x) * u, q.bl.y + (q.br.y - q.bl.y) * u)
        return PointF(top.x + (bottom.x - top.x) * v, top.y + (bottom.y - top.y) * v)
    }

    private fun insideQuad(p: PointF, q: PoolVisionAndTrajectoryEngine.Quad): Boolean {
        val n = screenToNormalizedTable(p, q) ?: return false
        return n.x in .01f.. .99f && n.y in .01f.. .99f
    }

    private fun isFelt(color: Int): Boolean {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        val maxC = max(r, max(g, b)); val minC = min(r, min(g, b))
        return g > 38 && ((g > r * 1.08f && g > b * .82f) || (b > r * 1.10f && b > g * .82f)) &&
            maxC - minC > 16
    }
    private fun isBallPixel(color: Int): Boolean {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        val high = max(r, max(g, b)); val low = min(r, min(g, b))
        return high > 142 && (low > 164 || high - low > 38)
    }
    private fun isWhite(color: Int): Boolean {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        val high = max(r, max(g, b)); val low = min(r, min(g, b))
        return r > 178 && g > 178 && b > 178 && high - low < 30
    }
    private fun saturation(color: Int): Float {
        val r = Color.red(color) / 255f; val g = Color.green(color) / 255f; val b = Color.blue(color) / 255f
        val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
        return if (hi <= 0f) 0f else (hi - lo) / hi
    }
    private fun distance(a: PointF, b: PointF): Float = sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y))
}