package com.poolguide.app.vision

import android.graphics.PointF
import com.poolguide.app.model.PocketAnchor
import com.poolguide.app.model.TableDetectionResult
import com.poolguide.app.model.TableState
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import java.util.ArrayDeque
import kotlin.math.*

/**
 * 100% Color-Agnostic Table & 6-Pocket Geometry Detector.
 * Works identically on green, blue, red, purple, dark, or custom table skins
 * because it relies on luminance-gradient cushion rails, interior felt homogeneity
 * relative to rail borders, and 6-pocket topological geometry.
 */
class TableGeometryDetector {

    private val historyWindow = ArrayDeque<Boolean>(7)
    private var lastConfirmedCorners: List<PointF>? = null

    fun detect(rgbaFrame: Mat, scaleToScreenX: Float, scaleToScreenY: Float): TableDetectionResult {
        val w = rgbaFrame.cols()
        val h = rgbaFrame.rows()

        // 1. Convert to grayscale + CLAHE so dark/bright/blue/green/red felts have clear rail edges
        val gray = Mat()
        Imgproc.cvtColor(rgbaFrame, gray, Imgproc.COLOR_RGBA2GRAY)
        val clahe = Imgproc.createCLAHE(2.2, Size(8.0, 8.0))
        val normGray = Mat()
        clahe.apply(gray, normGray)

        val blurred = Mat()
        Imgproc.GaussianBlur(normGray, blurred, Size(5.0, 5.0), 1.2)

        // 2. Gradient edges + Probabilistic Hough Line Segments (piecewise across pocket gaps)
        val edges = Mat()
        Imgproc.Canny(blurred, edges, 45.0, 130.0)

        val lines = Mat()
        val minLineLen = min(w, h) * 0.14
        Imgproc.HoughLinesP(edges, lines, 1.0, Math.PI / 180.0, 60, minLineLen, 28.0)

        val horizontalSegs = mutableListOf<DoubleArray>()
        val verticalSegs = mutableListOf<DoubleArray>()

        for (i in 0 until lines.rows()) {
            val l = lines.get(i, 0) ?: continue
            val dx = l[2] - l[0]
            val dy = l[3] - l[1]
            val len = hypot(dx, dy)
            if (len < minLineLen) continue
            val angleDeg = abs(Math.toDegrees(atan2(dy, dx)))
            when {
                angleDeg < 8.0 || angleDeg > 172.0 -> horizontalSegs.add(l)
                abs(angleDeg - 90.0) < 8.0 -> verticalSegs.add(l)
            }
        }

        // 3. Cluster & fit top/bottom and left/right cushion rail lines
        val topY = fitRailCoordinate(horizontalSegs, isHorizontal = true, lowerHalf = false, maxDim = h.toDouble())
        val botY = fitRailCoordinate(horizontalSegs, isHorizontal = true, lowerHalf = true, maxDim = h.toDouble())
        val leftX = fitRailCoordinate(verticalSegs, isHorizontal = false, lowerHalf = false, maxDim = w.toDouble())
        val rightX = fitRailCoordinate(verticalSegs, isHorizontal = false, lowerHalf = true, maxDim = w.toDouble())

        gray.release()
        normGray.release()
        edges.release()
        lines.release()

        if (topY == null || botY == null || leftX == null || rightX == null) {
            blurred.release()
            return pushStability(false, null, emptyList(), "SEARCHING: Rail lines incomplete")
        }

        val tableW = rightX - leftX
        val tableH = botY - topY
        val aspect = max(tableW, tableH) / max(1.0, min(tableW, tableH))

        // 8 Ball Pool playing surface is roughly 2:1 (accept 1.65 .. 2.35 for perspective/UI margins)
        if (tableW < w * 0.35 || tableH < h * 0.25 || aspect !in 1.65..2.35) {
            blurred.release()
            return pushStability(false, null, emptyList(), "SEARCHING: Invalid table aspect")
        }

        // 4. Color-agnostic felt homogeneity check:
        // Interior cloth has lower high-frequency edge density than outer decorative rails/HUD.
        val feltMarginX = (tableW * 0.12).toInt()
        val feltMarginY = (tableH * 0.12).toInt()
        val innerRect = Rect(
            (leftX + feltMarginX).toInt().coerceIn(0, w - 2),
            (topY + feltMarginY).toInt().coerceIn(0, h - 2),
            (tableW - 2 * feltMarginX).toInt().coerceAtLeast(10),
            (tableH - 2 * feltMarginY).toInt().coerceAtLeast(10)
        )
        val innerLap = Mat()
        Imgproc.Laplacian(blurred.submat(innerRect), innerLap, CvType.CV_64F)
        val mean = MatOfDouble()
        val std = MatOfDouble()
        Core.meanStdDev(innerLap, mean, std)
        val interiorRoughness = std.get(0, 0)[0]
        innerLap.release()
        mean.release()
        std.release()

        if (interiorRoughness > 42.0) {
            blurred.release()
            return pushStability(false, null, emptyList(), "SEARCHING: Menu/UI clutter detected")
        }

        // 5. Verify 6 Pocket Openings (4 corners + 2 middle pockets) via local dark/recessed pocket jaws
        val cornersProc = listOf(
            PointF(leftX.toFloat(), topY.toFloat()),
            PointF(rightX.toFloat(), topY.toFloat()),
            PointF(rightX.toFloat(), botY.toFloat()),
            PointF(leftX.toFloat(), botY.toFloat())
        )

        val pocketCandidatesProc = listOf(
            "TL" to PointF(leftX.toFloat(), topY.toFloat()),
            "TM" to PointF(((leftX + rightX) * 0.5).toFloat(), topY.toFloat()),
            "TR" to PointF(rightX.toFloat(), topY.toFloat()),
            "BL" to PointF(leftX.toFloat(), botY.toFloat()),
            "BM" to PointF(((leftX + rightX) * 0.5).toFloat(), botY.toFloat()),
            "BR" to PointF(rightX.toFloat(), botY.toFloat())
        )

        val pocketRadius = (min(tableW, tableH) * 0.055).toInt().coerceAtLeast(8)
        var verifiedPockets = 0
        val screenPockets = mutableListOf<PocketAnchor>()

        val tableNormCoords = mapOf(
            "TL" to PointF(0f, 0f),
            "TM" to PointF(0.5f, 0f),
            "TR" to PointF(1f, 0f),
            "BL" to PointF(0f, 1f),
            "BM" to PointF(0.5f, 1f),
            "BR" to PointF(1f, 1f)
        )

        for ((label, pProc) in pocketCandidatesProc) {
            val score = scorePocketJaw(blurred, pProc.x.toInt(), pProc.y.toInt(), pocketRadius)
            if (score > 0.35f) verifiedPockets++
            screenPockets.add(
                PocketAnchor(
                    label = label,
                    screenPos = PointF(pProc.x * scaleToScreenX, pProc.y * scaleToScreenY),
                    tablePos = tableNormCoords[label] ?: PointF(0f, 0f),
                    confidence = score
                )
            )
        }

        blurred.release()

        if (verifiedPockets < 4) {
            return pushStability(false, null, emptyList(), "SEARCHING: Pockets not locked ($verifiedPockets/6)")
        }

        val screenCorners = cornersProc.map {
            PointF(it.x * scaleToScreenX, it.y * scaleToScreenY)
        }

        return pushStability(true, screenCorners, screenPockets, "TABLE CONFIRMED ($verifiedPockets/6 pockets)")
    }

