package com.streamflixreborn.streamflix.kids

import android.content.Context
import android.graphics.*
import android.view.View

internal class KidIntro(context: Context) : View(context) {
    private val colors = intArrayOf(0xffff777d.toInt(), 0xffffaf56.toInt(), 0xffffde67.toInt(),
        0xff8cefd1.toInt(), 0xff65cfff.toInt(), 0xffac96ff.toInt())
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private val arc = RectF()
    private val clock = KidIntroClock()
    private val finished = kotlinx.coroutines.CompletableDeferred<Unit>()
    suspend fun awaitEnd() = finished.await()
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        clock.pause()
        if (hasWindowFocus) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasWindowFocus() || windowVisibility != VISIBLE) return
        val phase = clock.advance(drawingTime)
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
        brush.color = colors[3]
        brush.strokeWidth = 4f
        arc.set(-13f, 142f, 13f, 168f)
        canvas.drawArc(arc, (drawingTime % 900L) * .4f, 245f, false, brush)
        val scale = .6f + .4f * (phase * 4).coerceAtMost(1f)
        canvas.scale(scale, scale)
        brush.color = colors[3]
        brush.strokeWidth = 18f
        canvas.drawLine(-29f,-39f,-29f,39f,brush)
        canvas.drawLine(-27f,4f,25f,-39f,brush)
        canvas.drawLine(-9f,-9f,31f,39f,brush)
        canvas.restore()
        if (phase == 1f && !finished.isCompleted) post { finished.complete(Unit) }
        postInvalidateOnAnimation()
    }
}
