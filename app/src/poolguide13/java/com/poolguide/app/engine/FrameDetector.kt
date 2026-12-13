package com.poolguide.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class FrameDetectionResult(val tableCorners: List<PointF>?, val balls: List<DetectedBall>)

class FrameDetector {

    private data class PixelSample(val x: Float, val y: Float, val r: Int, val g: Int, val b: Int)

    private data class BallCluster(
        var sumX: Float, var sumY: Float, var count: Int,
        var minX: Float, var maxX: Float, var minY: Float, var maxY: Float,
        var whiteCount: Int, var highSatCount: Int, var brightCount: Int
    )

    fun detect(bitmap: Bitmap): FrameDetectionResult {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 64 || height < 64) return FrameDetectionResult(null, emptyList())

        val stride = max(4, min(width, height) / 90)
        val feltSamples = ArrayList<PixelSample>(1024)
        val nonFeltSamples = ArrayList<PixelSample>(512)

        for (y in 0 until height step stride) {
            for (x in 0 until width step stride) {
                val color = bitmap.getPixel(x, y)
                val r = Color.red(color)
                val g = Color.green(color)
                val b = Color.blue(color)
                val p = PixelSample(x.toFloat(), y.toFloat(), r, g, b)
                if (isFeltPixel(r, g, b)) feltSamples.add(p) else nonFeltSamples.add(p)
            }
        }

