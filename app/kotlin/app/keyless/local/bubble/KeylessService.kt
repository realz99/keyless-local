package app.keyless.local.bubble

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.annotation.TargetApi
import app.keyless.local.MainActivity
import app.keyless.local.VoiceKeyboard
import android.accessibilityservice.AccessibilityServiceInfo
import app.keyless.local.data.Bus
import app.keyless.local.data.History
import app.keyless.local.data.Settings
import app.keyless.local.speech.Polish
import app.keyless.local.speech.Recorder
import app.keyless.local.speech.Speech

/**
 * Watches for the keyboard, shows the bubble above it, and runs a dictation from tap to text.
 *
 * It is an accessibility service because that is what lets an app see other apps' keyboard, draw over them, and type
 * into them. It looks only at the keyboard's window and at the kind of field being typed in.
 */
class KeylessService : AccessibilityService(), Bubble.Listener {
    private enum class State { IDLE, LISTENING, WORKING, NOTICE }

    private val main = Handler(Looper.getMainLooper())
    private var overlay: Bubble? = null
    private val bubble get() = checkNotNull(overlay)
    private var registered = false
    private var previousFault = ""
    private fun fault(step:String, e:Throwable) {
        val fault = "$step · ${e.javaClass.simpleName}"
        if (fault == previousFault) return
        previousFault=fault
        getSharedPreferences("health",MODE_PRIVATE).edit().putString("fault",fault).apply()
        Bus.send("service")
    }
    private lateinit var inserter: Inserter
    private var state = State.IDLE

    /** In the middle of a dictation, which an update would cut off. */
    val busy get() = state == State.LISTENING || state == State.WORKING

    /** The field being typed in, on Android 13+; null when there is none or it isn't known. */
    @Volatile private var editor: EditorInfo? = null

    private var recorder: Recorder? = null
    private var take: Speech.Take? = null
    private var startedAt = 0L
    private var startedIn: String? = null
    @Volatile private var startedEditor: EditorInfo? = null
    @Volatile private var startedNode: AccessibilityNodeInfo? = null
    @Volatile private var valid = false
    private var silenced = false
    private var loudest = 0f

