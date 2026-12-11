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

    fun calibrate(corners: List<Point>): Boolean {
        if (corners.size != 4 || corners.any { !it.x.isFinite() || !it.y.isFinite() }) return false
        val destinations = listOf(
            Point(0f, 0f), Point(1f, 0f), Point(1f, 1f), Point(0f, 1f)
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
        h = DoubleArray(9)
        for (i in 0 until 8) h[i] = a[i][8]
        h[8] = 1.0
        return true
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
