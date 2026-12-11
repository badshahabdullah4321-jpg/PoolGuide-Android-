package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TableCalibrationTest {
    @Test fun mapsAxisAlignedRectangleToTwoByOneTable() {
        val calibration = TableCalibration()
        assertTrue(calibration.calibrate(listOf(
            TableCalibration.Point(0.1f, 0.2f),
            TableCalibration.Point(0.9f, 0.2f),
            TableCalibration.Point(0.9f, 0.8f),
            TableCalibration.Point(0.1f, 0.8f)
        )))
        val center = calibration.map(TableCalibration.Point(0.5f, 0.5f))
        assertNotNull(center)
        assertEquals(1f, center!!.x, 0.001f)
        assertEquals(0.5f, center.y, 0.001f)
    }

    @Test fun mapsPerspectiveQuadrilateralCorners() {
        val corners = listOf(
            TableCalibration.Point(0.2f, 0.1f),
            TableCalibration.Point(0.8f, 0.2f),
            TableCalibration.Point(0.9f, 0.9f),
            TableCalibration.Point(0.1f, 0.8f)
        )
        val calibration = TableCalibration()
        assertTrue(calibration.calibrate(corners))
        val expected = listOf(
            TableCalibration.Point(0f, 0f), TableCalibration.Point(2f, 0f),
            TableCalibration.Point(2f, 1f), TableCalibration.Point(0f, 1f)
        )
        for (i in corners.indices) {
            val mapped = calibration.map(corners[i])
            assertNotNull(mapped)
            assertEquals(expected[i].x, mapped!!.x, 0.001f)
            assertEquals(expected[i].y, mapped.y, 0.001f)
        }
    }

    @Test fun inverseMappingReturnsPerspectiveScreenPoint() {
        val corners = listOf(
            TableCalibration.Point(0.2f, 0.1f),
            TableCalibration.Point(0.8f, 0.2f),
            TableCalibration.Point(0.9f, 0.9f),
            TableCalibration.Point(0.1f, 0.8f)
        )
        val calibration = TableCalibration()
        assertTrue(calibration.calibrate(corners))
        val screen = TableCalibration.Point(0.43f, 0.56f)
        val table = calibration.map(screen)
        assertNotNull(table)
        val restored = calibration.unmap(table!!)
        assertNotNull(restored)
        assertEquals(screen.x, restored!!.x, 0.001f)
        assertEquals(screen.y, restored.y, 0.001f)
    }

    @Test fun rejectsDegenerateCorners() {
        val calibration = TableCalibration()
        assertFalse(calibration.calibrate(List(4) { TableCalibration.Point(0.5f, 0.5f) }))
    }
}
