package app.keyless.local.bubble

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.keyless.local.R
import app.keyless.local.data.Settings
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The button above the keyboard. Resting, it is a round mic: tap to start, hold to talk, or drag it anywhere.
 * Listening, it widens into a pill: cancel, sound level, done.
 *
 * The window hangs from its bottom corner, so it can grow without moving under the finger.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Bubble(private val service: AccessibilityService, private val listener: Listener) {
    interface Listener {
        /** Returns whether it is listening now. */
        fun onStart(): Boolean
        fun onDone()
        fun onCancel()
    }

    private val wm = service.getSystemService(WindowManager::class.java)
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val root = Root(service)
    private val params = WindowManager.LayoutParams(
        WRAP_CONTENT, WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, FLAGS, PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "Keyless Local Plus"
        setFitInsetsTypes(0)
    }

    private val stage=PulseFrame(service)
    private var appearance:List<Int>?=null
    private val mic: ImageView
    private val activeMic: ImageView
    private val pill: LinearLayout
    private val wave: WaveView
    private val time: TextView
    private val cancel: ImageView
    private val done: ImageView
    private val card: TextView
    private val noticeRow: LinearLayout
    private val noticeText: TextView
    private val noticeAction: TextView
    private var onNoticeTap: () -> Unit = {}

    private var attached = false
    private var resting = true
    private var scale = 1f
    private var slide: ValueAnimator? = null

    /** The bubble floats above this; the last known one stays while the keyboard is away. */
    var keyboardTop: Int? = null
        set(v) {
            if (v != field) {
                field = v
                reposition()
            }
        }

    val showing get() = attached

    private fun dp(v: Float) = (v * service.resources.displayMetrics.density).roundToInt()
    private fun dp(v: Int) = dp(v.toFloat())

    private fun fill(color: Int, radius: Float, stroke: Boolean = true) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        // Keeps the dark bubble visible on a dark keyboard.
        if (stroke) setStroke(dp(1), 0x33FFFFFF)
    }

    private fun icon(c: Context, res: Int, label: String, tint: Int) = ImageView(c).apply {
        setImageResource(res)
        setColorFilter(tint)
        contentDescription = label
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        isClickable = true
        isFocusable = true
    }

    init {
        val c = service
        mic = icon(c, R.drawable.ic_mic, "Dictate", Color.WHITE)
        mic.background = fill(INK, 40f)
        wave = WaveView(c)
        time = TextView(c).apply {
            setTextColor(0xB3FFFFFF.toInt())
            fontFeatureSettings = "tnum"
            maxLines = 1
        }
        cancel = icon(c, R.drawable.ic_close, "Cancel", 0xCCFFFFFF.toInt())
        done = icon(c, R.drawable.ic_check, "Done", INK).apply { background = fill(Color.WHITE, 40f, false) }
        activeMic = icon(c,R.drawable.ic_mic,"Microphone active",Color.BLACK).apply {
            isClickable=false
            isFocusable=false
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        stage.badge=activeMic
        pill = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = fill(INK, 40f)
            addView(cancel)
            addView(activeMic)
            addView(wave)
            addView(time)
            addView(done)
        }
        card = LastLines(c).apply {
            setTextColor(Color.WHITE)
            background = fill(INK, 18f)
            maxLines = 4
            setLineSpacing(0f, 1.15f)
            // Read out on request, not on every word.
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        }
        noticeText = TextView(c).apply { setTextColor(Color.WHITE) }
        noticeAction = TextView(c).apply {
            setTextColor(ACCENT)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        noticeRow = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = fill(INK, 40f)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(noticeText)
            addView(noticeAction)
        }
        root.orientation = LinearLayout.VERTICAL
        root.addView(card)
        stage.addView(mic)
        stage.addView(pill)
        stage.addView(noticeRow)
        // As wide as what is in it, so the preview card growing does not move the buttons.
        root.addView(stage, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        mic.setOnClickListener { listener.onStart() } // for screen readers; fingers go through Root
        cancel.setOnClickListener { tick(); listener.onCancel() }
        done.setOnClickListener { tick(); listener.onDone() }
        noticeRow.setOnClickListener { onNoticeTap() }
        only(mic)
    }

    /** Sizes follow the setting, so they are set each time the bubble appears. */
    private fun measure() {
        appearance=listOf(Settings.size,Settings.idleColor,Settings.recordColor,Settings.opacity)
        mic.background=fill(Settings.idleColor,50f)
        mic.setColorFilter(if(Color.luminance(Settings.idleColor)>.179f) Color.BLACK else Color.WHITE)
        mic.alpha=Settings.opacity/100f
        done.background=fill(Settings.recordColor,50f)
        done.setColorFilter(if(Color.luminance(Settings.recordColor)>.179f) Color.BLACK else Color.WHITE)
        scale = minOf(Settings.bubbleScale.coerceIn(.9f,1.35f), (screen().first - dp(24)).toFloat() / dp(244))
        fun s(v: Float) = dp(v * scale)
        val pad = dp(9)
        mic.layoutParams = FrameLayout.LayoutParams(dp(Settings.size), dp(Settings.size)).apply { setMargins(pad, pad, pad, pad) }
        val inset=dp(Settings.size/4)
        mic.setPadding(inset,inset,inset,inset)
        pill.layoutParams = FrameLayout.LayoutParams(s(232f), s(52f)).apply { setMargins(pad, pad, pad, pad) }
        cancel.layoutParams = LinearLayout.LayoutParams(s(52f), s(52f))
        cancel.setPadding(s(15f), s(15f), s(15f), s(15f))
        activeMic.layoutParams=LinearLayout.LayoutParams(s(26f),s(26f)).apply { marginEnd=s(7f) }
        activeMic.setPadding(s(5f),s(5f),s(5f),s(5f))
        activeMic.background=fill(Settings.recordColor,40f,false)
        activeMic.setColorFilter(if(Color.luminance(Settings.recordColor)>.179f) Color.BLACK else Color.WHITE)
        wave.layoutParams = LinearLayout.LayoutParams(0, s(28f), 1f)
        time.textSize = 13f * scale
        time.setPadding(s(8f), 0, s(10f), 0)
        done.layoutParams = LinearLayout.LayoutParams(s(42f), s(42f)).apply { marginEnd = s(5f) }
        done.setPadding(s(9f), s(9f), s(9f), s(9f))
        card.layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(pad, pad, pad, 0) }
        card.maxWidth = minOf(s(300f), screen().first - 2 * dp(12))
        card.textSize = 15f
        card.setPadding(dp(14), dp(10), dp(14), dp(10))
        noticeRow.layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, s(52f)).apply { setMargins(pad, pad, pad, pad) }
        noticeRow.setPadding(dp(18), 0, dp(18), 0)
        noticeText.textSize = 14f
        noticeAction.textSize = 14f
        noticeAction.setPadding(dp(14), 0, 0, 0)
        val left = !Settings.bubbleOnRight
        root.gravity = if (left) Gravity.START else Gravity.END
    }

    private fun only(v: View) {
        for (o in listOf(mic, pill, noticeRow)) o.visibility = if (o === v) View.VISIBLE else View.GONE
        resting = v === mic
        if (v !== pill) card.visibility = View.GONE
    }

    // ---- States ----

    fun idle() {
        if (attached && resting && appearance==listOf(Settings.size,Settings.idleColor,Settings.recordColor,Settings.opacity) && scale == minOf(Settings.bubbleScale.coerceIn(.9f,1.35f), (screen().first - dp(24)).toFloat() / dp(244))) return
        measure()
        only(mic)
        attach()
    }

    fun hide() {
        if (!attached || root.touching) return
        slide?.cancel()
        wave.mode = WaveView.Mode.OFF
        attached = false
        try { wm.removeViewImmediate(root) } catch (e: IllegalArgumentException) { Log.w("Keyless", "bubble was gone", e) }
    }

    fun close() {
        root.touching = false
        hide()
    }

    fun listening() {
        measure()
        card.text = ""
        cancel.visibility = View.VISIBLE
        done.visibility = View.VISIBLE
        time.visibility = View.VISIBLE
        setTime(0, false)
        only(pill)
        stage.start(false)
        wave.mode = WaveView.Mode.LISTENING
        params.flags = FLAGS or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        attach()
        tick()
        pill.announceForAccessibility("Listening")
    }

    fun working() {
        cancel.visibility = View.INVISIBLE
        done.visibility = View.INVISIBLE
        time.visibility = View.GONE
        stage.start(true)
        wave.mode = WaveView.Mode.WORKING
    }

    fun notice(text: String, action: String?, onTap: () -> Unit) {
        measure()
        noticeText.text = text
        noticeAction.text = action
        noticeAction.visibility = if (action == null) View.GONE else View.VISIBLE
        onNoticeTap = onTap
        only(noticeRow)
        stage.flash(false)
        wave.mode = WaveView.Mode.OFF
        attach()
    }

    fun typed() { tick(); stage.flash(true) }

    /** Back to the resting mic; the caller then decides whether it stays. */
    fun settle() {
        stage.stop()
        wave.mode = WaveView.Mode.OFF
        params.flags = FLAGS
        measure()
        only(mic)
        if (attached) wm.updateViewLayout(root, params)
    }

    fun setLevel(v: Float) { stage.level=v; wave.push(v) }

    fun setPreview(text: String) {
        card.text = text
        card.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    fun setTime(seconds: Int, ending: Boolean) {
        time.text = "%d:%02d".format(seconds / 60, seconds % 60)
        time.setTextColor(if (ending) ACCENT else 0xB3FFFFFF.toInt())
    }

    private fun tick() {
        if (Settings.haptics) root.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    // ---- Place ----

    private fun screen(): Pair<Int, Int> = wm.currentWindowMetrics.bounds.let { it.width() to it.height() }

    private fun attach() {
        place()
        if (attached) {
            wm.updateViewLayout(root, params)
            return
        }
        try {
            wm.addView(root, params)
            attached = true
        } catch (e: Exception) {
            Log.e("Keyless", "cannot show the bubble", e)
            return
        }
        root.scaleX = .6f
        root.scaleY = .6f
        root.alpha = 0f
        root.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun place() {
        val (_, h) = screen()
        params.gravity = Gravity.BOTTOM or if (Settings.bubbleOnRight) Gravity.RIGHT else Gravity.LEFT
        params.x = dp(6)
        val floor = keyboardTop?.let { h - it } ?: dp(40)
        // On screen whatever the keyboard's height, with room for the preview card.
        params.y = (floor + dp(Settings.bubbleLift)).coerceIn(dp(24), maxOf(dp(24), h - dp(200)))
    }

    fun reposition() {
        if (!attached || root.touching) return
        slide?.cancel()
        place()
        wm.updateViewLayout(root, params)
    }

    /** Keeps where it was let go: the nearer side, and the height above the keyboard. */
    private fun drop() {
        val (w, h) = screen()
        val floor = keyboardTop?.let { h - it } ?: dp(40)
        val right = params.gravity and Gravity.RIGHT == Gravity.RIGHT
        val center = if (right) w - params.x - root.width / 2 else params.x + root.width / 2
        val toRight = center > w / 2
        Settings.bubbleLift = (params.y - floor) / service.resources.displayMetrics.density
        Settings.bubbleOnRight = toRight
        val from = if (toRight) w - center - root.width / 2 else center - root.width / 2
        place()
        val to = params.x
        params.x = from
        root.gravity = if (toRight) Gravity.END else Gravity.START
        wm.updateViewLayout(root, params)
        slide = ValueAnimator.ofInt(from, to).apply {
            duration = 220
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                if (attached) {
                    params.x = it.animatedValue as Int
                    wm.updateViewLayout(root, params)
                }
            }
            start()
        }
    }

    /** Tap, hold and drag on the resting mic. A hold goes on in the same touch while the pill takes the mic's place. */
    private inner class Root(c: Context) : LinearLayout(c) {
        var touching = false
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var holding = false
        private val hold = Runnable {
            if (touching && !dragging) {
                mic.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                holding = listener.onStart()
            }
        }

        override fun onInterceptTouchEvent(e: MotionEvent) = resting || touching

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!resting) return false
                    slide?.cancel()
                    touching = true
                    dragging = false
                    holding = false
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    mic.animate().scaleX(.9f).scaleY(.9f).setDuration(80).start()
                    postDelayed(hold, HOLD_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!touching || holding) return true
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && resting && hypot(dx, dy) > slop) {
                        dragging = true
                        removeCallbacks(hold)
                    }
                    if (dragging) {
                        val right = params.gravity and Gravity.RIGHT == Gravity.RIGHT
                        val (w, h) = screen()
                        params.x = (startX + if (right) -dx else dx).roundToInt().coerceIn(0, maxOf(0, w - width))
                        params.y = (startY - dy).roundToInt().coerceIn(dp(24), maxOf(dp(24), h - dp(80)))
                        wm.updateViewLayout(this, params)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!touching) return true
                    touching = false
                    removeCallbacks(hold)
                    mic.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    val quick = e.eventTime - e.downTime < HOLD_MS
                    when {
                        dragging -> drop()
                        holding && e.actionMasked == MotionEvent.ACTION_CANCEL -> listener.onCancel()
                        holding -> listener.onDone()
                        e.actionMasked == MotionEvent.ACTION_UP && quick && resting -> listener.onStart()
                    }
                    dragging = false
                    holding = false
                }
            }
            return true
        }
    }

    /** Shows the end of a text that is too long. */
    private class LastLines(c: Context) : TextView(c) {
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            layout?.let { scrollTo(0, maxOf(0, it.height - (b - t - paddingTop - paddingBottom))) }
        }
    }

    companion object {
        const val INK = 0xFF17181C.toInt()
        const val ACCENT = 0xFFFF6B4A.toInt()
        private const val HOLD_MS = 350L
        private const val FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
    }
}
