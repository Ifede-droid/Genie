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

/** Lightweight vector mascot; no image assets or network resources required. */
class GenieCharacterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pulse = 1f
    private val animator = ValueAnimator.ofFloat(0.97f, 1.0f).apply {
        duration = 1900L
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        contentDescription = "Genie floating character. Tap for controls."
        isClickable = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) * 0.43f
        val save = canvas.save()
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
        canvas.drawCircle(cx - radius * 0.27f, cy - radius * 0.04f, radius * 0.075f, paint)
        canvas.drawCircle(cx + radius * 0.27f, cy - radius * 0.04f, radius * 0.075f, paint)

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
