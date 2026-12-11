package com.poolguide

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "poolguide_capture"
        private const val NOTIFICATION_ID = 41
        private const val FRAME_INTERVAL_MS = 120L
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val processing = AtomicBoolean(false)
    private var lastFrameAt = 0L
    private var startHandled = false
    private val openCvVision = OpenCvTableVision()
    private val liveShotEngine = LiveShotEngine()
    private val cueLineTemporalTracker = CueLineTemporalTracker()
    private val ballTemporalTracker = BallTemporalTracker()
    private val cueShaftDetector = CueShaftDetector(minRun = 7)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        val cvReady = org.opencv.android.OpenCVLoader.initLocal()
        getSharedPreferences("poolguide", MODE_PRIVATE).edit().putString("vision_engine", if (cvReady) "OpenCV ready" else "OpenCV initialization failed; legacy scan only").apply()
        thread = HandlerThread("PoolGuideCapture").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (startHandled) return START_NOT_STICKY
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                   else intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (data == null || resultCode == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        startHandled = true
        getSharedPreferences("poolguide", MODE_PRIVATE).edit()
            .putBoolean("capture_running", true)
            .putString("service_state", "Capture service started; waiting for frames.")
            .putString("last_result", "Starting screen capture… waiting for first frame.")
            .apply()
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            // Android 14+ requires a MediaProjection callback before creating a virtual display.
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                        .putBoolean("capture_running", false)
                        .putString("service_state", "Screen capture stopped by Android or user. Start detection again.")
                        .putString("last_result", "Screen capture stopped by Android or user.")
                        .apply()
                    virtualDisplay?.release()
                    virtualDisplay = null
                    reader?.close()
                    reader = null
                    stopSelf()
                }
            }, handler)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ source ->
                val now = System.currentTimeMillis()
                if (now - lastFrameAt < FRAME_INTERVAL_MS || !processing.compareAndSet(false, true)) {
                    source.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                lastFrameAt = now
                var image: Image? = null
                try {
                    image = source.acquireLatestImage()
                    if (image != null) {
                        val result = detectWhiteBallCandidates(image!!)
                        getSharedPreferences("poolguide", MODE_PRIVATE).edit().putString("last_result", result).apply()
                    }
                } catch (e: Exception) {
                    getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                        .putString("last_result", "Frame processing error: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                        .apply()
                } finally {
                    image?.close()
                    processing.set(false)
                }
            }, handler)
            virtualDisplay = projection?.createVirtualDisplay(
                "PoolGuideScreen", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface, null, handler
            )
            if (virtualDisplay == null) {
                getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                    .putString("last_result", "Capture failed: Android did not create the virtual display.")
                    .apply()
                stopSelf()
            }
        } catch (e: Exception) {
            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                .putString("last_result", "Capture startup failed: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                .apply()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    // Finds compact, near-circular solid-white regions independent of table colour.
    // Table-boundary detection is a later refinement; candidates are not guaranteed cue-ball identity.
    private fun detectWhiteBallCandidates(image: Image): String {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val crop = image.cropRect
        val width = crop.width()
        val height = crop.height()
        // Image.Plane buffers may include row padding and a non-zero crop origin.
        // Keep the original buffer base and include cropRect offsets in every read.
        val basePosition = buffer.position()
        val limit = buffer.limit()
        val step = max(2, max(width, height) / 540)
        val gridW = (width + step - 1) / step
        val gridH = (height + step - 1) / step
        val white = BooleanArray(gridW * gridH)
        val shaft = BooleanArray(gridW * gridH)
        val rgbaFrame = ByteArray(gridW * gridH * 4)
        var sampled = 0
        var minChannel = 255
        var maxChannel = 0
        var minAlpha = 255
        var maxAlpha = 0

        for (gy in 0 until gridH) {
            val py = min(height - 1, gy * step + step / 2)
            for (gx in 0 until gridW) {
                val px = min(width - 1, gx * step + step / 2)
                val absoluteX = px + crop.left
                val absoluteY = py + crop.top
                val offset = basePosition + absoluteY * rowStride + absoluteX * pixelStride
                if (offset < basePosition || offset + 2 >= limit) continue
                val r = buffer.get(offset).toInt() and 255
                val g = buffer.get(offset + 1).toInt() and 255
                val b = buffer.get(offset + 2).toInt() and 255
                sampled++
                minChannel = min(minChannel, min(r, min(g, b)))
                maxChannel = max(maxChannel, max(r, max(g, b)))
                val alpha = if (pixelStride >= 4 && offset + 3 < limit) buffer.get(offset + 3).toInt() and 255 else 255
                minAlpha = min(minAlpha, alpha)
                maxAlpha = max(maxAlpha, alpha)
                val idx = gy * gridW + gx
                val rgbaOffset = idx * 4
                rgbaFrame[rgbaOffset] = r.toByte()
                rgbaFrame[rgbaOffset + 1] = g.toByte()
                rgbaFrame[rgbaOffset + 2] = b.toByte()
                rgbaFrame[rgbaOffset + 3] = 0xFF.toByte()
                val brightest = max(r, max(g, b))
                val darkest = min(r, min(g, b))
                // Cue-ball pixels are close to neutral white. A tighter colour spread
                // reduces white UI/text and coloured-ball highlights.
                white[idx] = r >= 170 && g >= 170 && b >= 165 && brightest - darkest <= 48
                val woodTone = r > g * 1.08 && g > b * 1.03 && r in 70..220 && g in 45..190
                val neutralShaft = brightest in 85..225 && brightest - darkest <= 36
                // Keep pale/white cue-stick skins in the shaft mask; radial search starts beyond the cue-ball disk.
                shaft[idx] = woodTone || neutralShaft
            }
        }
        if (sampled == 0 || maxChannel == 0) {
            ballTemporalTracker.reset()
            cueLineTemporalTracker.reset()
            getSharedPreferences("poolguide", MODE_PRIVATE).edit().putBoolean("overlay_valid", false).apply()
            return "Live frame OK (${image.width}x${image.height}); crop=${crop.left},${crop.top},${crop.width()}x${crop.height()}; pixelStride=$pixelStride rowStride=$rowStride buffer=$basePosition..$limit; sampled=$sampled RGB=$minChannel..$maxChannel alpha=$minAlpha..$maxAlpha. Screen capture pixels are blank/zero; vision detection paused."
        }
        val rawCvResult = try { openCvVision.detect(rgbaFrame, gridW, gridH) } catch (_: Exception) { null }
        val cvResult = rawCvResult?.let { raw ->
            val trackedBalls = ballTemporalTracker.update(raw.balls, gridW, gridH)
            val trackedCueBall = trackedBalls.filter {
                CueBallClassifier.isCueBall(it.whiteScore, it.brightness, it.fillContrast)
            }.maxByOrNull { it.whiteScore }
            raw.copy(balls = trackedBalls, cueBall = trackedCueBall)
        } ?: run {
            ballTemporalTracker.reset()
            null
        }
        // A grayscale edge line alone may be the game's aiming guide. Confirm it
        // against an independent elongated shaft-colour trace near the cue ball.
        val shaftProposal = cvResult?.cueBall?.let {
            cueShaftDetector.detect(shaft, gridW, gridH, it.center.x * gridW, it.center.y * gridH)
        }
        val shaftForwardAngle = shaftProposal?.let {
            Math.toDegrees(kotlin.math.atan2(-it.outwardY.toDouble(), -it.outwardX.toDouble())).toFloat()
        }
        val fusedCue = CueAxisFusion.combine(
            cvResult?.cueLineAngle?.toFloat(), cvResult?.cueLineConfidence ?: 0f,
            shaftForwardAngle, shaftProposal?.confidence ?: 0f
        )
        val stableCvCueLine = fusedCue?.let {
            cueLineTemporalTracker.update(it.angleDegrees, it.confidence)
        } ?: run {
            cueLineTemporalTracker.reset()
            null
        }
        if (stableCvCueLine != null && cvResult?.cueBall != null) {
            val radians = Math.toRadians(stableCvCueLine.angleDegrees.toDouble())
            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                .putBoolean("overlay_valid", true)
                .putFloat("overlay_x", cvResult.cueBall.center.x)
                .putFloat("overlay_y", cvResult.cueBall.center.y)
                .putFloat("overlay_dx", kotlin.math.cos(radians).toFloat())
                .putFloat("overlay_dy", (kotlin.math.sin(radians) * gridH.toFloat() / gridW.toFloat()).toFloat())
                .apply()
        } else {
            // Never leave an old cue guide visible after the visual lock is lost.
            getSharedPreferences("poolguide", MODE_PRIVATE).edit().putBoolean("overlay_valid", false).apply()
        }
        val liveShot = if (cvResult != null && stableCvCueLine != null && cvResult.cueBall != null) {
            val cueIndex = cvResult.balls.indexOf(cvResult.cueBall)
            liveShotEngine.analyze(
                cvResult.corners.map { TableCalibration.Point(it.x, it.y) },
                cvResult.balls.map { LiveShotEngine.ScreenBall(it.center.x, it.center.y, it.radius, it.brightness) },
                cueIndex,
                cvResult.pockets.map { TableCalibration.Point(it.x, it.y) },
                stableCvCueLine.angleDegrees, gridW, gridH, cvResult.pocketConfidence
            )
        } else null
        val overlaySegments = liveShot?.segments?.joinToString(";") {
            "${it.startX},${it.startY},${it.endX},${it.endY}"
        } ?: ""
        getSharedPreferences("poolguide", MODE_PRIVATE).edit().putString("overlay_segments", overlaySegments).apply()
        val cvSummary = when {
            cvResult == null -> "OpenCV table: not confidently localized (" + openCvVision.lastFailureReason + "); legacy scan only."
            else -> "OpenCV table: 4-corner candidate; object-ball circles: " + cvResult.balls.size +
                "; pocket dark-region evidence: " + cvResult.pocketConfidence.count { it >= 0.30f } + "/6 (positions estimated from rail geometry)." +
                (cvResult.cueBall?.let { " Brightest ball candidate: x=" + (it.center.x*100).toInt() + "%, y=" + (it.center.y*100).toInt() + "%." } ?: " Cue-ball circle not confirmed.") +
                (stableCvCueLine?.let { " Cue-axis temporal lock: " + it.frames + " frames at " + it.angleDegrees.toInt() + "°." } ?: " Cue-axis: waiting for 3 consistent frames.") +
                (liveShot?.let { " Live geometry: " + it.event + "; target=" + (it.targetBall ?: "none") + "; pocket=" + (it.pocket ?: "none") + "." } ?: " Live shot geometry: waiting for a stable cue-axis and table detection.")
        }
        // Do not assume a green table: candidate filtering below uses ball geometry
        // and solid-white coverage, regardless of the felt/table theme.
        val visited = BooleanArray(gridW * gridH)
        val queue = ArrayDeque<Int>()
        val candidates = ArrayList<Pair<Float, Float>>()
        val candidateGridCenters = ArrayList<Pair<Float, Float>>()
        val candidateScores = ArrayList<Float>()
        val candidateWhiteCoverage = ArrayList<Float>()
        for (start in white.indices) {
            if (!white[start] || visited[start]) continue
            visited[start] = true
            queue.clear()
            queue.add(start)
            var count = 0
            var minX = gridW
            var maxX = 0
            var minY = gridH
            var maxY = 0
            var sumX = 0
            var sumY = 0
            while (queue.isNotEmpty()) {
                val idx = queue.removeFirst()
                val x = idx % gridW
                val y = idx / gridW
                count++
                sumX += x
                sumY += y
                minX = min(minX, x)
                maxX = max(maxX, x)
                minY = min(minY, y)
                maxY = max(maxY, y)
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    val ny = y + dy
                    if (nx in 0 until gridW && ny in 0 until gridH) {
                        val ni = ny * gridW + nx
                        if (white[ni] && !visited[ni]) {
                            visited[ni] = true
                            queue.add(ni)
                        }
                    }
                }
            }
            val boxW = maxX - minX + 1
            val boxH = maxY - minY + 1
            val ratio = boxW.toFloat() / boxH.toFloat()
            val fillRatio = count.toFloat() / (boxW * boxH).toFloat()
            if (count !in 2..240 || boxW !in 2..19 || boxH !in 2..19 ||
                ratio !in 0.55f..1.8f || fillRatio < 0.12f) continue

            val gridCenterX = sumX.toFloat() / count
            val gridCenterY = sumY.toFloat() / count
            // Check how much of a ball-sized circular area around this component
            // is neutral white. A solid-white cue ball should score higher than
            // the partial white stripe/highlight on a coloured object ball.
            // Measure a complete ball-sized disk at several plausible radii.
            // A small white stripe/highlight may form a compact component, but it
            // should not fill most of the surrounding circular area like the plain
            // white cue ball. Multi-scale sampling tolerates different UI scales.
            var whiteCoverage = 0f
            for (ballRadius in 5..10) {
                var diskWhite = 0
                var diskTotal = 0
                val radiusSquared = ballRadius * ballRadius
                for (oy in -10..10) for (ox in -10..10) {
                    if (ox * ox + oy * oy > radiusSquared) continue
                    val sx = (gridCenterX + ox).toInt()
                    val sy = (gridCenterY + oy).toInt()
                    if (sx in 0 until gridW && sy in 0 until gridH) {
                        diskTotal++
                        if (white[sy * gridW + sx]) diskWhite++
                    }
                }
                if (diskTotal > 0) {
                    whiteCoverage = max(whiteCoverage, diskWhite.toFloat() / diskTotal)
                }
            }
            // Reject small white highlights and UI fragments more aggressively.
            if (whiteCoverage < 0.30f) continue

            val centerX = (sumX.toFloat() / count * step / width).coerceIn(0f, 1f)
            val centerY = (sumY.toFloat() / count * step / height).coerceIn(0f, 1f)
            if (cvResult != null && !openCvVision.containsNormalized(cvResult.corners, centerX, centerY)) continue
            // Suppress obvious HUD/status-bar candidates outside the central gameplay band.
            // This is a conservative screen-space gate, NOT table-boundary detection.
            if (!CandidateScreenGate.isInsideGameplayBand(centerX, centerY)) continue
            // Rank compact, near-circular, bright-neutral components surrounded by felt.
            // This selects the best cue-ball candidate; it is not proof of ball identity.
            val shapeScore = (1f - kotlin.math.abs(1f - ratio) / 0.8f).coerceIn(0f, 1f)
            val fillScore = ((fillRatio - 0.12f) / 0.48f).coerceIn(0f, 1f)
            val sizeGrid = (boxW + boxH) / 2f
            val sizeScore = (1f - kotlin.math.abs(sizeGrid - 8.5f) / 8.5f).coerceIn(0f, 1f)
            val solidWhiteScore = ((whiteCoverage - 0.18f) / 0.62f).coerceIn(0f, 1f)
            val candidateScore = shapeScore * 0.20f + fillScore * 0.10f +
                sizeScore * 0.10f + solidWhiteScore * 0.60f
            candidates.add(centerX to centerY)
            candidateGridCenters.add(gridCenterX to gridCenterY)
            candidateScores.add(candidateScore)
            candidateWhiteCoverage.add(whiteCoverage)
        }

        // A single bright ball can split into nearby connected components because
        // of highlights, antialiasing, or threshold gaps. Suppress near-duplicate
        // centers while keeping the strongest-scoring component in each cluster.
        // The 7-cell radius is below the expected center spacing of two touching
        // pool balls at this sampling scale.
        val rankedIndices = candidateScores.indices.sortedByDescending { candidateScores[it] }
        val retainedIndices = ArrayList<Int>()
        for (index in rankedIndices) {
            val point = candidateGridCenters[index]
            val duplicatesExisting = retainedIndices.any { kept ->
                val other = candidateGridCenters[kept]
                val dx = point.first - other.first
                val dy = point.second - other.second
                dx * dx + dy * dy < 49f
            }
            if (!duplicatesExisting) retainedIndices.add(index)
        }
        // Show strongest candidates first. Sorting only by screen Y hid the best
        // cue-ball proposal whenever UI highlights near the top edge filled the list.
        val displayIndices = retainedIndices.sortedByDescending { candidateScores[it] }.take(12)
        val positions = displayIndices.mapIndexed { index, candidateIndex ->
            val p = candidates[candidateIndex]
            val bestLabel = if (candidateIndex == retainedIndices.firstOrNull()) " [BEST]" else ""
            "${index + 1}: x=${(p.first * 100).toInt()}%, y=${(p.second * 100).toInt()}%$bestLabel"
        }
        val bestIndex = retainedIndices.firstOrNull() ?: -1
        // Legacy white-component candidates remain diagnostic only. They must not
        // overwrite the independently fused cue ray used by shot geometry.
        val directionLine = when {
            cvResult?.cueBall == null -> "Cue stick: waiting for a confirmed white cue-ball circle."
            shaftProposal == null -> "Cue stick: no reliable shaft-colour trace near the cue ball."
            stableCvCueLine == null -> "Cue stick: edge and shaft evidence not yet stable together."
            else -> "Cue stick: edge + shaft cross-check locked at ${stableCvCueLine.angleDegrees.toInt()}°."
        }
        return if (positions.isEmpty()) {
            "Live frame OK (${width}x${height})\nWhite-ball candidates: 0\n${cvSummary}\nKeep the full pool table visible; detection looks for solid-white round objects, independent of table colour."
        } else {
            "Live frame OK (${width}x${height})\nWhite-ball candidates: ${positions.size}\n${positions.joinToString("\n")}\n\nBest cue-ball candidate: x=${(candidates[bestIndex].first * 100).toInt()}%, y=${(candidates[bestIndex].second * 100).toInt()}% (white-fill score ${(candidateWhiteCoverage.getOrNull(bestIndex)?.times(100f)?.toInt() ?: 0)}%, rank score ${(candidateScores.getOrNull(bestIndex)?.times(100f)?.toInt() ?: 0)}%; not confirmed)." + "\n\n$cvSummary" + (directionLine?.let { "\n\n$it" } ?: "\n\nCue-shaft line: no reliable proposal yet.")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "PoolGuide screen capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID).setContentTitle("PoolGuide is detecting")
                .setContentText("Live detection is running — keep this notification visible").setOngoing(true).setOnlyAlertOnce(true).setSmallIcon(android.R.drawable.ic_menu_search).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("PoolGuide is detecting")
                .setContentText("Live detection is running — keep this notification visible").setOngoing(true).setOnlyAlertOnce(true).setSmallIcon(android.R.drawable.ic_menu_search).build()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground capture service alive if the user dismisses the app task.
        // Android may still stop it; MediaProjection cannot be silently recreated.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        getSharedPreferences("poolguide", MODE_PRIVATE).edit()
            .putBoolean("capture_running", false)
            .putBoolean("overlay_valid", false)
            .putString("service_state", "Capture service stopped. Start detection again and approve screen capture.")
            .apply()
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        thread?.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
