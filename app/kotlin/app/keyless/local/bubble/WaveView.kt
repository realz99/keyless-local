package app.keyless.local.bubble

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/** The sound level as bars that travel left while listening, and a soft ripple while the text is being written. */
class WaveView(c: Context) : View(c) {
    enum class Mode { OFF, LISTENING, WORKING }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val levels = FloatArray(BARS)
    private var last = 0L

    var mode = Mode.OFF
        set(v) {
            if (v == Mode.LISTENING) levels.fill(0f)
            field = v
            invalidate()
        }

    fun push(v: Float) {
        System.arraycopy(levels, 1, levels, 0, BARS - 1)
        levels[BARS - 1] = v
        last = SystemClock.uptimeMillis()
        if (mode == Mode.LISTENING) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == Mode.OFF) return
        val step = width.toFloat() / BARS
        val thick = step * .5f
        val room = height - thick
        val t = SystemClock.uptimeMillis()
        // Pieces come 20 times a second; between them the bars glide.
        val glide = if (mode == Mode.LISTENING) ((t - last) / 50f).coerceIn(0f, 1f) else 0f
        paint.strokeWidth = thick
        for (i in 0 until BARS) {
            val x = step * (i + .5f + (1 - glide) * if (mode == Mode.LISTENING) 1 else 0)
            val v = if (mode == Mode.LISTENING) levels[i] else .18f + .16f * sin(t / 160.0 - i * 2 * PI / BARS * 1.5).toFloat()
            val h = room * v / 2
            paint.color = if (mode == Mode.LISTENING) app.keyless.local.data.Settings.recordColor.let { if(android.graphics.Color.luminance(it)<.1f) -1 else it } else 0xFFFFFFFF.toInt()
            paint.alpha = if (mode == Mode.LISTENING) 90 + 165 * i / BARS else 200
            if (x < width) canvas.drawLine(x, height / 2f - h, x, height / 2f + h + .01f, paint)
        }
        postInvalidateOnAnimation()
    }

    private companion object {
        const val BARS = 22
    }
}
