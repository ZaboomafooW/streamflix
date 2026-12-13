package com.streamflixreborn.streamflix.kids

import android.content.Context
import android.graphics.*
import android.view.View
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.animation.ValueAnimator

internal class KidIntro(context: Context) : FrameLayout(context) {
    private val colors = intArrayOf(0xffff777d.toInt(), 0xffffaf56.toInt(), 0xffffde67.toInt(),
        0xff8cefd1.toInt(), 0xff65cfff.toInt(), 0xffac96ff.toInt())
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private val arc = RectF()
    private var phase = 0f
    private val finished = kotlinx.coroutines.CompletableDeferred<Unit>()
    suspend fun awaitEnd() = finished.await()
    private val motion = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) { finished.complete(Unit) }
        })
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }
    init {
        setWillNotDraw(false)
        val size = (32 * resources.displayMetrics.density).toInt()
        addView(ProgressBar(context).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(colors[3])
        }, LayoutParams(size, size, Gravity.CENTER).apply { topMargin = size * 4 })
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); motion.start() }
    override fun onDetachedFromWindow() { motion.cancel(); super.onDetachedFromWindow() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val unit = minOf(width, height) / 500f
        canvas.save()
        canvas.translate(width / 2f, height * .46f)
        canvas.scale(unit, unit)
        val bloom = ((phase - .25f) / .75f).coerceIn(0f, 1f)
        brush.strokeWidth = 7f
        for (i in colors.indices) {
            val r = 76f + i * 10f
            arc.set(-r, -r + 22, r, r + 22)
            brush.color = colors[i]
            canvas.drawArc(arc, 270f - 90f * bloom, 180f * bloom, false, brush)
        }
        val scale = .6f + .4f * (phase * 4).coerceAtMost(1f)
        canvas.scale(scale, scale)
        brush.color = colors[3]
        brush.strokeWidth = 18f
        canvas.drawLine(-29f,-39f,-29f,39f,brush)
        canvas.drawLine(-27f,4f,25f,-39f,brush)
        canvas.drawLine(-9f,-9f,31f,39f,brush)
        canvas.restore()
    }
}
