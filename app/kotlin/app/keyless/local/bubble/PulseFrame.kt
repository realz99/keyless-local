package app.keyless.local.bubble

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import app.keyless.local.data.Settings
import kotlin.math.PI
import kotlin.math.sin

/** The ring lives inside the overlay margins. No extra windows, timers or input regions. */
class PulseFrame(context:Context):FrameLayout(context) {
    private val density=resources.displayMetrics.density
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE }
    private var since=0L
    private var mode=0
    private var amplitude=0f
    var badge:View?=null
    var level=0f
    fun start(processing:Boolean) {
        mode=if(processing) 2 else 1
        since=SystemClock.uptimeMillis()
        amplitude=0f; level=0f; invalidate()
    }
    fun flash(success:Boolean) {
        mode=if(success) 3 else 4
        since=SystemClock.uptimeMillis()
        invalidate()
    }
    fun stop(){
        mode=0
        badge?.let { it.scaleX=1f; it.scaleY=1f }
        invalidate()
    }
    override fun onDetachedFromWindow(){stop();super.onDetachedFromWindow()}
    override fun dispatchDraw(canvas:Canvas) {
        val elapsed=SystemClock.uptimeMillis()-since
        if(mode>=3 && elapsed>=650) mode=0
        if(mode!=0 && Settings.pulse && ValueAnimator.areAnimatorsEnabled()) {
            var body:View?=null
            for(i in 0 until childCount) if(getChildAt(i).visibility==View.VISIBLE){body=getChildAt(i);break}
            if(body!=null){
                val period=if(mode==2) 1900f else 1250f
                val phase=(elapsed*Settings.speed/100f/period)%1f
                val strength=Settings.intensity/100f
                amplitude+=.23f*(level-amplitude)
                if(mode in 1..2) badge?.let {
                    val swell=.5f+.5f*sin(phase*2*PI).toFloat()
                    val scale=1f+strength*(if(mode==2) .18f*swell else .12f*swell+.24f*amplitude)
                    it.scaleX=scale
                    it.scaleY=scale
                }
                val margin=minOf(body.left,body.top,width-body.right,height-body.bottom).toFloat().coerceAtLeast(0f)
                paint.strokeWidth=1.6f*density
                paint.color=when(mode){3->0xff22c55e.toInt();4->0xffef4444.toInt();else->Settings.recordColor}
                fun ring(v:Float,a:Float){
                    val offset=(margin-paint.strokeWidth/2).coerceAtLeast(0f)*v
                    val radius=body.height/2f+offset
                    paint.alpha=(255*strength*a).toInt().coerceIn(0,255)
                    canvas.drawRoundRect(body.left-offset,body.top-offset,body.right+offset,body.bottom+offset,radius,radius,paint)
                }
                when(mode){
                    1 -> for(n in 0..1) {
                        val i=(phase+n*.5f)%1f
                        ring(i*(.72f+.28f*amplitude), (1-i)*(.65f+.35f*amplitude))
                    }
                    2 -> {
                        val breath=.5f+.5f*sin(phase*2*PI).toFloat()
                        ring(.2f+.75f*breath,.3f+.65f*breath)
                    }
                    else -> { val v=elapsed/650f;ring(.15f+.85f*v,1-v) }
                }
                postInvalidateOnAnimation()
            }
        }
        super.dispatchDraw(canvas)
    }
}
