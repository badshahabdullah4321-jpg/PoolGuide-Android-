package com.poolguide

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.ImageFormat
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
        private const val FRAME_INTERVAL_MS = 80L
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val processing = AtomicBoolean(false)
    private var lastFrameAt = 0L
    private var activeImageFormat = ImageFormat.YUV_420_888
    private var captureWidth = 0
    private var captureHeight = 0
    private var captureDensity = 0
    private var consecutiveBlankFrames = 0
    private var lastFrameBlank = false
    private var startHandled = false
    private val openCvVision = OpenCvTableVision()
    private val tableDetectionGate = TableDetectionGate(requiredFrames = 3)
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
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onCapturedContentResize(width: Int, height: Int) {
                    if (width <= 0 || height <= 0) return
                    handler?.post {
                        if (width == captureWidth && height == captureHeight) return@post
                        var replacement: ImageReader? = null
                        try {
                            replacement = createCaptureReader(width, height, activeImageFormat)
                            val display = virtualDisplay
                                ?: throw IllegalStateException("Virtual display is unavailable during resize")
                            display.resize(width, height, captureDensity)
                            display.setSurface(replacement.surface)
                            val old = reader
                            reader = replacement
                            captureWidth = width
                            captureHeight = height
                            old?.setOnImageAvailableListener(null, null)
                            old?.close()
                            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                                .putString("last_result", "Capture resized to ${width}x${height}; format=${formatName(activeImageFormat)}.")
                                .apply()
                        } catch (e: Exception) {
                            replacement?.close()
                            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                                .putBoolean("capture_running", false)
                                .putBoolean("overlay_valid", false)
                                .putString("service_state", "Screen capture stopped because display resize failed.")
                                .putString("last_result", "Capture resize failed; detection stopped safely: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                                .apply()
                            stopSelf()
                        }
                    }
                }

                override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
                    getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                        .putBoolean("captured_content_visible", isVisible)
                        .apply()
                    if (!isVisible) {
                        getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                            .putString("last_result", "Android reports captured content is not visible; waiting for visible display frames.")
                            .apply()
                    }
                }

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
            captureWidth = metrics.widthPixels
            captureHeight = metrics.heightPixels
            captureDensity = metrics.densityDpi

            // Chromium's Android implementation prefers YUV_420_888 and falls back
            // to RGBA_8888 on devices whose capture producer does not support YUV.
            val initialReader = try {
                activeImageFormat = ImageFormat.YUV_420_888
                createCaptureReader(captureWidth, captureHeight, activeImageFormat)
            } catch (_: Exception) {
                activeImageFormat = PixelFormat.RGBA_8888
                createCaptureReader(captureWidth, captureHeight, activeImageFormat)
            }
            reader = initialReader
            virtualDisplay = projection?.createVirtualDisplay(
                "PoolGuideScreen", captureWidth, captureHeight, captureDensity,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                initialReader.surface, null, handler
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
    private data class FrameSample(
        val width: Int, val height: Int, val gridWidth: Int, val gridHeight: Int,
        val rgba: ByteArray, val sampled: Int, val minChannel: Int, val maxChannel: Int,
        val minAlpha: Int, val maxAlpha: Int, val formatSummary: String,
        val rawYMin: Int, val rawYMax: Int, val rawUMin: Int, val rawUMax: Int,
        val rawVMin: Int, val rawVMax: Int
    )

    private fun createCaptureReader(width: Int, height: Int, format: Int): ImageReader {
        val created = ImageReader.newInstance(width, height, format, 3)
        created.setOnImageAvailableListener({ source -> onFrameAvailable(source) }, handler)
        return created
    }

    private fun onFrameAvailable(source: ImageReader) {
        // Ignore queued callbacks from a reader that was replaced during format fallback
        // or a display resize. The active reader is the only valid frame source.
        if (source !== reader) {
            try { source.acquireLatestImage()?.close() } catch (_: Exception) { }
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastFrameAt < FRAME_INTERVAL_MS || !processing.compareAndSet(false, true)) {
            try { source.acquireLatestImage()?.close() } catch (_: Exception) { }
            return
        }
        lastFrameAt = now
        var image: Image? = null
        var requestRgbaFallback = false
        try {
            image = source.acquireLatestImage()
            if (image != null) {
                if (image!!.format != activeImageFormat) {
                    requestRgbaFallback = activeImageFormat == ImageFormat.YUV_420_888
                    throw UnsupportedOperationException("Requested ${formatName(activeImageFormat)} but received ${formatName(image!!.format)}")
                }
                val result = detectWhiteBallCandidates(image!!)
                if (activeImageFormat == ImageFormat.YUV_420_888 && lastFrameBlank) {
                    consecutiveBlankFrames++
                    requestRgbaFallback = consecutiveBlankFrames >= 3
                } else {
                    consecutiveBlankFrames = 0
                }
                getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                    .putString("last_result", if (requestRgbaFallback) result + "\nThree consecutive blank YUV frames; trying RGBA fallback." else result).apply()
            }
        } catch (e: UnsupportedOperationException) {
            requestRgbaFallback = requestRgbaFallback || activeImageFormat == ImageFormat.YUV_420_888
            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                .putString("last_result", "Capture format ${formatName(activeImageFormat)} unsupported: ${e.message ?: "device/producer limitation"}. ${if (requestRgbaFallback) "Switching to RGBA fallback…" else "Capture stopped."}")
                .apply()
        } catch (e: Exception) {
            if (activeImageFormat == ImageFormat.YUV_420_888 &&
                (e is IllegalStateException || e is IllegalArgumentException)
            ) {
                requestRgbaFallback = true
                getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                    .putString("last_result", "YUV frame layout was rejected: ${e.javaClass.simpleName}: ${e.message ?: "no details"}. Switching to RGBA fallback…")
                    .apply()
            } else {
                getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                    .putString("last_result", "Frame processing error: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                    .apply()
            }
        } finally {
            image?.close()
            processing.set(false)
        }
        if (requestRgbaFallback) handler?.post { switchToRgbaFallback(source) }
    }

    private fun switchToRgbaFallback(oldReader: ImageReader) {
        if (activeImageFormat != ImageFormat.YUV_420_888 || reader !== oldReader) return
        try {
            val replacement = createCaptureReader(captureWidth, captureHeight, PixelFormat.RGBA_8888)
            // Preserve the single MediaProjection virtual display; Android 14+ limits
            // each projection token to one createVirtualDisplay() call.
            virtualDisplay?.setSurface(replacement.surface)
                ?: throw IllegalStateException("Virtual display is unavailable")
            reader = replacement
            activeImageFormat = PixelFormat.RGBA_8888
            consecutiveBlankFrames = 0
            oldReader.setOnImageAvailableListener(null, null)
            oldReader.close()
            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                .putString("last_result", "YUV unsupported on this capture path; switched the existing display to RGBA_8888.")
                .apply()
        } catch (e: Exception) {
            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                .putString("last_result", "RGBA fallback failed: ${e.javaClass.simpleName}: ${e.message ?: "no details"}. Capture cannot continue.")
                .putBoolean("capture_running", false).apply()
            stopSelf()
        }
    }

    private fun formatName(format: Int): String = when (format) {
        ImageFormat.YUV_420_888 -> "YUV_420_888"
        PixelFormat.RGBA_8888 -> "RGBA_8888"
        else -> "format_${format}"
    }

    private fun sampleImage(image: Image): FrameSample {
        val crop = image.cropRect
        val width = crop.width()
        val height = crop.height()
        require(width > 0 && height > 0) { "Empty image crop: ${crop}" }
        val step = FrameSampling.step(width, height)
        val gridW = (width + step - 1) / step
        val gridH = (height + step - 1) / step
        val rgba = ByteArray(gridW * gridH * 4)
        var sampled = 0
        var minChannel = 255
        var maxChannel = 0
        var minAlpha = 255
        var maxAlpha = 0
        var rawYMin = 255
        var rawYMax = 0
        var rawUMin = 255
        var rawUMax = 0
        var rawVMin = 255
        var rawVMax = 0
        val format = image.format
        val formatSummary: String

        if (format == PixelFormat.RGBA_8888) {
            val planes = image.planes
            require(planes.size == 1) { "RGBA_8888 expected 1 plane, received ${planes.size}" }
            val plane = planes[0]
            val buffer = plane.buffer.duplicate()
            val base = buffer.position()
            val limit = buffer.limit()
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            formatSummary = "format=RGBA_8888 planes=1 pixelStride=${pixelStride} rowStride=${rowStride} buffer=${base}..${limit} timestampNs=${image.timestamp} crop=${crop.left},${crop.top},${width}x${height}"
            for (gy in 0 until gridH) {
                val y = min(height - 1, gy * step + step / 2) + crop.top
                for (gx in 0 until gridW) {
                    val x = min(width - 1, gx * step + step / 2) + crop.left
                    val offset = base + y * rowStride + x * pixelStride
                    if (offset < base || offset + 3 >= limit) continue
                    val r = buffer.get(offset).toInt() and 255
                    val g = buffer.get(offset + 1).toInt() and 255
                    val b = buffer.get(offset + 2).toInt() and 255
                    val a = buffer.get(offset + 3).toInt() and 255
                    val i = (gy * gridW + gx) * 4
                    rgba[i] = r.toByte(); rgba[i + 1] = g.toByte()
                    rgba[i + 2] = b.toByte(); rgba[i + 3] = 0xFF.toByte()
                    sampled++
                    minChannel = min(minChannel, min(r, min(g, b)))
                    maxChannel = max(maxChannel, max(r, max(g, b)))
                    minAlpha = min(minAlpha, a); maxAlpha = max(maxAlpha, a)
                }
            }
        } else if (format == ImageFormat.YUV_420_888) {
            val planes = image.planes
            require(planes.size == 3) { "YUV_420_888 expected 3 planes, received ${planes.size}" }
            val yp = planes[0]; val up = planes[1]; val vp = planes[2]
            val yb = yp.buffer.duplicate(); val ub = up.buffer.duplicate(); val vb = vp.buffer.duplicate()
            val yBase = yb.position(); val uBase = ub.position(); val vBase = vb.position()
            val yLimit = yb.limit(); val uLimit = ub.limit(); val vLimit = vb.limit()
            val yRow = yp.rowStride; val uRow = up.rowStride; val vRow = vp.rowStride
            val yPixel = yp.pixelStride; val uPixel = up.pixelStride; val vPixel = vp.pixelStride
            formatSummary = "format=YUV_420_888 planes=3 Y(row=${yRow},pixel=${yPixel},buf=${yBase}..${yLimit}) U(row=${uRow},pixel=${uPixel},buf=${uBase}..${uLimit}) V(row=${vRow},pixel=${vPixel},buf=${vBase}..${vLimit}) timestampNs=${image.timestamp} crop=${crop.left},${crop.top},${width}x${height}"
            for (gy in 0 until gridH) {
                val y = min(height - 1, gy * step + step / 2) + crop.top
                for (gx in 0 until gridW) {
                    val x = min(width - 1, gx * step + step / 2) + crop.left
                    val yi = yBase + y * yRow + x * yPixel
                    val ui = uBase + (y / 2) * uRow + (x / 2) * uPixel
                    val vi = vBase + (y / 2) * vRow + (x / 2) * vPixel
                    if (yi < yBase || yi >= yLimit || ui < uBase || ui >= uLimit || vi < vBase || vi >= vLimit) continue
                    val yy = yb.get(yi).toInt() and 255
                    val uu = ub.get(ui).toInt() and 255
                    val vv = vb.get(vi).toInt() and 255
                    rawYMin = min(rawYMin, yy); rawYMax = max(rawYMax, yy)
                    rawUMin = min(rawUMin, uu); rawUMax = max(rawUMax, uu)
                    rawVMin = min(rawVMin, vv); rawVMax = max(rawVMax, vv)
                    val packed = FramePixelConverter.yuvToRgbPacked(yy, uu, vv)
                    val r = (packed shr 16) and 255
                    val g = (packed shr 8) and 255
                    val b = packed and 255
                    val i = (gy * gridW + gx) * 4
                    rgba[i] = r.toByte(); rgba[i + 1] = g.toByte()
                    rgba[i + 2] = b.toByte(); rgba[i + 3] = 0xFF.toByte()
                    sampled++
                    minChannel = min(minChannel, min(r, min(g, b)))
                    maxChannel = max(maxChannel, max(r, max(g, b)))
                }
            }
        } else {
            throw UnsupportedOperationException("Unexpected Image format: ${formatName(image.format)}")
        }
        val rawSummary = if (format == ImageFormat.YUV_420_888) {
            " rawYUV=Y(${if (sampled == 0) 0 else rawYMin}..${rawYMax}),U(${if (sampled == 0) 0 else rawUMin}..${rawUMax}),V(${if (sampled == 0) 0 else rawVMin}..${rawVMax})"
        } else ""
        return FrameSample(width, height, gridW, gridH, rgba, sampled,
            if (sampled == 0) 0 else minChannel, maxChannel, minAlpha, maxAlpha,
            formatSummary + rawSummary,
            if (sampled == 0 || format != ImageFormat.YUV_420_888) 0 else rawYMin,
            rawYMax, rawUMin, rawUMax, rawVMin, rawVMax)
    }

    // Detect compact, near-circular solid-white regions independently of table colour.
    private fun detectWhiteBallCandidates(image: Image): String {
        val sample = sampleImage(image)
        val allZeroYuvPlanes = image.format == ImageFormat.YUV_420_888 &&
            sample.rawYMax == 0 && sample.rawUMax == 0 && sample.rawVMax == 0
        lastFrameBlank = sample.sampled == 0 || sample.maxChannel == 0 || allZeroYuvPlanes
        val width = sample.width
        val height = sample.height
        val gridW = sample.gridWidth
        val gridH = sample.gridHeight
        val rgbaFrame = sample.rgba
        val sampled = sample.sampled
        val minChannel = sample.minChannel
        val maxChannel = sample.maxChannel
        val minAlpha = sample.minAlpha
        val maxAlpha = sample.maxAlpha
        val formatSummary = sample.formatSummary
        val step = FrameSampling.step(width, height)
        val white = BooleanArray(gridW * gridH)
        val shaft = BooleanArray(gridW * gridH)
        for (i in white.indices) {
            val offset = i * 4
            val r = rgbaFrame[offset].toInt() and 255
            val g = rgbaFrame[offset + 1].toInt() and 255
            val b = rgbaFrame[offset + 2].toInt() and 255
            val brightest = max(r, max(g, b))
            val darkest = min(r, min(g, b))
            white[i] = r >= 170 && g >= 170 && b >= 165 && brightest - darkest <= 48
            val woodTone = r > g * 1.08 && g > b * 1.03 && r in 70..220 && g in 45..190
            val neutralShaft = brightest in 85..225 && brightest - darkest <= 36
            shaft[i] = woodTone || neutralShaft
        }
        if (sampled == 0 || maxChannel == 0 || allZeroYuvPlanes) {
            ballTemporalTracker.reset()
            cueLineTemporalTracker.reset()
            getSharedPreferences("poolguide", MODE_PRIVATE).edit().putBoolean("overlay_valid", false).apply()
            return "Live frame OK (${image.width}x${image.height}); ${formatSummary}; sampled=${sampled} RGB=${minChannel}..${maxChannel} alpha=${minAlpha}..${maxAlpha}. Captured pixels are blank/zero; vision detection paused."
        }
        val rawCvResult = try { openCvVision.detect(rgbaFrame, gridW, gridH) } catch (_: Exception) { null }
        val tableConfirmed = tableDetectionGate.update(rawCvResult?.corners)
        if (!tableConfirmed) {
            ballTemporalTracker.reset()
            cueLineTemporalTracker.reset()
            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                .putBoolean("overlay_valid", false)
                .putString("overlay_segments", "")
                .apply()
            val reason = if (rawCvResult == null) openCvVision.lastFailureReason
                else "Table quadrilateral seen; confirming same table across 3 consecutive frames."
            return "Live frame OK (${width}x${height})\n${formatSummary}\nPOOL TABLE NOT CONFIRMED\nWhite-ball candidates: paused\n${reason}\nWaiting for the 8 Ball Pool table. Keep the full table visible; table colour is not restricted."
        }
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
                (liveShot?.let { " Live geometry: " + it.event + "; target=" + (it.targetBall ?: "none") + "; pocket=" + (it.pocket ?: "none") + "; plan=" + it.note + "." } ?: " Live shot geometry: waiting for a stable cue-axis and table detection.")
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
            "Live frame OK (${width}x${height})\n${formatSummary}\nWhite-ball candidates: 0\n${cvSummary}\nKeep the full pool table visible; detection looks for solid-white round objects, independent of table colour."
        } else {
            "Live frame OK (${width}x${height})\n${formatSummary}\nWhite-ball candidates: ${positions.size}\n${positions.joinToString("\n")}\n\nBest cue-ball candidate: x=${(candidates[bestIndex].first * 100).toInt()}%, y=${(candidates[bestIndex].second * 100).toInt()}% (white-fill score ${(candidateWhiteCoverage.getOrNull(bestIndex)?.times(100f)?.toInt() ?: 0)}%, rank score ${(candidateScores.getOrNull(bestIndex)?.times(100f)?.toInt() ?: 0)}%; not confirmed)." + "\n\n$cvSummary" + (directionLine?.let { "\n\n$it" } ?: "\n\nCue-shaft line: no reliable proposal yet.")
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
