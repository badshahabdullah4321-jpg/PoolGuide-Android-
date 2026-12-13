package com.poolguide.app.vision

import android.content.Context
import android.graphics.PointF
import com.poolguide.app.model.BallKind
import com.poolguide.app.model.CueDetection
import com.poolguide.app.model.DetectedBall
import com.poolguide.app.model.TableDetectionResult
import com.poolguide.app.model.TableState
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.channels.FileChannel
import kotlin.math.*

/**
 * Hybrid Ball & Cue-Stick Detector:
 * - Never searches outside confirmed playing surface (zero HUD/avatar false positives).
 * - Estimates expected ball radius directly from confirmed table dimensions.
 * - Classifies plain white cue ball vs solid vs striped via radial luminance/chroma profile.
 * - Extracts cue stick angle using an annular ROI around the cue ball + Hough line fit.
 */
class BallAndCueDetector(context: Context) {

    private var tflite: Interpreter? = null

    init {
        try {
            val afd = context.assets.openFd("poolguide_model.tflite")
            val stream = FileInputStream(afd.fileDescriptor)
            val buffer = stream.channel.map(
                FileChannel.MapMode.READ_ONLY,
                afd.startOffset,
                afd.declaredLength
            )
            tflite = Interpreter(buffer, Interpreter.Options().setNumThreads(3))
        } catch (_: Exception) {
            // Optional custom model not bundled yet -> runs built-in color-agnostic CV pipeline
            tflite = null
        }
    }

    fun detectBallsAndCue(
        rgbaFrame: Mat,
        table: TableDetectionResult,
        scaleToScreenX: Float,
        scaleToScreenY: Float
    ): Pair<List<DetectedBall>, CueDetection?> {
        if (table.state != TableState.CONFIRMED ||
            table.cornersScreen.size < 4 ||
            table.screenToTableHomography == null
        ) {
            return emptyList<DetectedBall>() to null
        }

        val hScreenToTable = table.screenToTableHomography

        val tl = PointF(table.cornersScreen[0].x / scaleToScreenX, table.cornersScreen[0].y / scaleToScreenY)
        val br = PointF(table.cornersScreen[2].x / scaleToScreenX, table.cornersScreen[2].y / scaleToScreenY)

        val x0 = tl.x.toInt().coerceIn(0, rgbaFrame.cols() - 2)
        val y0 = tl.y.toInt().coerceIn(0, rgbaFrame.rows() - 2)
        val x1 = br.x.toInt().coerceIn(x0 + 10, rgbaFrame.cols())
        val y1 = br.y.toInt().coerceIn(y0 + 10, rgbaFrame.rows())

        val tableRoi = rgbaFrame.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        val tableW = (x1 - x0).toFloat()
        val tableH = (y1 - y0).toFloat()

        // Standard 8-ball pool ball diameter is ~1/38 to 1/42 of table length
        val expectedRadiusProc = (max(tableW, tableH) / 40f).coerceIn(6f, 28f)

        val gray = Mat()
        Imgproc.cvtColor(tableRoi, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 1.1)

        val circles = Mat()
        Imgproc.HoughCircles(
            gray,
            circles,
            Imgproc.HOUGH_GRADIENT,
            1.2,
            (expectedRadiusProc * 1.65).toDouble(),
            95.0,
            21.0,
            (expectedRadiusProc * 0.72).toInt(),
            (expectedRadiusProc * 1.32).toInt()
        )

        val hsv = Mat()
        val rgb = Mat()
        Imgproc.cvtColor(tableRoi, rgb, Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)

        // Estimate background felt HSV median so we reject felt false circles
        val feltSample = hsv.submat(
            Rect(
                (tableW * 0.25f).toInt(),
                (tableH * 0.25f).toInt(),
                (tableW * 0.5f).toInt().coerceAtLeast(4),
                (tableH * 0.5f).toInt().coerceAtLeast(4)
            )
        )
        val feltMedianHue = Core.mean(feltSample).`val`[0]
        val feltMedianSat = Core.mean(feltSample).`val`[1]
        feltSample.release()

        val detectedBalls = mutableListOf<DetectedBall>()
        var cueBallProc: PointF? = null
        var bestCueScore = 0f

        for (i in 0 until circles.cols()) {
            val c = circles.get(0, i) ?: continue
            val cx = c[0].toFloat()
            val cy = c[1].toFloat()
            val r = c[2].toFloat()

            val normX = cx / tableW
            val normY = cy / tableH
            if (isNearPocket(normX, normY)) continue

            val classification = classifyBallPatch(hsv, cx.toInt(), cy.toInt(), r.toInt(), feltMedianHue, feltMedianSat)
                ?: continue

            val screenPt = PointF((x0 + cx) * scaleToScreenX, (y0 + cy) * scaleToScreenY)
            val tablePt = TableGeometryDetector.projectPoint(hScreenToTable, screenPt)
            if (tablePt.x !in 0.01f..0.99f || tablePt.y !in 0.01f..0.99f) continue

            val (kind, whiteScore) = classification
            if (kind == BallKind.CUE_WHITE && whiteScore > bestCueScore) {
                bestCueScore = whiteScore
                cueBallProc = PointF(x0 + cx, y0 + cy)
            }

            detectedBalls.add(
                DetectedBall(
                    id = i,
                    kind = kind,
                    screenPos = screenPt,
                    tablePos = tablePt,
                    screenRadius = r * scaleToScreenX,
                    confidence = whiteScore
                )
            )
        }

        val cueDetection = cueBallProc?.let { cbProc ->
            detectCueStickAroundBall(
                rgbaFrame = rgbaFrame,
                cueBallProc = cbProc,
                ballRadiusProc = expectedRadiusProc,
                hScreenToTable = hScreenToTable,
                scaleToScreenX = scaleToScreenX,
                scaleToScreenY = scaleToScreenY
            )
        }

        gray.release()
        circles.release()
        hsv.release()
        rgb.release()

        // Keep only the white cue ball and the first object ball intersected by its aim ray.
        // This prevents the overlay/tracker from treating every table ball as a guidance target.
        val cueBall = detectedBalls
            .filter { it.kind == BallKind.CUE_WHITE }
            .minByOrNull { ball ->
                val cueScreen = cueDetection?.cueBallScreen
                if (cueScreen == null) -1f else hypot(
                    ball.screenPos.x - cueScreen.x,
                    ball.screenPos.y - cueScreen.y
                )
            }

        if (cueBall == null) return emptyList<DetectedBall>() to cueDetection
        if (cueDetection == null) return listOf(cueBall) to null

        val aimX = cueDetection.aimDirTable.x * 2f
        val aimY = cueDetection.aimDirTable.y
        val aimLength = hypot(aimX, aimY).coerceAtLeast(1e-5f)
        val dirX = aimX / aimLength
        val dirY = aimY / aimLength
        val ballDiameterMetric = 0.096f

        val targetBall = detectedBalls
            .filter { it.kind != BallKind.CUE_WHITE }
            .mapNotNull { ball ->
                val dx = (ball.tablePos.x - cueBall.tablePos.x) * 2f
                val dy = ball.tablePos.y - cueBall.tablePos.y
                val projection = dx * dirX + dy * dirY
                if (projection <= 0f) return@mapNotNull null
                val crossTrack = abs(dx * dirY - dy * dirX)
                if (crossTrack >= ballDiameterMetric) return@mapNotNull null
                val contactDistance = projection - sqrt(
                    (ballDiameterMetric * ballDiameterMetric - crossTrack * crossTrack).coerceAtLeast(0f)
                )
                if (contactDistance <= 0f) null else contactDistance to ball
            }
            .minByOrNull { it.first }
            ?.second

        val guidanceBalls = if (targetBall != null) listOf(cueBall, targetBall) else listOf(cueBall)
        return guidanceBalls to cueDetection
    }

