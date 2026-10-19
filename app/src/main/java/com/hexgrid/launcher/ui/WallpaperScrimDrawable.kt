package com.hexgrid.launcher.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.hypot

/**
 * Wallpaper filter behind the grid: a flat black scrim ([flatAlpha]) plus a radial vignette that
 * is fully clear in the centre and darkens toward the corners, up to [vignetteAlpha] (0-255).
 * The gradient is rebuilt only on bounds/strength changes, never per frame.
 */
class WallpaperScrimDrawable(flatAlpha: Int, vignetteAlpha: Int) : Drawable() {

    private val flatPaint = Paint().apply { color = Color.argb(flatAlpha.coerceIn(0, 255), 0, 0, 0) }
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignetteAlpha = vignetteAlpha.coerceIn(0, 255)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (bounds.isEmpty || vignetteAlpha == 0) {
            vignettePaint.shader = null
            return
        }
        // Radius reaches the corners; the clear zone covers the inner ~third, then eases in
        val radius = hypot(bounds.width().toFloat(), bounds.height().toFloat()) / 2f
        val colors = STOP_WEIGHTS.map { Color.argb((vignetteAlpha * it).toInt(), 0, 0, 0) }.toIntArray()
        vignettePaint.shader = RadialGradient(
            bounds.exactCenterX(), bounds.exactCenterY(), radius,
            colors, STOP_POSITIONS, Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (flatPaint.alpha > 0) canvas.drawRect(bounds, flatPaint)
        if (vignettePaint.shader != null) canvas.drawRect(bounds, vignettePaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        val STOP_POSITIONS = floatArrayOf(0f, 0.35f, 0.6f, 0.82f, 1f)
        val STOP_WEIGHTS = floatArrayOf(0f, 0f, 0.35f, 0.75f, 1f)
    }
}
