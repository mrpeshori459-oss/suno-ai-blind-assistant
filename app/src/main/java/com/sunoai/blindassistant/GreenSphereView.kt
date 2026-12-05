package com.sunoai.blindassistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GreenSphereView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var phase = 0f
    private var isListening = false
    private var alertColor: Int? = null

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#1422543B")
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#22C55E")
    }

    private val animator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
        duration = 4800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        animator.start()
    }

    fun setListeningState(listening: Boolean) {
        isListening = listening
        animator.duration = if (listening) 1100L else 4800L
        if (!animator.isRunning) animator.start()
        invalidate()
    }

    fun triggerAlertFlash(colorHex: String) {
        alertColor = Color.parseColor(colorHex)
        invalidate()
        postDelayed({
            alertColor = null
            invalidate()
        }, 280L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = (minOf(width, height) * 0.24f) * (if (isListening) 1.08f + 0.06f * sin(phase * 3f) else 1.0f + 0.02f * sin(phase))

        val activeDotColor = alertColor ?: if (isListening) Color.parseColor("#4ADE80") else Color.parseColor("#22C55E")
        dotPaint.color = activeDotColor
        glowPaint.color = alertColor ?: if (isListening) Color.parseColor("#2822C55E") else Color.parseColor("#1415803D")

        canvas.drawCircle(cx, cy, baseRadius * 1.25f, glowPaint)

        val rings = 5
        for (r in 1..rings) {
            val ringRadius = baseRadius * (r / rings.toFloat())
            val dotsInRing = r * 7
            for (i in 0 until dotsInRing) {
                val angle = (2.0 * PI * i / dotsInRing) + phase * (if (r % 2 == 0) 0.45f else -0.35f)
                val wobble = 1f + (if (isListening) 0.12f else 0.04f) * sin(angle * 3f + phase * 2f)
                val x = cx + (ringRadius * wobble * cos(angle)).toFloat()
                val y = cy + (ringRadius * wobble * sin(angle)).toFloat()
                val dotSize = if (isListening) 4.2f else 3.2f
                canvas.drawCircle(x, y, dotSize, dotPaint)
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator.cancel()
    }
}
