package com.poolguide.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import com.poolguide.app.model.BallKind
import com.poolguide.app.model.DetectedBall
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class FrameDetector {
    data class Detection(val quad: PoolVisionAndTrajectoryEngine.Quad?, val balls: List<DetectedBall>)
    private data class Sample(val x: Int, val y: Int, val color: Int)

    private var previousBalls: List<DetectedBall> = emptyList()

    fun detect(bitmap: Bitmap): Detection {
        val width = bitmap.width
        val height = bitmap.height
        val stride = max(3, min(width, height) / 120)
        var minX = width
        var minY = height
        var maxX = 0
        var maxY = 0
        val feltPoints = ArrayList<PointF>()
        val sampled = ArrayList<Sample>()

        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val color = bitmap.getPixel(x, y)
                if (isFelt(color)) {
                    minX = min(minX, x)
                    minY = min(minY, y)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                    feltPoints.add(PointF(x.toFloat(), y.toFloat()))
                }
                sampled.add(Sample(x, y, color))
                x += stride
            }
            y += stride
        }

        if (feltPoints.size < 80 || maxX - minX < width * .25f || maxY - minY < height * .18f) {
            previousBalls = emptyList()
            return Detection(null, emptyList())
        }

        // Diagonal extrema approximate the four felt corners for rotated/perspective tables.
        val tl = feltPoints.minByOrNull { it.x + it.y } ?: PointF(minX.toFloat(), minY.toFloat())
        val tr = feltPoints.maxByOrNull { it.x - it.y } ?: PointF(maxX.toFloat(), minY.toFloat())
        val br = feltPoints.maxByOrNull { it.x + it.y } ?: PointF(maxX.toFloat(), maxY.toFloat())
        val bl = feltPoints.minByOrNull { it.x - it.y } ?: PointF(minX.toFloat(), maxY.toFloat())
        val quad = PoolVisionAndTrajectoryEngine.Quad(tl, tr, br, bl)

        val gridWidth = (width + stride - 1) / stride
        val gridHeight = (height + stride - 1) / stride
        val active = BooleanArray(gridWidth * gridHeight)
        val colors = IntArray(gridWidth * gridHeight)
        for (sample in sampled) {
            if (sample.x < minX || sample.x > maxX || sample.y < minY || sample.y > maxY) continue
            if (isBallPixel(sample.color)) {
                val gx = sample.x / stride
                val gy = sample.y / stride
                val index = gy * gridWidth + gx
                active[index] = true
                colors[index] = sample.color
            }
        }

        val visited = BooleanArray(active.size)
        val components = ArrayList<List<Int>>()
        for (index in active.indices) {
            if (!active[index] || visited[index]) continue
            val queue = IntArray(active.size)
            var head = 0
            var tail = 0
            queue[tail++] = index
            visited[index] = true
            val component = ArrayList<Int>()
            while (head < tail) {
                val current = queue[head++]
                component.add(current)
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
            if (component.size in 3..180) components.add(component)
        }

        val candidates = components.mapNotNull { component ->
            val xs = component.map { (it % gridWidth) * stride }
            val ys = component.map { (it / gridWidth) * stride }
            val left = xs.minOrNull() ?: return@mapNotNull null
            val right = xs.maxOrNull() ?: return@mapNotNull null
            val top = ys.minOrNull() ?: return@mapNotNull null
            val bottom = ys.maxOrNull() ?: return@mapNotNull null
            val boxW = (right - left + stride).toFloat()
            val boxH = (bottom - top + stride).toFloat()
            val ratio = boxW / boxH
            val diameter = (boxW + boxH) * .5f
            // Reject elongated rails, cue-stick fragments, HUD bars and tiny noise.
            if (ratio !in .68f..1.46f || diameter !in 9f..52f) return@mapNotNull null
            val cx = (left + right) * .5f
            val cy = (top + bottom) * .5f
            val normalized = screenToNormalizedTable(PointF(cx, cy), quad) ?: return@mapNotNull null
            if (normalized.x !in .025f.. .975f || normalized.y !in .035f.. .965f) return@mapNotNull null

            val componentColors = component.map { colors[it] }
            val whiteRatio = componentColors.count { isWhite(it) }.toFloat() / componentColors.size
            val saturatedRatio = componentColors.count { saturation(it) > .34f }.toFloat() / componentColors.size
            val kind = when {
                whiteRatio >= .68f && saturatedRatio < .14f -> BallKind.CUE
                whiteRatio >= .16f && saturatedRatio >= .12f -> BallKind.STRIPED
                else -> BallKind.SOLID
            }
            val fill = (component.size.toFloat() / ((boxW / stride) * (boxH / stride)).coerceAtLeast(1f))
                .coerceIn(.18f, 1f)
            DetectedBall(PointF(cx, cy), (diameter * .5f).coerceIn(5f, 22f), kind, fill)
        }.sortedByDescending { it.confidence }.take(16)

        val smoothed = candidates.map { current ->
            val prior = previousBalls.minByOrNull { old ->
                if (old.kind != current.kind) Float.MAX_VALUE
                else hypot(old.center.x - current.center.x, old.center.y - current.center.y)
            }
            if (prior != null && prior.kind == current.kind &&
                hypot(prior.center.x - current.center.x, prior.center.y - current.center.y) < current.radius * 2.2f
            ) {
                val blended = PointF(
                    prior.center.x * .35f + current.center.x * .65f,
                    prior.center.y * .35f + current.center.y * .65f
                )
                val table = screenToNormalizedTable(blended, quad)
                if (table != null && table.x in .02f.. .98f && table.y in .03f.. .97f)
                    current.copy(center = blended)
                else current
            } else current
        }
        previousBalls = smoothed
        return Detection(quad, smoothed)
    }

    fun screenToNormalizedTable(screen: PointF, q: PoolVisionAndTrajectoryEngine.Quad): PointF? {
        var u = .5f
        var v = .5f
        repeat(14) {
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
            val stepU = (ex * by - ey * bx) / determinant
            val stepV = (ey * ax - ex * ay) / determinant
            u = (u + stepU).coerceIn(-.1f, 1.1f)
            v = (v + stepV).coerceIn(-.1f, 1.1f)
        }
        return if (u in 0f..1f && v in 0f..1f) PointF(u, v) else null
    }

    private fun bilinear(u: Float, v: Float, q: PoolVisionAndTrajectoryEngine.Quad): PointF {
        val top = PointF(q.tl.x + (q.tr.x - q.tl.x) * u, q.tl.y + (q.tr.y - q.tl.y) * u)
        val bottom = PointF(q.bl.x + (q.br.x - q.bl.x) * u, q.bl.y + (q.br.y - q.bl.y) * u)
        return PointF(top.x + (bottom.x - top.x) * v, top.y + (bottom.y - top.y) * v)
    }

    private fun isFelt(color: Int): Boolean {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        return (g > r * 1.10f && g > b * .88f && g > 42) ||
            (b > r * 1.10f && b > g * .88f && b > 45)
    }

    private fun isBallPixel(color: Int): Boolean {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        val high = max(r, max(g, b))
        val low = min(r, min(g, b))
        return high > 150 && (low > 175 || high - low > 42)
    }

    private fun isWhite(color: Int): Boolean {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        return r > 190 && g > 190 && b > 190 && saturation(color) < .22f
    }

    private fun saturation(color: Int): Float {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        val high = max(r, max(g, b))
        val low = min(r, min(g, b))
        return if (high <= 0f) 0f else (high - low) / high
    }

    private fun hypot(x: Float, y: Float): Float = sqrt(x * x + y * y)
}
