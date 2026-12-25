package com.example.jiofibervoice.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-friendly atmospheric light field with subtle micro-grain texture.
 * Gives flat screens the tactile depth of smoked sapphire glass or fine gallery paper.
 */
class AmbientMeshView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Mode { DIALER, INCALL }

    var mode: Mode = Mode.DIALER
        set(value) {
            if (field != value) {
                field = value
                rebuildShaders()
                invalidate()
            }
        }

    private var accentColor: Int = Color.parseColor("#18B872")
    private var secondaryColor: Int = Color.parseColor("#E84E24")
    private var phase: Float = 0f

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint2 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint3 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbMatrix1 = Matrix()
    private val orbMatrix2 = Matrix()
    private val orbMatrix3 = Matrix()

    private var grainBitmap: Bitmap? = null
    private var animator: ValueAnimator? = null
    private var running = false
    private var lastFrameMs = 0L

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        initGrainShader()
    }

    private fun isDarkMode(): Boolean {
        if (mode == Mode.INCALL) return true
        val mask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mask == Configuration.UI_MODE_NIGHT_YES
    }

    private fun initGrainShader() {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rng = Random(42)
        val pixels = IntArray(size * size)
        for (i in pixels.indices) {
            val luma = if (rng.nextBoolean()) 255 else 0
            val alpha = rng.nextInt(4, 11)
            pixels[i] = Color.argb(alpha, luma, luma, luma)
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        grainBitmap = bmp
        grainPaint.shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    fun setAccentColors(primary: Int, secondary: Int = secondaryColor) {
        accentColor = primary
        secondaryColor = secondary
        rebuildShaders()
        invalidate()
    }

    fun startAmbient() {
        if (running) return
        running = true
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = if (mode == Mode.INCALL) 14000L else 22000L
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

    fun stopAmbient() {
        running = false
        animator?.cancel()
        animator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders()
    }

    private fun rebuildShaders() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val dark = isDarkMode()
        val base = when {
            mode == Mode.INCALL -> Color.BLACK
            dark -> Color.BLACK
            else -> Color.parseColor("#FCFBFA")
        }
        basePaint.color = base

        val r1 = (w.coerceAtLeast(h)) * if (mode == Mode.INCALL) 0.58f else 0.52f
        val r2 = (w.coerceAtLeast(h)) * if (mode == Mode.INCALL) 0.48f else 0.44f
        val r3 = (w.coerceAtLeast(h)) * 0.40f

        if (mode == Mode.INCALL) {
            orbPaint1.shader = RadialGradient(
                0f, 0f, r1,
                intArrayOf(withAlpha(accentColor, 82), withAlpha(accentColor, 26), Color.TRANSPARENT),
                floatArrayOf(0f, 0.46f, 1f),
                Shader.TileMode.CLAMP
            )
            orbPaint2.shader = RadialGradient(
                0f, 0f, r2,
                intArrayOf(withAlpha(secondaryColor, 48), withAlpha(secondaryColor, 12), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            orbPaint3.shader = RadialGradient(
                0f, 0f, r3,
                intArrayOf(Color.argb(34, 245, 242, 235), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            grainPaint.alpha = 180
        } else if (dark) {
            orbPaint1.shader = RadialGradient(
                0f, 0f, r1,
                intArrayOf(Color.argb(34, 24, 184, 114), Color.argb(10, 24, 184, 114), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            orbPaint2.shader = RadialGradient(
                0f, 0f, r2,
                intArrayOf(Color.argb(26, 255, 72, 36), Color.argb(6, 255, 72, 36), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            orbPaint3.shader = RadialGradient(
                0f, 0f, r3,
                intArrayOf(Color.argb(20, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            grainPaint.alpha = 150
        } else {
            // Whisper-soft gallery daylight aura
            orbPaint1.shader = RadialGradient(
                0f, 0f, r1,
                intArrayOf(Color.argb(24, 24, 184, 114), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            orbPaint2.shader = RadialGradient(
                0f, 0f, r2,
                intArrayOf(Color.argb(18, 255, 92, 48), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            orbPaint3.shader = RadialGradient(
                0f, 0f, r3,
                intArrayOf(Color.argb(14, 18, 18, 16), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            grainPaint.alpha = 90
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRect(0f, 0f, w, h, basePaint)

        val ox1 = w * 0.50f + cos(phase.toDouble()).toFloat() * w * 0.14f
        val oy1 = (if (mode == Mode.INCALL) h * 0.28f else h * 0.78f) + sin(phase.toDouble()).toFloat() * h * 0.06f
        orbMatrix1.setTranslate(ox1, oy1)
        orbPaint1.shader?.setLocalMatrix(orbMatrix1)
        canvas.drawRect(0f, 0f, w, h, orbPaint1)

        val ox2 = w * 0.22f + sin((phase * 0.7f + 1.2f).toDouble()).toFloat() * w * 0.16f
        val oy2 = (if (mode == Mode.INCALL) h * 0.64f else h * 0.14f) + cos((phase * 0.8f).toDouble()).toFloat() * h * 0.07f
        orbMatrix2.setTranslate(ox2, oy2)
        orbPaint2.shader?.setLocalMatrix(orbMatrix2)
        canvas.drawRect(0f, 0f, w, h, orbPaint2)

        val ox3 = w * 0.82f + cos((phase * 0.6f + 2.4f).toDouble()).toFloat() * w * 0.10f
        val oy3 = h * 0.36f + sin((phase * 0.9f + 0.8f).toDouble()).toFloat() * h * 0.08f
        orbMatrix3.setTranslate(ox3, oy3)
        orbPaint3.shader?.setLocalMatrix(orbMatrix3)
        canvas.drawRect(0f, 0f, w, h, orbPaint3)

        // Ultra-subtle tactile surface grain
        canvas.drawRect(0f, 0f, w, h, grainPaint)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) startAmbient()
    }

    override fun onDetachedFromWindow() {
        stopAmbient()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            startAmbient()
        } else {
            stopAmbient()
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}
