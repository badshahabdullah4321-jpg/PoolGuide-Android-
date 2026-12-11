package com.poolguide

/**
 * Perspective calibration helper.
 *
 * Maps screen-normalized points inside a detected four-corner table quadrilateral
 * into a canonical 0..1 table coordinate system. The four corners must be supplied
 * in TL, TR, BR, BL order. Corner detection and validation are deliberately separate:
 * this class never guesses table edges from the felt colour.
 */
class TableCalibration {
    data class Point(val x: Float, val y: Float)

    private var h = DoubleArray(9)
    private var sourceCorners: List<Point> = emptyList()
    private var tableAspectRatio: Float = 2f

    fun calibrate(corners: List<Point>, aspectRatio: Float = 2f): Boolean {
        if (corners.size != 4 || !aspectRatio.isFinite() || aspectRatio !in 1.5f..2.5f || corners.any { !it.x.isFinite() || !it.y.isFinite() }) return false
        val destinations = listOf(
            Point(0f, 0f), Point(aspectRatio, 0f), Point(aspectRatio, 1f), Point(0f, 1f)
        )
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = corners[i].x.toDouble()
            val y = corners[i].y.toDouble()
            val u = destinations[i].x.toDouble()
            val v = destinations[i].y.toDouble()
            val r = i * 2
            a[r][0] = x; a[r][1] = y; a[r][2] = 1.0
            a[r][6] = -u * x; a[r][7] = -u * y; a[r][8] = u
            a[r + 1][3] = x; a[r + 1][4] = y; a[r + 1][5] = 1.0
            a[r + 1][6] = -v * x; a[r + 1][7] = -v * y; a[r + 1][8] = v
        }
        // Gaussian elimination with partial pivoting.
        for (col in 0 until 8) {
            var pivot = col
            for (row in col + 1 until 8) {
                if (kotlin.math.abs(a[row][col]) > kotlin.math.abs(a[pivot][col])) pivot = row
            }
            if (kotlin.math.abs(a[pivot][col]) < 1e-10) return false
            val swap = a[col]; a[col] = a[pivot]; a[pivot] = swap
            val divisor = a[col][col]
            for (j in col..8) a[col][j] /= divisor
            for (row in 0 until 8) {
                if (row == col) continue
                val factor = a[row][col]
                for (j in col..8) a[row][j] -= factor * a[col][j]
            }
        }
        sourceCorners = corners.toList()
        tableAspectRatio = aspectRatio
        h = DoubleArray(9)
        for (i in 0 until 8) h[i] = a[i][8]
        h[8] = 1.0
        return true
    }

    /** Inverse projective mapping from canonical table coordinates back to screen coordinates. */
    fun unmap(tablePoint: Point): Point? {
        if (sourceCorners.size != 4 || !tablePoint.x.isFinite() || !tablePoint.y.isFinite()) return null
        val u = tablePoint.x.coerceIn(0f, tableAspectRatio)
        val v = tablePoint.y.coerceIn(0f, 1f)
        val uFraction = u / tableAspectRatio
        val tl = sourceCorners[0]; val tr = sourceCorners[1]
        val br = sourceCorners[2]; val bl = sourceCorners[3]
        var x = (tl.x * (1f-uFraction) + tr.x*uFraction) * (1f-v) + (bl.x*(1f-uFraction)+br.x*uFraction)*v
        var y = (tl.y * (1f-uFraction) + tr.y*uFraction) * (1f-v) + (bl.y*(1f-uFraction)+br.y*uFraction)*v
        val eps = 0.0001f
        repeat(10) {
            val mapped = map(Point(x,y)) ?: return null
            val ex = mapped.x-u; val ey = mapped.y-v
            if (kotlin.math.abs(ex)+kotlin.math.abs(ey) < 0.00001f) return Point(x,y)
            val mx = map(Point(x+eps,y)) ?: return null
            val my = map(Point(x,y+eps)) ?: return null
            val j00=(mx.x-mapped.x)/eps; val j10=(mx.y-mapped.y)/eps
            val j01=(my.x-mapped.x)/eps; val j11=(my.y-mapped.y)/eps
            val det=j00*j11-j01*j10
            if(kotlin.math.abs(det)<1e-8f)return null
            val dx=(ex*j11-ey*j01)/det
            val dy=(ey*j00-ex*j10)/det
            x-=dx; y-=dy
            if(!x.isFinite()||!y.isFinite())return null
        }
        val check=map(Point(x,y)) ?: return null
        return if(kotlin.math.abs(check.x-u)+kotlin.math.abs(check.y-v)<0.002f) Point(x,y) else null
    }

    fun map(screenPoint: Point): Point? {
        val denominator = h[6] * screenPoint.x + h[7] * screenPoint.y + h[8]
        if (!denominator.isFinite() || kotlin.math.abs(denominator) < 1e-9) return null
        val x = (h[0] * screenPoint.x + h[1] * screenPoint.y + h[2]) / denominator
        val y = (h[3] * screenPoint.x + h[4] * screenPoint.y + h[5]) / denominator
        if (!x.isFinite() || !y.isFinite()) return null
        return Point(x.toFloat(), y.toFloat())
    }
}