        if (feltSamples.size < 40) return FrameDetectionResult(null, emptyList())
        val corners = extractTableCorners(feltSamples, width.toFloat(), height.toFloat())
            ?: return FrameDetectionResult(null, emptyList())
        val balls = extractBalls(nonFeltSamples, corners, stride.toFloat())
        return FrameDetectionResult(corners, balls)
    }

    private fun isFeltPixel(r: Int, g: Int, b: Int): Boolean {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val sat = maxC - minC
        val green = g > r + 14 && g > b + 6 && g in 45..225 && sat >= 18
        val blue = b > r + 18 && b >= g - 12 && b in 50..225 && sat >= 20
        return green || blue
    }

    private fun extractTableCorners(samples: List<PixelSample>, frameW: Float, frameH: Float): List<PointF>? {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in samples) {
            minX = min(minX, p.x); maxX = max(maxX, p.x)
            minY = min(minY, p.y); maxY = max(maxY, p.y)
        }
        val boxW = maxX - minX
        val boxH = maxY - minY
        if (boxW < frameW * 0.25f || boxH < frameH * 0.20f) return null
        val padX = boxW * 0.015f
        val padY = boxH * 0.015f
        val left = (minX + padX).coerceIn(0f, frameW - 1f)
        val right = (maxX - padX).coerceIn(left + 1f, frameW - 1f)
        val top = (minY + padY).coerceIn(0f, frameH - 1f)
        val bottom = (maxY - padY).coerceIn(top + 1f, frameH - 1f)
        return listOf(PointF(left, top), PointF(right, top), PointF(right, bottom), PointF(left, bottom))
    }

    private fun extractBalls(
        nonFeltSamples: List<PixelSample>, tableCorners: List<PointF>, stride: Float
    ): List<DetectedBall> {
        val minX = tableCorners.minOf { it.x }
        val maxX = tableCorners.maxOf { it.x }
        val minY = tableCorners.minOf { it.y }
        val maxY = tableCorners.maxOf { it.y }
        val tableW = max(1f, maxX - minX)
        val ballApproxRadius = max(stride * 1.4f, tableW * 0.018f)
        val mergeDist = ballApproxRadius * 2.1f
        val clusters = ArrayList<BallCluster>()

        for (p in nonFeltSamples) {
            if (p.x !in minX..maxX || p.y !in minY..maxY || !isInsideQuad(p.x, p.y, tableCorners)) continue
            val maxC = max(p.r, max(p.g, p.b))
            val minC = min(p.r, min(p.g, p.b))
            val sat = maxC - minC
            val lum = (p.r + p.g + p.b) / 3
            val isWhite = p.r > 195 && p.g > 195 && p.b > 195 && sat < 35
            val isColorful = sat > 55 && lum > 45
            val isBright = lum > 165
            if (!isWhite && !isColorful && !isBright) continue

            var matched: BallCluster? = null
            for (c in clusters) {
                if (hypot(p.x - c.sumX / c.count, p.y - c.sumY / c.count) <= mergeDist) {
                    matched = c
                    break
                }
            }
            if (matched != null) {
                matched.sumX += p.x; matched.sumY += p.y; matched.count++
                matched.minX = min(matched.minX, p.x); matched.maxX = max(matched.maxX, p.x)
                matched.minY = min(matched.minY, p.y); matched.maxY = max(matched.maxY, p.y)
                if (isWhite) matched.whiteCount++
                if (isColorful) matched.highSatCount++
                if (isBright) matched.brightCount++
            } else {
                clusters.add(BallCluster(
                    p.x, p.y, 1, p.x, p.x, p.y, p.y,
                    if (isWhite) 1 else 0, if (isColorful) 1 else 0, if (isBright) 1 else 0
                ))
            }
        }

        val result = ArrayList<DetectedBall>()
        var nextId = 1
        for (c in clusters) {
            val spanX = c.maxX - c.minX
            val spanY = c.maxY - c.minY
            if (c.count < 2 || max(spanX, spanY) > ballApproxRadius * 4.5f) continue
            val cx = c.sumX / c.count
            val cy = c.sumY / c.count
            val radius = max(ballApproxRadius * 0.85f, max(spanX, spanY) * 0.5f + stride * 0.5f)
            val type = when {
                c.whiteCount.toFloat() / c.count >= 0.65f -> BallType.CUE
                c.whiteCount > 0 && c.highSatCount > 0 -> BallType.STRIPED
                else -> BallType.SOLID
            }
            val norm = screenToNormalizedTable(cx, cy, tableCorners)
            result.add(DetectedBall(nextId++, type, PointF(cx, cy), radius, norm.x.coerceIn(0f, 1f), norm.y.coerceIn(0f, 1f)))
        }
        return result
    }

    private fun isInsideQuad(px: Float, py: Float, quad: List<PointF>): Boolean {
        if (quad.size != 4) return false
        var crossSign = 0
        for (i in 0 until 4) {
            val a = quad[i]
            val b = quad[(i + 1) % 4]
            val cross = (b.x - a.x) * (py - a.y) - (b.y - a.y) * (px - a.x)
            if (abs(cross) > 1e-3f) {
                val sign = if (cross > 0f) 1 else -1
                if (crossSign == 0) crossSign = sign else if (crossSign != sign) return false
            }
        }
        return true
    }

    fun screenToNormalizedTable(sx: Float, sy: Float, quad: List<PointF>): PointF {
        require(quad.size == 4) { "Expected four ordered table corners" }
        var u = 0.5f
        var v = 0.5f
        val tl = quad[0]; val tr = quad[1]; val br = quad[2]; val bl = quad[3]
        repeat(4) {
            val x = (1 - v) * ((1 - u) * tl.x + u * tr.x) + v * ((1 - u) * bl.x + u * br.x)
            val y = (1 - v) * ((1 - u) * tl.y + u * tr.y) + v * ((1 - u) * bl.y + u * br.y)
            val errX = sx - x
            val errY = sy - y
            val dux = (1 - v) * (tr.x - tl.x) + v * (br.x - bl.x)
            val duy = (1 - v) * (tr.y - tl.y) + v * (br.y - bl.y)
            val dvx = (1 - u) * (bl.x - tl.x) + u * (br.x - tr.x)
            val dvy = (1 - u) * (bl.y - tl.y) + u * (br.y - tr.y)
            val det = dux * dvy - duy * dvx
            if (abs(det) < 1e-4f) return@repeat
            val du = (errX * dvy - errY * dvx) / det
            val dv = (dux * errY - duy * errX) / det
            u = (u + du).coerceIn(0f, 1f)
            v = (v + dv).coerceIn(0f, 1f)
            if (sqrt(du * du + dv * dv) < 1e-4f) return@repeat
        }
        return PointF(u, v)
    }
}
