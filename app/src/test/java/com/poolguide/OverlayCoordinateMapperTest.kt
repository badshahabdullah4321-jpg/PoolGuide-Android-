package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayCoordinateMapperTest {
    @Test fun landscapeConvertsCommonWidthYScaleToPixels() {
        val result = OverlayCoordinateMapper.toScreenPixels(1f, 1f, 1600, 720)
        assertNotNull(result)
        assertEquals(1f, result!!.x, 0.0001f)
        assertEquals(1600f / 720f, result.y, 0.0001f)
    }

    @Test fun portraitConvertsCommonWidthYScaleToPixels() {
        val result = OverlayCoordinateMapper.toScreenPixels(1f, 1f, 720, 1600)
        assertNotNull(result)
        assertEquals(1f, result!!.x, 0.0001f)
        assertEquals(0.45f, result.y, 0.0001f)
    }

    @Test fun rejectsInvalidDimensions() {
        assertNull(OverlayCoordinateMapper.toScreenPixels(1f, 1f, 0, 720))
    }
}