    private fun classifyBallPatch(
        hsv: Mat,
        cx: Int,
        cy: Int,
        r: Int,
        feltHue: Double,
        feltSat: Double
    ): Pair<BallKind, Float>? {
        val innerR = (r * 0.68f).toInt().coerceAtLeast(3)
        val x0 = (cx - innerR).coerceIn(0, hsv.cols() - 1)
        val y0 = (cy - innerR).coerceIn(0, hsv.rows() - 1)
        val x1 = (cx + innerR).coerceIn(0, hsv.cols() - 1)
        val y1 = (cy + innerR).coerceIn(0, hsv.rows() - 1)
        if (x1 - x0 < 4 || y1 - y0 < 4) return null

        val patch = hsv.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        var whitePixels = 0
        var coloredPixels = 0
        var total = 0

        for (py in 0 until patch.rows()) {
            for (px in 0 until patch.cols()) {
                val dx = px - (patch.cols() / 2f)
                val dy = py - (patch.rows() / 2f)
                if (hypot(dx, dy) > innerR) continue
                val v = patch.get(py, px) ?: continue
                val h = v[0]
                val s = v[1]
                val valLum = v[2]
                total++

                if (s < 52.0 && valLum > 185.0) {
                    whitePixels++
                } else if (s > 65.0 && valLum > 60.0) {
                    val hueDiff = min(abs(h - feltHue), 180.0 - abs(h - feltHue))
                    if (hueDiff > 14.0 || abs(s - feltSat) > 45.0) {
                        coloredPixels++
                    }
                }
            }
        }
        patch.release()
        if (total < 8) return null

        val whiteRatio = whitePixels.toFloat() / total
        val colorRatio = coloredPixels.toFloat() / total

        if (whiteRatio > 0.62f && colorRatio < 0.15f) {
            return BallKind.CUE_WHITE to whiteRatio
        }
        if (whiteRatio in 0.18f..0.60f && colorRatio > 0.22f) {
            return BallKind.STRIPED to (whiteRatio + colorRatio).coerceAtMost(1f)
        }
        if (colorRatio > 0.35f) {
            return BallKind.SOLID to colorRatio
        }

        return null
    }