    private fun fitRailCoordinate(
        segments: List<DoubleArray>,
        isHorizontal: Boolean,
        lowerHalf: Boolean,
        maxDim: Double
    ): Double? {
        val mid = maxDim * 0.5
        val weightedCoords = mutableListOf<Pair<Double, Double>>()

        for (s in segments) {
            val c1 = if (isHorizontal) s[1] else s[0]
            val c2 = if (isHorizontal) s[3] else s[2]
            val avg = (c1 + c2) * 0.5
            val len = hypot(s[2] - s[0], s[3] - s[1])
            val inTargetHalf = if (lowerHalf) (avg > mid + maxDim * 0.12) else (avg < mid - maxDim * 0.12)
            val notScreenEdge = avg > maxDim * 0.04 && avg < maxDim * 0.96
            if (inTargetHalf && notScreenEdge) {
                weightedCoords.add(avg to len)
            }
        }

        if (weightedCoords.isEmpty()) return null

        val anchor = weightedCoords.maxByOrNull { it.second }!!.first
        val band = maxDim * 0.045
        val inliers = weightedCoords.filter { abs(it.first - anchor) <= band }
        val totalW = inliers.sumOf { it.second }
        if (totalW < maxDim * 0.16) return null

        return inliers.sumOf { it.first * it.second } / totalW
    }

