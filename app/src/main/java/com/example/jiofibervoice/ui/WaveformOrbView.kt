package com.example.jiofibervoice.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Organic multi-wave radial voice aura rendered behind the in-call caller avatar.
 * Uses pre-allocated Path and float buffers for zero-GC 60/120Hz animation.
 */
class WaveformOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class VisualizerState { CALLING, RINGING, CONNECTED, MUTED, HELD }

    var state: VisualizerState = VisualizerState.CONNECTED
        set(value) {
            if (field != value) {
                field = value
                applyStatePalette()
                invalidate()
            }
        }

    private val pointsCount = 36
    private val xs = FloatArray(pointsCount)
    private val ys = FloatArray(pointsCount)
    private val wavePath = Path()

    private val ringPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 1.1f
    }
    private val outerGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 0.75f
        color = Color.argb(30, 255, 255, 255)
    }

    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var active = false
    private var lastFrameMs = 0L

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyStatePalette()
    }

    private fun applyStatePalette() {
        when (state) {
            VisualizerState.CONNECTED -> {
                ringPaint1.color = Color.argb(56, 24, 198, 128)
                ringPaint2.color = Color.argb(34, 120, 240, 190)
                ringStroke.color = Color.argb(120, 38, 224, 150)
            }
            VisualizerState.RINGING -> {
                ringPaint1.color = Color.argb(66, 255, 255, 255)
                ringPaint2.color = Color.argb(38, 24, 198, 128)
                ringStroke.color = Color.argb(165, 255, 255, 255)
            }
            VisualizerState.CALLING -> {
                ringPaint1.color = Color.argb(52, 245, 166, 35)
                ringPaint2.color = Color.argb(28, 255, 220, 145)
                ringStroke.color = Color.argb(130, 245, 166, 35)
            }
            VisualizerState.MUTED -> {
                ringPaint1.color = Color.argb(28, 255, 255, 255)
                ringPaint2.color = Color.argb(16, 255, 255, 255)
                ringStroke.color = Color.argb(65, 255, 255, 255)
            }
            VisualizerState.HELD -> {
                ringPaint1.color = Color.argb(36, 255, 76, 48)
                ringPaint2.color = Color.argb(18, 255, 120, 90)
                ringStroke.color = Color.argb(90, 255, 76, 48)
            }
        }
    }

    fun start() {
        if (active) return
        active = true
        animator = ValueAnimator.ofFloat(0f, (PI * 2.0).toFloat()).apply {
            duration = 6400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val now = System.currentTimeMillis()
                if (now - lastFrameMs < 33L) return@addUpdateListener // ~30fps leaves CPU headroom for HD audio
                lastFrameMs = now
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stop() {
        active = false
        animator?.cancel()
        animator = null
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxR = minOf(width, height) * 0.5f
        if (maxR <= 0f) return

        // Precision optical outer hairline guide ring
        canvas.drawCircle(cx, cy, maxR * 0.94f, outerGuidePaint)

        val amp = when (state) {
            VisualizerState.CONNECTED -> 0.068f
            VisualizerState.RINGING -> 0.095f
            VisualizerState.CALLING -> 0.048f
            VisualizerState.MUTED -> 0.016f
            VisualizerState.HELD -> 0.022f
        }

        val speedMult = when (state) {
            VisualizerState.RINGING -> 2.0f
            VisualizerState.CONNECTED -> 1.0f
            VisualizerState.CALLING -> 1.0f
            VisualizerState.MUTED -> 0.5f
            VisualizerState.HELD -> 0.5f
        }

        // Layer 1: wide soft harmonic blob
        buildOrganicLoop(cx, cy, maxR * 0.72f, maxR * amp * 1.15f, phase * speedMult, 3, 5, 0.0f)
        canvas.drawPath(wavePath, ringPaint2)

        // Layer 2: primary voice aura blob
        buildOrganicLoop(cx, cy, maxR * 0.64f, maxR * amp, -phase * 1.3f * speedMult, 4, 3, 1.1f)
        canvas.drawPath(wavePath, ringPaint1)

        // Layer 3: razor-crisp hairline wave contour
        buildOrganicLoop(cx, cy, maxR * 0.66f, maxR * amp * 0.85f, phase * 1.6f * speedMult, 3, 2, 2.3f)
        canvas.drawPath(wavePath, ringStroke)
    }

    private fun buildOrganicLoop(
        cx: Float,
        cy: Float,
        baseR: Float,
        amplitude: Float,
        t: Float,
        freqA: Int,
        freqB: Int,
        offset: Float
    ) {
        val step = (PI * 2.0 / pointsCount).toFloat()
        for (i in 0 until pointsCount) {
            val angle = i * step
            val wave = sin((angle * freqA + t + offset).toDouble()).toFloat() * 0.62f +
                cos((angle * freqB - t * 1.35f + offset).toDouble()).toFloat() * 0.38f
            val r = baseR + amplitude * wave
            xs[i] = cx + cos(angle.toDouble()).toFloat() * r
            ys[i] = cy + sin(angle.toDouble()).toFloat() * r
        }

        wavePath.reset()
        val lastIdx = pointsCount - 1
        val startMidX = (xs[lastIdx] + xs[0]) * 0.5f
        val startMidY = (ys[lastIdx] + ys[0]) * 0.5f
        wavePath.moveTo(startMidX, startMidY)

        for (i in 0 until pointsCount) {
            val next = (i + 1) % pointsCount
            val midX = (xs[i] + xs[next]) * 0.5f
            val midY = (ys[i] + ys[next]) * 0.5f
            wavePath.quadTo(xs[i], ys[i], midX, midY)
        }
        wavePath.close()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
