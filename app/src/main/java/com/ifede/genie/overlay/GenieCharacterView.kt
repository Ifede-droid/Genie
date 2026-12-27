package com.ifede.genie.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Detailed, lightweight vector sprite. All motion is drawn inside the draggable overlay. */
class GenieCharacterView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var idlePhase = 0f
    private var gaitPhase = 0f
    private var blink = 0f
    private var travelling = false
    private var facing = 1
    private var voiceState = "Idle"

    private val idleAnimator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
        duration = 4300L
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { idlePhase = it.animatedValue as Float; invalidate() }
    }
    private val gaitAnimator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
        duration = 520L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { gaitPhase = it.animatedValue as Float; invalidate() }
    }
    private val blinkAnimator = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
        duration = 155L
        addUpdateListener { blink = it.animatedValue as Float; invalidate() }
    }
    private val blinkRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            if (!blinkAnimator.isRunning) blinkAnimator.start()
            postDelayed(this, Random.nextLong(2100L, 4700L))
        }
    }

    init {
        contentDescription = "Genie animated character. Tap for controls."
        isClickable = true
    }

    fun setVoiceState(state: String) {
        voiceState = state
        contentDescription = "Genie character. Voice state: $voiceState. Tap to start or stop voice; long-press for the panel."
        invalidate()
    }

    fun setTraversal(active: Boolean, direction: Int) {
        travelling = active
        if (direction != 0) facing = if (direction < 0) -1 else 1
        if (active && isAttachedToWindow) {
            if (!gaitAnimator.isRunning) gaitAnimator.start()
        } else gaitAnimator.cancel()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!idleAnimator.isStarted) idleAnimator.start()
        removeCallbacks(blinkRunnable)
        postDelayed(blinkRunnable, 1100L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blinkRunnable)
        idleAnimator.cancel()
        gaitAnimator.cancel()
        blinkAnimator.cancel()
        super.onDetachedFromWindow()
    }

    private fun color(value: Long) { p.color = value.toInt() }
    private fun fill(value: Long) { p.style = Paint.Style.FILL; color(value); p.shader = null }
    private fun stroke(value: Long, width: Float) {
        p.style = Paint.Style.STROKE; p.strokeWidth = width
        p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        color(value); p.shader = null
    }
    private fun oval(c: Canvas, l: Float, t: Float, r: Float, b: Float, value: Long) {
        fill(value); c.drawOval(l, t, r, b, p)
    }
    private fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, value: Long, width: Float) {
        stroke(value, width); c.drawLine(x1, y1, x2, y2, p)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val unit = minOf(width, height) / 100f
        val c = canvas
        val save = c.save()
        c.translate((width - 100f * unit) / 2f, (height - 100f * unit) / 2f)
        c.scale(unit, unit)
        val breath = if (travelling) 0f else sin(idlePhase) * 1.25f
        val sway = if (travelling) 0f else sin(idlePhase * 0.5f) * 2.2f
        val step = if (travelling) sin(gaitPhase) else 0f
        val bob = if (travelling) abs(sin(gaitPhase * 2f)) * 2.3f else abs(sin(idlePhase * 2f)) * 0.7f

        // Soft violet aura and floor shadow.
        fill(0x253F25A8L); c.drawCircle(50f, 51f, 44f, p)
        fill(0x554A32A0L); c.drawOval(22f, 91f, 78f, 98f, p)
        fill(0xFF9A70FFL); c.drawOval(26f, 94f, 74f, 96f, p)

        val bodySave = c.save()
        c.translate(sway, -bob + breath)
        if (facing < 0 && travelling) {
            c.scale(-1f, 1f, 50f, 50f)
        }

        // Legs: dark tapered trousers, articulated knees, and detailed trainers.
        val legSwing = step * if (travelling) 8f else 0f
        line(c, 43f, 68f, 40f + legSwing, 86f, 0xFF171522L, 9f)
        line(c, 57f, 68f, 60f - legSwing, 86f, 0xFF171522L, 9f)
        line(c, 40f + legSwing, 83f, 38f + legSwing, 89f, 0xFF302B42L, 8f)
        line(c, 60f - legSwing, 83f, 62f - legSwing, 89f, 0xFF302B42L, 8f)
        line(c, 36f + legSwing, 90f, 46f + legSwing, 90f, 0xFFB9B4C8L, 3f)
        line(c, 56f - legSwing, 90f, 66f - legSwing, 90f, 0xFFB9B4C8L, 3f)
        line(c, 36f + legSwing, 87f, 46f + legSwing, 87f, 0xFF8B5CFFL, 2.5f)
        line(c, 56f - legSwing, 87f, 66f - legSwing, 87f, 0xFF8B5CFFL, 2.5f)
        oval(c, 31f + legSwing, 87f, 48f + legSwing, 94f, 0xFF191827L)
        oval(c, 52f - legSwing, 87f, 69f - legSwing, 94f, 0xFF191827L)
        line(c, 35f + legSwing, 92f, 44f + legSwing, 92f, 0xFFFFFFFFL, 1.4f)
        line(c, 56f - legSwing, 92f, 65f - legSwing, 92f, 0xFFFFFFFFL, 1.4f)

        // Hoodie silhouette, inner shirt and jacket panels.
        fill(0xFF171523L)
        val jacket = Path().apply {
            moveTo(35f, 31f); lineTo(25f, 38f); lineTo(28f, 66f)
            lineTo(39f, 70f); lineTo(44f, 57f); lineTo(56f, 57f)
            lineTo(61f, 70f); lineTo(73f, 66f); lineTo(75f, 38f)
            lineTo(65f, 31f); lineTo(58f, 28f); lineTo(42f, 28f); close()
        }
        c.drawPath(jacket, p)
        fill(0xFFF0EDF7L)
        c.drawRoundRect(RectF(43f, 31f, 57f, 63f), 5f, 5f, p)
        fill(0xFF242033L)
        c.drawRoundRect(RectF(39f, 30f, 44f, 64f), 2f, 2f, p)
        c.drawRoundRect(RectF(56f, 30f, 61f, 64f), 2f, 2f, p)
        line(c, 50f, 33f, 50f, 61f, 0xFFBDB5D4L, 0.8f)
        line(c, 29f, 42f, 34f, 61f, 0xFF8C55F6L, 2.3f)
        line(c, 71f, 42f, 66f, 61f, 0xFF8C55F6L, 2.3f)
        line(c, 33f, 38f, 39f, 34f, 0xFF5F4B8DL, 1.5f)
        line(c, 67f, 38f, 61f, 34f, 0xFF5F4B8DL, 1.5f)
        // Hoodie collar and emblem.
        stroke(0xFF9B70FFL, 2.2f)
        val collar = Path().apply { moveTo(40f, 29f); lineTo(50f, 38f); lineTo(60f, 29f) }
        c.drawPath(collar, p)
        fill(0xFF9C70FFL); c.drawCircle(63f, 45f, 4.2f, p)
        fill(0xFF211A37L); c.drawCircle(63f, 45f, 2.8f, p)
        fill(0xFFFFFFFFL); p.textSize = 5.2f; p.typeface = android.graphics.Typeface.create("sans-serif-black", 1)
        c.drawText("G", 61.2f, 47f, p)

        // Arms swing opposite the legs; cuffs and hands remain visible.
        val armSwing = if (travelling) step * 9f else sin(idlePhase * 0.75f) * 1.8f
        line(c, 31f, 39f, 24f - armSwing, 55f, 0xFF211D30L, 7f)
        line(c, 69f, 39f, 76f + armSwing, 55f, 0xFF211D30L, 7f)
        line(c, 24f - armSwing, 53f, 25f - armSwing, 58f, 0xFFB87955L, 4.5f)
        line(c, 76f + armSwing, 53f, 75f + armSwing, 58f, 0xFFB87955L, 4.5f)
        line(c, 23f - armSwing, 51f, 27f - armSwing, 51f, 0xFF9A70FFL, 2f)
        line(c, 73f + armSwing, 51f, 77f + armSwing, 51f, 0xFF9A70FFL, 2f)

        // Neck, face, ears, eyes, eyebrows and expressive mouth.
        fill(0xFF9A674DL); c.drawRoundRect(RectF(45f, 24f, 55f, 34f), 3f, 3f, p)
        fill(0xFFB97D5CL); c.drawOval(36f, 7f, 64f, 34f, p)
        fill(0xFF8E5B45L); c.drawOval(34f, 17f, 39f, 25f, p); c.drawOval(61f, 17f, 66f, 25f, p)
        // Hair cap with separate spikes.
        fill(0xFF171522L); c.drawOval(34f, 3f, 66f, 22f, p)
        val hair = Path().apply {
            moveTo(36f, 17f); lineTo(30f, 12f); lineTo(36f, 12f); lineTo(32f, 5f)
            lineTo(42f, 9f); lineTo(42f, 1f); lineTo(49f, 8f); lineTo(55f, 0f)
            lineTo(57f, 9f); lineTo(66f, 4f); lineTo(63f, 13f); lineTo(70f, 12f)
            lineTo(64f, 21f); lineTo(38f, 22f); close()
        }
        c.drawPath(hair, p)
        stroke(0xFF3C344FL, 1.1f)
        c.drawLine(39f, 8f, 44f, 12f, p); c.drawLine(54f, 6f, 51f, 12f, p)
        // Eyes close smoothly during blink; slight gaze follows travel direction.
        val eyeScale = (1f - blink * 0.94f).coerceAtLeast(0.06f)
        val gaze = if (travelling) facing * 0.8f else sin(idlePhase * 0.8f) * 0.6f
        fill(0xFF211827L)
        c.save(); c.scale(1f, eyeScale, 44f, 19f); c.drawOval(41.5f + gaze, 17f, 46.5f + gaze, 21f, p); c.restore()
        c.save(); c.scale(1f, eyeScale, 56f, 19f); c.drawOval(53.5f + gaze, 17f, 58.5f + gaze, 21f, p); c.restore()
        line(c, 41f, 15f, 47f, 14.5f, 0xFF30202AL, 1.2f)
        line(c, 53f, 14.5f, 59f, 15f, 0xFF30202AL, 1.2f)
        stroke(0xFF6F3F3DL, 1.1f)
        val mouth = Path().apply { moveTo(46f, 26f); quadTo(50f, 28f, 54f, 26f) }
        c.drawPath(mouth, p)
        // Small orange earpiece and purple sleeve insignia.
        fill(0xFFFFA45FL); c.drawCircle(65f, 20f, 2.2f, p)
        fill(0xFF9A70FFL); c.drawCircle(31f, 45f, 2f, p)
        c.restoreToCount(bodySave)
        val stateColor = when (voiceState) {
            "Listening" -> 0xFF39D98A.toInt()
            "Thinking" -> 0xFFFFC857.toInt()
            "Speaking" -> 0xFF62A8FF.toInt()
            else -> 0xFF9A70FF.toInt()
        }
        fill(0xFF211D30L); c.drawCircle(88f, 12f, 6f, p)
        fill(stateColor.toLong() and 0xFFFFFFFFL); c.drawCircle(88f, 12f, 3.6f, p)
        c.restoreToCount(save)
    }
}