    private fun scorePocketJaw(grayMat: Mat, cx: Int, cy: Int, radius: Int): Float {
        val w = grayMat.cols()
        val h = grayMat.rows()
        val x0 = (cx - radius).coerceIn(0, w - 1)
        val y0 = (cy - radius).coerceIn(0, h - 1)
        val x1 = (cx + radius).coerceIn(0, w - 1)
        val y1 = (cy + radius).coerceIn(0, h - 1)
        if (x1 - x0 < 6 || y1 - y0 < 6) return 0f

        val patch = grayMat.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        val minMax = Core.minMaxLoc(patch)
        val darkRatio = ((minMax.maxVal - minMax.minVal) / 255.0).toFloat()
        return darkRatio.coerceIn(0f, 1f)
    }

    private fun pushStability(
        validNow: Boolean,
        corners: List<PointF>?,
        pockets: List<PocketAnchor>,
        msg: String
    ): TableDetectionResult {
        if (historyWindow.size >= 7) historyWindow.removeFirst()
        historyWindow.addLast(validNow)

        val passCount = historyWindow.count { it }
        if (validNow && corners != null) {
            lastConfirmedCorners = corners
        }

        val confirmed = passCount >= 4 && lastConfirmedCorners != null
        if (!confirmed) {
            return TableDetectionResult(
                state = TableState.UNCONFIRMED,
                confidence = passCount / 7f,
                cornersScreen = emptyList(),
                pockets = emptyList(),
                screenToTableHomography = null,
                tableToScreenHomography = null,
                statusMessage = if (validNow) "CONFIRMING TABLE ($passCount/4)..." else "POOL TABLE NOT CONFIRMED"
            )
        }

        val activeCorners = corners ?: lastConfirmedCorners!!
        val (hScreenToTable, hTableToScreen) = computeHomographies(activeCorners)

        return TableDetectionResult(
            state = TableState.CONFIRMED,
            confidence = passCount / 7f,
            cornersScreen = activeCorners,
            pockets = pockets,
            screenToTableHomography = hScreenToTable,
            tableToScreenHomography = hTableToScreen,
            statusMessage = msg
        )
    }

    private fun computeHomographies(corners: List<PointF>): Pair<DoubleArray, DoubleArray> {
        val src = MatOfPoint2f(
            Point(corners[0].x.toDouble(), corners[0].y.toDouble()),
            Point(corners[1].x.toDouble(), corners[1].y.toDouble()),
            Point(corners[2].x.toDouble(), corners[2].y.toDouble()),
            Point(corners[3].x.toDouble(), corners[3].y.toDouble())
        )
        val dst = MatOfPoint2f(
            Point(0.0, 0.0),
            Point(1.0, 0.0),
            Point(1.0, 1.0),
            Point(0.0, 1.0)
        )
        val hForward = Calib3d.findHomography(src, dst)
        val hInverse = Calib3d.findHomography(dst, src)

        val arrF = DoubleArray(9)
        val arrI = DoubleArray(9)
        hForward.get(0, 0, arrF)
        hInverse.get(0, 0, arrI)

        src.release()
        dst.release()
        hForward.release()
        hInverse.release()
        return arrF to arrI
    }

    companion object {
        fun projectPoint(h: DoubleArray, pt: PointF): PointF {
            val x = pt.x.toDouble()
            val y = pt.y.toDouble()
            val denom = h[6] * x + h[7] * y + h[8]
            if (abs(denom) < 1e-9) return PointF(0f, 0f)
            val px = (h[0] * x + h[1] * y + h[2]) / denom
            val py = (h[3] * x + h[4] * y + h[5]) / denom
            return PointF(px.toFloat(), py.toFloat())
        }
    }
}