    private fun detectCueStickAroundBall(
        rgbaFrame: Mat,
        cueBallProc: PointF,
        ballRadiusProc: Float,
        hScreenToTable: DoubleArray,
        scaleToScreenX: Float,
        scaleToScreenY: Float
    ): CueDetection? {
        val roiHalf = (ballRadiusProc * 6.5f).toInt()
        val x0 = (cueBallProc.x - roiHalf).toInt().coerceIn(0, rgbaFrame.cols() - 2)
        val y0 = (cueBallProc.y - roiHalf).toInt().coerceIn(0, rgbaFrame.rows() - 2)
        val x1 = (cueBallProc.x + roiHalf).toInt().coerceIn(x0 + 16, rgbaFrame.cols())
        val y1 = (cueBallProc.y + roiHalf).toInt().coerceIn(y0 + 16, rgbaFrame.rows())

        val roi = rgbaFrame.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        val gray = Mat()
        Imgproc.cvtColor(roi, gray, Imgproc.COLOR_RGBA2GRAY)
        val edges = Mat()
        Imgproc.Canny(gray, edges, 60.0, 160.0)

        val lines = Mat()
        Imgproc.HoughLinesP(
            edges,
            lines,
            1.0,
            Math.PI / 360.0,
            28,
            (ballRadiusProc * 2.2).toDouble(),
            10.0
        )

        val localCx = cueBallProc.x - x0
        val localCy = cueBallProc.y - y0

        var bestScore = 0.0
        var bestTailLocal: PointF? = null

        for (i in 0 until lines.rows()) {
            val l = lines.get(i, 0) ?: continue
            val p1 = PointF(l[0].toFloat(), l[1].toFloat())
            val p2 = PointF(l[2].toFloat(), l[3].toFloat())
            val segLen = hypot((p2.x - p1.x).toDouble(), (p2.y - p1.y).toDouble())
            if (segLen < ballRadiusProc * 2.0) continue

            val perpDist = pointToLineDistance(localCx, localCy, p1.x, p1.y, p2.x, p2.y)
            if (perpDist > ballRadiusProc * 0.85) continue

            val d1 = hypot((p1.x - localCx).toDouble(), (p1.y - localCy).toDouble())
            val d2 = hypot((p2.x - localCx).toDouble(), (p2.y - localCy).toDouble())
            val tail = if (d1 > d2) p1 else p2
            val tipDist = min(d1, d2)

            if (tipDist < ballRadiusProc * 0.7 || tipDist > ballRadiusProc * 3.8) continue

            val score = segLen / (1.0 + perpDist)
            if (score > bestScore) {
                bestScore = score
                bestTailLocal = tail
            }
        }

        gray.release()
        edges.release()
        lines.release()

        val tailLocal = bestTailLocal ?: return null
        val tailScreen = PointF((x0 + tailLocal.x) * scaleToScreenX, (y0 + tailLocal.y) * scaleToScreenY)
        val cbScreen = PointF(cueBallProc.x * scaleToScreenX, cueBallProc.y * scaleToScreenY)

        val cbTable = TableGeometryDetector.projectPoint(hScreenToTable, cbScreen)
        val tailTable = TableGeometryDetector.projectPoint(hScreenToTable, tailScreen)

        val vx = cbTable.x - tailTable.x
        val vy = cbTable.y - tailTable.y
        val norm = hypot(vx, vy)
        if (norm < 1e-4f) return null

        return CueDetection(
            stickTailScreen = tailScreen,
            cueBallScreen = cbScreen,
            aimDirTable = PointF(vx / norm, vy / norm),
            confidence = (bestScore / 80.0).toFloat().coerceIn(0.2f, 1f)
        )
    }

    private fun isNearPocket(nx: Float, ny: Float): Boolean {
        val pockets = listOf(
            0f to 0f, 0.5f to 0f, 1f to 0f,
            0f to 1f, 0.5f to 1f, 1f to 1f
        )
        return pockets.any { (px, py) -> hypot(nx - px, ny - py) < 0.055f }
    }

    private fun pointToLineDistance(
        px: Float, py: Float,
        x1: Float, y1: Float,
        x2: Float, y2: Float
    ): Double {
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        val len = hypot(dx, dy)
        if (len < 1e-6) return Double.MAX_VALUE
        return abs(dy * px - dx * py + x2 * y1 - y2 * x1) / len
    }

    fun close() {
        tflite?.close()
    }
}