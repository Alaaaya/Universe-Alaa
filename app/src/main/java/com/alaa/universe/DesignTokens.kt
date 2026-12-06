package com.alaa.universe

/** Design tokens for the 1920x1080 design space, scaled by Stage.scale: 8px grid, safe frame, gutter, radii, strokes, type scale. */
object DesignTokens {
    const val GRID = 8
    const val SAFE_X = 96
    const val SAFE_Y = 54
    const val GUTTER = 24
    const val R_S = 12
    const val R_M = 18
    const val R_L = 24
    const val STROKE_IDLE = 2
    const val STROKE_FOCUS = 4
    val TYPE = intArrayOf(20, 24, 28, 36, 48, 64)
    fun px(design: Int, scale: Float) = (design * scale).toInt()
}
