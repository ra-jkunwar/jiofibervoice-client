package com.example.jiofibervoice.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Tactile convex optical glass sphere drawable for primary telephony actions
 * (Call, Answer, Hangup, Decline). Renders ambient glow halo, multi-stop lit body,
 * and razor-thin top-rim specular sheen without relying on flat XML ovals.
 */
class OpticalOrbDrawable(
    private val topColor: Int,
    private val coreColor: Int,
    private val bottomColor: Int,
    private val glowColor: Int
) : Drawable() {

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
    }

    private var cx = 0f
    private var cy = 0f
    private var orbR = 0f
    private var alphaVal = 255

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return

        cx = bounds.centerX().toFloat()
        cy = bounds.centerY().toFloat() - h * 0.02f
        val minDim = minOf(w, h)
        orbR = minDim * 0.42f
        val glowR = minDim * 0.50f

        glowPaint.shader = RadialGradient(
            cx,
            cy + orbR * 0.14f,
            glowR,
            intArrayOf(
                Color.argb(110, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                Color.argb(38, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.55f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )

        bodyPaint.shader = RadialGradient(
            cx - orbR * 0.28f,
            cy - orbR * 0.34f,
            orbR * 1.45f,
            intArrayOf(topColor, coreColor, bottomColor),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        sheenPaint.shader = RadialGradient(
            cx,
            cy - orbR * 0.56f,
            orbR * 0.72f,
            intArrayOf(Color.argb(95, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        rimPaint.shader = LinearGradient(
            cx,
            cy - orbR,
            cx,
            cy + orbR,
            intArrayOf(Color.argb(120, 255, 255, 255), Color.argb(10, 255, 255, 255), Color.argb(45, 0, 0, 0)),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (orbR <= 0f) return
        canvas.drawCircle(cx, cy + orbR * 0.14f, orbR * 1.19f, glowPaint)
        canvas.drawCircle(cx, cy, orbR, bodyPaint)
        canvas.save()
        canvas.drawCircle(cx, cy, orbR, sheenPaint)
        canvas.restore()
        canvas.drawCircle(cx, cy, orbR - 1.1f, rimPaint)
    }

    override fun setAlpha(alpha: Int) {
        alphaVal = alpha
        glowPaint.alpha = alpha
        bodyPaint.alpha = alpha
        sheenPaint.alpha = alpha
        rimPaint.alpha = alpha
        invalidateSelf()
    }

    override fun getAlpha(): Int = alphaVal

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bodyPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
