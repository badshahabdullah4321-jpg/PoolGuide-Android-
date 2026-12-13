package com.poolguide

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader

@RunWith(AndroidJUnit4::class)
class OpenCvTableVisionInstrumentedTest {
    @Before
    fun loadOpenCv() {
        assertTrue("OpenCV native runtime must load on device/emulator", OpenCVLoader.initLocal())
    }

    @Test
    fun detectsBallsAndPlainWhiteCueAcrossDifferentTableColours() {
        val feltColours = listOf(
            intArrayOf(28, 105, 58),   // green
            intArrayOf(35, 78, 142),   // blue
            intArrayOf(92, 92, 98),    // grey
            intArrayOf(118, 45, 104)   // magenta
        )
        for (felt in feltColours) {
            val width = 500
            val height = 240
            val pixels = ByteArray(width * height * 4)
            fill(pixels, width, height, 0, 0, width - 1, height - 1, 24, 24, 27)
            // Table bed with a contrasting rail/boundary; the detector must not
            // use the felt hue to identify the table.
            fill(pixels, width, height, 42, 24, 457, 215, 72, 54, 38)
            fill(pixels, width, height, 49, 31, 450, 208, felt[0], felt[1], felt[2])
            // Six dark pocket mouths are visual evidence, while their coordinates
            // are still constrained by the detected table geometry.
            val pockets = listOf(
                49 to 31, 250 to 31, 450 to 31,
                49 to 208, 250 to 208, 450 to 208
            )
            pockets.forEach { circle(pixels, width, height, it.first, it.second, 9, 15, 15, 17) }
            // A wooden cue shaft ends at the plain-white cue ball. The stick
            // line is drawn first so the ball occludes its tip as in gameplay.
            line(pixels, width, height, 90, 118, 135, 118, 5, 205, 150, 90)
            // Plain-white cue ball plus two differently coloured object balls.
            circle(pixels, width, height, 145, 118, 10, 245, 245, 242)
            circle(pixels, width, height, 235, 118, 10, 205, 48, 48)
            circle(pixels, width, height, 325, 154, 10, 45, 92, 210)
            // A real object ball can sit close to a pocket; it must not be
            // discarded merely because it is near the expected pocket centre.
            circle(pixels, width, height, 65, 46, 7, 220, 180, 45)

            val result = OpenCvTableVision().detect(pixels, width, height)
            assertNotNull("Table quadrilateral should be detected for felt RGB=${felt.contentToString()}", result)
            assertTrue("Four table corners required", result!!.corners.size == 4)
            assertTrue("Six pocket positions required", result.pockets.size == 6)
            assertTrue("Six pocket confidence values required", result.pocketConfidence.size == 6)
            assertTrue("Visible dark pocket mouths should produce usable evidence for all six pockets: ${result.pocketConfidence}", result.pocketConfidence.all { it >= 0.18f })
            // The dark-region centroid must move estimated pocket points inward,
            // not toward the black screen background outside the table.
            assertTrue("Top-left pocket should refine inward", result.pockets[0].x > result.corners[0].x && result.pockets[0].y > result.corners[0].y)
            assertTrue("Top-middle pocket should refine inward", result.pockets[1].y > (result.corners[0].y + result.corners[1].y) / 2f)
            assertTrue("At least three ball circles should be found for felt RGB=${felt.contentToString()}", result.balls.size >= 3)
            assertTrue("Ball near the top-left pocket should remain visible", result.balls.any {
                kotlin.math.hypot((it.center.x - 0.13f).toDouble(), (it.center.y - 0.192f).toDouble()) < 0.025
            })
            assertNotNull("Plain-white cue ball should be classified for felt RGB=${felt.contentToString()}", result.cueBall)
            assertNotNull("Cue-stick edge line should be detected for felt RGB=${felt.contentToString()}", result.cueLineAngle)
            val cueAngle = result.cueLineAngle!!.toFloat()
            assertTrue("Cue line should point along the stick axis", cueAngle < 12f || cueAngle > 348f)
            assertTrue("Cue line should carry useful confidence", result.cueLineConfidence >= 0.55f)
        }
    }