    private val look = Runnable { look() }
    private val tick = object : Runnable {
        override fun run() {
            if (state != State.LISTENING) return
            if(getSystemService(KeyguardManager::class.java).isKeyguardLocked) { onCancel(); return }
            val s = (SystemClock.elapsedRealtime() - startedAt) / 1000
            bubble.setTime(s.toInt(), MAX_SECONDS - s <= 30)
            if (s >= MAX_SECONDS) onDone() else main.postDelayed(this, 250)
        }
    }
    private val changed: (String, Any?) -> Unit = { what, _ -> if (what=="keyboard" || what=="settings") {
        if (VoiceKeyboard.visible && busy) { valid=false; onCancel() }
        lookSoon()
    } }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // Nobody can see a recording go on behind a dark screen.
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                valid = false
                if (state == State.LISTENING) onCancel()
                overlay?.close()
            }
            lookSoon()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if(running === this) { lookSoon(); return }
        inserter = Inserter(this)
        running = this
        getSharedPreferences("health",MODE_PRIVATE).edit().putLong("connected",System.currentTimeMillis()).remove("fault").apply()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            if(Build.VERSION.SDK_INT>=33) registerReceiver(screen,filter,Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(screen,filter)
            registered=true
        } catch(e:RuntimeException) { fault("Screen listener",e) }
        // Ask for editor integration after the initial connection. Vivo compatibility mode uses focused editable nodes.
        if(Build.VERSION.SDK_INT>=33 && !Settings.compatibility) main.post {
            if(running===this) try {
                val info=serviceInfo ?: return@post
                info.flags=info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
                serviceInfo=info
            } catch(e:RuntimeException) { fault("Editor connection",e) }
        }
        Bus.add(changed)
        Bus.send("service")
        lookSoon()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        close()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        close()
        super.onDestroy()
    }

    private fun close() {
        if (running !== this) return
        running = null
        abandon()
        main.removeCallbacksAndMessages(null)
        overlay?.close()
        overlay=null
        inserter.close()
        Bus.remove(changed)
        if (registered) runCatching { unregisterReceiver(screen) }
        registered=false
        Bus.send("service")
    }

    override fun onInterrupt() { if (running === this) onCancel() }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = lookSoon()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (running === this) {
            runCatching { overlay?.reposition() }.onFailure { fault("Display change",it) }
            lookSoon()
        }
    }

    // ---- When to show ----

    /** Looks now-ish, and again once the keyboard's slide has ended. */
    private fun lookSoon() {
        main.removeCallbacks(look)
        main.postDelayed(look, 60)
        main.postDelayed(look, 350)
    }

    private fun look() {
        if (running !== this) return
        try { updateBubble() }
        catch (e:RuntimeException) {
            fault("Floating mic",e)
            abandon()
            state=State.IDLE
            runCatching { overlay?.close() }
            overlay=null
        }
    }

    private fun updateBubble() {
        val top = if(VoiceKeyboard.visible) null else keyboardTop()
        overlay?.keyboardTop = top
        if (busy && (top == null || !sameField())) {
            valid = false
            if (state == State.LISTENING) onCancel()
        }
        if (state != State.IDLE) return
        val show = top != null && Settings.enabled && !getSystemService(KeyguardManager::class.java).isKeyguardLocked && mayType()
        if (!show) { overlay?.hide(); return }
        if (overlay==null) overlay=Bubble(this,this)
        bubble.keyboardTop=top
        if(!bubble.showing) Speech.warm()
        bubble.idle()
        if(!bubble.showing) fault("Overlay unavailable",IllegalStateException())
    }

    /** The top edge of an open on-screen keyboard. */
    private fun keyboardTop(): Int? = try { findKeyboardTop() }
        catch(e:RuntimeException){ fault("Keyboard detection",e); null }

    private fun findKeyboardTop(): Int? {
        val region = Region()
        val r = Rect()
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            w.getRegionInScreen(region)
            if (!region.getBounds(r) || r.isEmpty) w.getBoundsInScreen(r)
            // The strip some keyboards leave while a real keyboard is attached is not a keyboard.
            if (r.height() >= MIN_KEYBOARD_DP * resources.displayMetrics.density) return r.top
        }
        return null
    }

    /** Whether the field takes prose: no passwords, numbers, phone numbers or dates. */
    private fun mayType(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) editor?.let { return Fields.takesProse(it.inputType) }
        val n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return n.isEditable && !n.isPassword && Fields.takesProse(n.inputType)
    }

    /** Never route a take into a new editor, even in the same app. */
    internal fun sameField(): Boolean {
        if (!valid || VoiceKeyboard.visible || !Settings.enabled || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        if (startedEditor != null) return startedEditor === editor && mayType()
        val n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return n == startedNode && n.isEditable && !n.isPassword && Fields.takesProse(n.inputType)
    }

    @TargetApi(33)
    override fun onCreateInputMethod(): InputMethod = Editors(this)

    @TargetApi(33)
    private class Editors(private val s: KeylessService) : InputMethod(s) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            s.editor = attribute
            s.lookSoon()
        }

        override fun onFinishInput() {
            s.editor = null
            s.lookSoon()
        }
    }

    /** The app in front, for the history and to notice that the person went elsewhere. */
    private fun appInFront(): String? =
        (if (Build.VERSION.SDK_INT >= 33) editor?.packageName else null)
            ?: findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.packageName?.toString()

    private fun nameOf(pkg: String?): String = try {
        packageManager.run { getApplicationLabel(getApplicationInfo(pkg!!, 0)).toString() }
    } catch (_: Exception) {
        ""
    }

    // ---- A dictation ----

    override fun onStart(): Boolean {
        if (state == State.NOTICE) settle()
        if (state != State.IDLE || VoiceKeyboard.visible || !Settings.enabled || keyboardTop() == null || !mayType() ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            notice("Keyless needs the microphone", "Allow") { openApp() }
            return false
        }
        val t = Speech.Take(app.keyless.local.data.Lexicon.hints()) { if (state == State.LISTENING) bubble.setPreview(it) }
        val r = Recorder(
            this,
            onAudio = { Speech.feed(t, it) },
            onLevel = {
                loudest = maxOf(loudest, it)
                bubble.setLevel(it)
            },
            onSilenced = {
                silenced = it
                if (state == State.LISTENING) bubble.setPreview(if (it) "Another app is using the microphone" else "")
            },
            onError = { if (take === t) onDone() },
        )
        silenced = false
        loudest = 0f
        if (!r.start()) {
            notice("The microphone is not available")
            return false
        }
        Speech.begin(t)
        take = t
        recorder = r
        startedAt = SystemClock.elapsedRealtime()
        startedIn = appInFront()
        startedEditor = editor
        startedNode = if (editor == null) findFocus(AccessibilityNodeInfo.FOCUS_INPUT) else null
        valid = true
        state = State.LISTENING
        bubble.listening()
        main.post(tick)
        return true
    }

    override fun onCancel() {
        if (state != State.LISTENING) return
        abandon()
        settle()
    }

    private fun abandon() {
        valid = false
        startedEditor = null
        startedNode = null
        main.removeCallbacks(tick)
        recorder?.stop()
        recorder = null
        take?.let { Speech.cancel(it) }
        take = null
    }

    override fun onDone() {
        if (state != State.LISTENING) return
        val t = take ?: return
        main.removeCallbacks(tick)
        state = State.WORKING
        bubble.working()
        recorder?.stop()
        recorder = null
        take = null
        Speech.end(t) { r ->
            if (running !== this) return@end
            if (!sameField() || keyboardTop() == null) return@end settle()
            if (r == null) return@end notice("Something went wrong. Try again.")
            val text = Polish.clean(r.text, r.lang, Settings.removeFillers)
            if (text.isEmpty()) {
                return@end notice(if (silenced) "Another app was using the microphone" else if (loudest == 0f) "The microphone was silent" else "Didn't catch that")
            }
            val now = appInFront()
            if (Settings.keepHistory) History.add(text, nameOf(startedIn ?: now), r.lang, r.seconds)
            if (now != startedIn) return@end settle()
            inserter.insert(text, r.lang, editor) { typed ->
                if (running !== this) return@insert
                if (!sameField()) return@insert settle()
                if (typed) {
                    settle()
                    overlay?.typed()
                } else {
                    notice("Couldn’t type here", "Copy") { inserter.copy(text) }
                }
            }
        }
    }

    private fun settle() {
        valid = false
        startedEditor = null
        startedNode = null
        state = State.IDLE
        overlay?.settle()
        look()
    }

    private fun notice(text: String, action: String? = null, run: () -> Unit = {}) {
        valid = false
        startedEditor = null
        startedNode = null
        state = State.NOTICE
        val shownAt = SystemClock.elapsedRealtime()
        noticeAt = shownAt
        bubble.notice(text, action) {
            settle()
            run()
        }
        main.postDelayed({ if (state == State.NOTICE && noticeAt == shownAt) settle() }, if (action == null) 2600 else 6000)
    }

    private var noticeAt = 0L

    private fun openApp() {
        try {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w("Keyless", "cannot open the app", e)
        }
    }

    companion object {
        private const val MAX_SECONDS = 10 * 60L
        private const val MIN_KEYBOARD_DP = 100

        var running: KeylessService? = null
            private set
    }
}
