package com.poolguide

/** Converts capture-space vectors (both axes measured per screen-width unit)
 * into physical screen-pixel vectors for the transparent overlay. */
object OverlayCoordinateMapper {
    data class Vector(val x: Float, val y: Float)

    fun toScreenPixels(dx: Float, dy: Float, width: Int, height: Int): Vector? {
        if (width <= 0 || height <= 0 || !dx.isFinite() || !dy.isFinite()) return null
        return Vector(dx, dy * width.toFloat() / height.toFloat())
    }
}