    @Test
    fun doesNotTreatTableGeometryAloneAsConfirmedPocketEvidence() {
        val width = 500
        val height = 240
        val pixels = ByteArray(width * height * 4)
        fill(pixels, width, height, 0, 0, width - 1, height - 1, 24, 24, 27)
        // Bright enough rails and felt, with no dark pocket mouths. The detector
        // may still estimate six geometric pocket positions, but must not give
        // them confidence that would permit shot planning.
        fill(pixels, width, height, 42, 24, 457, 215, 135, 95, 55)
        fill(pixels, width, height, 49, 31, 450, 208, 35, 130, 70)

        val result = OpenCvTableVision().detect(pixels, width, height)
        assertNotNull("Table quadrilateral should be detected without pocket holes", result)
        assertTrue("Six geometric pocket estimates are returned", result!!.pockets.size == 6)
        assertTrue("Six pocket evidence scores are returned", result.pocketConfidence.size == 6)
        assertTrue(
            "No dark pocket mouths means no pocket should pass the shot-planning confidence gate: ${result.pocketConfidence}",
            result.pocketConfidence.all { it < 0.18f }
        )
    }

    @Test
    fun detectsTableFromDiscontinuousRailLinesWhenNoClosedContourExists() {
        val width = 500
        val height = 240
        val pixels = ByteArray(width * height * 4)
        fill(pixels, width, height, 0, 0, width - 1, height - 1, 18, 18, 22)
        // Four rails are intentionally broken into separated segments. This
        // prevents a closed contour while leaving enough straight-line evidence
        // for the Hough/RANSAC-style geometric fallback.
        val segments = listOf(
            intArrayOf(35, 25, 155, 25), intArrayOf(185, 25, 315, 25), intArrayOf(345, 25, 465, 25),
            intArrayOf(35, 215, 155, 215), intArrayOf(185, 215, 315, 215), intArrayOf(345, 215, 465, 215),
            intArrayOf(35, 25, 35, 105), intArrayOf(35, 135, 35, 215),
            intArrayOf(465, 25, 465, 105), intArrayOf(465, 135, 465, 215)
        )
        segments.forEach { line(pixels, width, height, it[0], it[1], it[2], it[3], 3, 225, 225, 225) }

        val result = OpenCvTableVision().detect(pixels, width, height)
        assertNotNull("Discontinuous rails should still localize the table", result)
        assertTrue("Four corners must be returned", result!!.corners.size == 4)
        val xs = result.corners.map { it.x }
        val ys = result.corners.map { it.y }
        assertTrue("Detected table should span most of the synthetic frame", xs.maxOrNull()!! - xs.minOrNull()!! > 0.70f)
        assertTrue("Detected table should have meaningful height", ys.maxOrNull()!! - ys.minOrNull()!! > 0.55f)
    }

    private fun fill(
        data: ByteArray, width: Int, height: Int,
        left: Int, top: Int, right: Int, bottom: Int,
        red: Int, green: Int, blue: Int
    ) {
        for (y in top.coerceAtLeast(0)..bottom.coerceAtMost(height - 1)) {
            for (x in left.coerceAtLeast(0)..right.coerceAtMost(width - 1)) {
                val i = (y * width + x) * 4
                data[i] = red.toByte()
                data[i + 1] = green.toByte()
                data[i + 2] = blue.toByte()
                data[i + 3] = 0xFF.toByte()
            }
        }
    }

    private fun line(
        data: ByteArray, width: Int, height: Int,
        x1: Int, y1: Int, x2: Int, y2: Int, thickness: Int,
        red: Int, green: Int, blue: Int
    ) {
        val steps = maxOf(kotlin.math.abs(x2 - x1), kotlin.math.abs(y2 - y1)).coerceAtLeast(1)
        for (i in 0..steps) {
            val x = x1 + (x2 - x1) * i / steps
            val y = y1 + (y2 - y1) * i / steps
            circle(data, width, height, x, y, thickness / 2, red, green, blue)
        }
    }

    private fun circle(
        data: ByteArray, width: Int, height: Int,
        cx: Int, cy: Int, radius: Int,
        red: Int, green: Int, blue: Int
    ) {
        for (y in (cy - radius).coerceAtLeast(0)..(cy + radius).coerceAtMost(height - 1)) {
            for (x in (cx - radius).coerceAtLeast(0)..(cx + radius).coerceAtMost(width - 1)) {
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > radius * radius) continue
                val i = (y * width + x) * 4
                data[i] = red.toByte()
                data[i + 1] = green.toByte()
                data[i + 2] = blue.toByte()
                data[i + 3] = 0xFF.toByte()
            }
        }
    }
}
