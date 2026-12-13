package com.bajao.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

class Equalizer(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setBarColor(color: Int) {
        paint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bars = 4
        val gap = width / (bars * 3f + 1)
        val barWidth = gap * 2
        val radius = barWidth / 2
        for (i in 0 until bars) {
            val wave = (sin(2 * PI * (phase + i * 0.27)) + 1) / 2
            val h = height * (0.25f + 0.75f * wave.toFloat())
            val left = gap + i * (barWidth + gap)
            canvas.drawRoundRect(left, height - h, left + barWidth, height.toFloat(), radius, radius, paint)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) animator.start() else animator.cancel()
    }
}
