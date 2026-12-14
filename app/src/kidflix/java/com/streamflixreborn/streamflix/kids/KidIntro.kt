package com.streamflixreborn.streamflix.kids

import android.content.Context
import android.graphics.*
import android.view.View
import androidx.core.graphics.PathParser
import kotlin.math.sin

internal class KidIntro(context: Context) : View(context) {
    // Individual outlines of the launcher wordmark, in its original coordinates.
    private val letters = arrayOf(
        "M61,70 H71 V84 L86,70 H98 L78,89 L99,109 H86 L71,94 V109 H61 Z",
        "M102,68 H112 V75 H102 Z M102,79 H112 V109 H102 Z",
        "M141,68 H150 V109 H141 V105 Q138,110 131,110 C114,110 114,78 131,78 Q137,78 141,83 Z M134,85 C126,85 126,103 134,103 C143,103 143,85 134,85 Z",
        "M160,70 H187 V77 H170 V86 H186 V93 H170 V109 H160 Z",
        "M196,68 H206 V109 H196 Z",
        "M214,68 H224 V75 H214 Z M214,79 H224 V109 H214 Z",
        "M230,79 H241 L247,88 L253,79 H263 L252,94 L263,109 H252 L246,100 L240,109 H230 L241,94 Z"
    ).map { requireNotNull(PathParser.createPathFromPathData(it)).apply { fillType = Path.FillType.EVEN_ODD } }
    private val centers = floatArrayOf(80f,107f,134f,173f,201f,219f,246f)
    private val mint = 0xff8cefd1.toInt()
    private val colors = intArrayOf(0xffff657b.toInt(),0xffffa551.toInt(),0xffffdf62.toInt(),
        0xff69eea1.toInt(),0xff51dffa.toInt(),0xff849aff.toInt(),0xffd28aff.toInt())
    private val fills = colors.map {
        LinearGradient(-12f, -4f, 12f, 4f, intArrayOf(it, Color.WHITE, mint),
            floatArrayOf(0f,.56f,1f), Shader.TileMode.CLAMP)
    }
    // Both ends match the settled letter so the moving highlight wraps seamlessly.
    private val highlights = colors.map {
        LinearGradient(-20f, -7f, 20f, 7f, intArrayOf(it, Color.WHITE, it),
            null, Shader.TileMode.CLAMP)
    }
    private val shift = Matrix()
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val spinner = RectF(-4f, 39f, 4f, 47f)
    private val clock = KidIntroClock()
    private val finished = kotlinx.coroutines.CompletableDeferred<Unit>()
    suspend fun awaitEnd() = finished.await()

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        clock.pause()
        if (hasWindowFocus) invalidate()
    }

    private fun ease(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasWindowFocus() || windowVisibility != VISIBLE) return
        val t = clock.advance(drawingTime)
        val unit = minOf(width / 380f, height / 190f)
        canvas.save()
        canvas.translate(width * .5f, height * .46f)
        canvas.scale(unit, unit)
        brush.style = Paint.Style.FILL
        val spread = ease((t - .12f) / .36f)
        val loop = clock.loadingWave
        val shaders = if (loop < 0f) fills else highlights
        val wave = if (loop >= 0f) 30f + 264f * loop else 26f + 275f * ((t - .34f) / .61f).coerceIn(0f, 1f)
        for (i in letters.indices) {
            val x = centers[i]
            val enter = if (i == 0) ease(t / .18f) else ease((t - .22f - .052f * i) / .18f)
            if (enter == 0f) continue
            val lift = sin(Math.PI * ((wave - x + 32f) / 64f).coerceIn(0f, 1f)).toFloat()
            val scale = if (i == 0) .3f + .88f * enter - .18f * spread else .65f + .35f * enter
            canvas.save()
            canvas.translate(if (i == 0) -82f * spread else x - 162f, 7f * (1f - enter) - 1.5f * lift)
            canvas.scale(scale, scale)
            canvas.translate(-x, -89f)
            shift.setTranslate(wave, 89f)
            shaders[i].setLocalMatrix(shift)
            brush.shader = shaders[i]
            brush.alpha = (255 * enter).toInt()
            canvas.drawPath(letters[i], brush)
            canvas.restore()
        }
        brush.shader = null
        brush.color = mint
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = 1.5f
        canvas.drawArc(spinner, (drawingTime % 1800L) * .2f, 245f, false, brush)
        canvas.restore()
        if (t == 1f && !finished.isCompleted) post { finished.complete(Unit) }
        postInvalidateOnAnimation()
    }
}
