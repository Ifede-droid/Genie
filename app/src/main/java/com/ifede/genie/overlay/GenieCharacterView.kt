package com.ifede.genie.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.random.Random

/** Lightweight vector mascot with subtle idle sway and natural blinking. */
class GenieCharacterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pulse = 1f
    private var sway = 0f
    private var blinkProgress = 0f

    private val pulseAnimator = ValueAnimator.ofFloat(0.985f, 1.0f).apply {
        duration = 2100L
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    private val swayAnimator = ValueAnimator.ofFloat(-1f, 1f).apply {
        duration = 3600L
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            sway = it.animatedValue as Float
            invalidate()
        }
    }

    private val blinkAnimator = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
        duration = 145L
        addUpdateListener {
            blinkProgress = it.animatedValue as Float
            invalidate()
        }
    }

    private val blinkRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            if (!blinkAnimator.isRunning) blinkAnimator.start()
            postDelayed(this, Random.nextLong(2600L, 5200L))
        }
    }

    init {
        contentDescription = "Genie floating character. Tap for controls."
        isClickable = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!pulseAnimator.isStarted) pulseAnimator.start()
        if (!swayAnimator.isStarted) swayAnimator.start()
        removeCallbacks(blinkRunnable)
        postDelayed(blinkRunnable, 1700L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blinkRunnable)
        pulseAnimator.cancel()
        swayAnimator.cancel()
        blinkAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) * 0.43f
        val save = canvas.save()
        canvas.translate(sway * radius * 0.10f, 0f)
        canvas.rotate(sway * 1.8f, cx, cy)
        canvas.scale(pulse, pulse, cx, cy)

        paint.style = Paint.Style.FILL
        paint.color = 0x3320183D
        canvas.drawCircle(cx, cy + radius * 0.08f, radius * 1.03f, paint)

        paint.shader = RadialGradient(
            cx - radius * 0.28f, cy - radius * 0.38f, radius * 1.65f,
            intArrayOf(0xFF9A83FF.toInt(), 0xFF6545C6.toInt(), 0xFF34246F.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null

        paint.color = 0xFFF5F2FF.toInt()
        canvas.drawOval(
            cx - radius * 0.70f, cy - radius * 0.56f,
            cx + radius * 0.70f, cy + radius * 0.61f, paint
        )

        paint.color = 0xFF272044.toInt()
        val eyeY = cy - radius * 0.04f
        val eyeRadius = radius * 0.075f
        val eyeOffset = radius * 0.27f
        val eyeSave = canvas.save()
        canvas.scale(1f, (1f - blinkProgress * 0.96f).coerceAtLeast(0.04f), cx - eyeOffset, eyeY)
        canvas.drawCircle(cx - eyeOffset, eyeY, eyeRadius, paint)
        canvas.restoreToCount(eyeSave)
        val secondEyeSave = canvas.save()
        canvas.scale(1f, (1f - blinkProgress * 0.96f).coerceAtLeast(0.04f), cx + eyeOffset, eyeY)
        canvas.drawCircle(cx + eyeOffset, eyeY, eyeRadius, paint)
        canvas.restoreToCount(secondEyeSave)

        paint.color = 0xFFFFA45B.toInt()
        canvas.drawCircle(cx + radius * 0.74f, cy - radius * 0.62f, radius * 0.17f, paint)

        paint.color = 0xFF6545C6.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * 0.065f
        paint.strokeCap = Paint.Cap.ROUND
        val smile = Path().apply {
            moveTo(cx - radius * 0.15f, cy + radius * 0.23f)
            quadTo(cx, cy + radius * 0.38f, cx + radius * 0.15f, cy + radius * 0.23f)
        }
        canvas.drawPath(smile, paint)
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(save)
    }
}
