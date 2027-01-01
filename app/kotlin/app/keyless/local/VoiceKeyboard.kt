package app.keyless.local

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import app.keyless.local.bubble.Fields
import app.keyless.local.bubble.KeylessService
import app.keyless.local.data.Bus
import app.keyless.local.data.History
import app.keyless.local.data.Settings
import app.keyless.local.speech.Polish
import app.keyless.local.speech.Recorder
import app.keyless.local.speech.Speech

/** An ordinary user-selected voice IME. No accessibility or Shizuku permission is needed. */
class VoiceKeyboard : InputMethodService() {
    companion object { var visible = false; private set }
    private val main = Handler(Looper.getMainLooper())
    private var session = 0L
    private var recorder: Recorder? = null
    private var take: Speech.Take? = null
    private var working = false
    private lateinit var message: TextView
    private lateinit var mic: TextView
    private lateinit var cancel: TextView
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private val timer = Runnable { if(recorder!=null) finishTake() }

    override fun onEvaluateFullscreenMode()=false
    override fun onCreateInputView():View {
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(20,21,25))
            setPadding(dp(12),dp(10),dp(12),dp(18))
        }
        message=TextView(this).apply {
            gravity=Gravity.CENTER; textSize=16f; setTextColor(Color.WHITE)
            minHeight=dp(62); maxLines=3
        }
        root.addView(message,-1,-2)
        val controls=LinearLayout(this).apply { gravity=Gravity.CENTER }
        fun button(label:String,weight:Float,action:()->Unit):TextView {
            val v=TextView(this).apply {
                text=label; gravity=Gravity.CENTER; textSize=15f; setTextColor(Color.WHITE)
                isFocusable=true
                background=GradientDrawable().apply {
                    setColor(Color.rgb(49,51,59)); cornerRadius=dp(22).toFloat()
                }
                setOnClickListener { action() }
            }
            controls.addView(v,LinearLayout.LayoutParams(0,dp(54),weight).apply { setMargins(dp(3),0,dp(3),0) })
            return v
        }
        button("Keyboard",1.1f) {
            stop()
            if (!runCatching { switchToPreviousInputMethod() }.getOrDefault(false))
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }
        mic=button("Dictate",1.35f) { if(recorder==null) record() else finishTake() }
        cancel=button("Cancel",.9f) { stop(); ready() }
        root.addView(controls,-1,-2)
        return root
    }
    private fun eligible():Boolean {
        val e=currentInputEditorInfo ?: return false
        return visible && e.inputType!=0 && Fields.takesProse(e.inputType) &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
    }
    private fun ready(note:String?=null) {
        if(!::mic.isInitialized) return
        val ok=eligible()
        mic.isEnabled=ok && !working
        mic.text=if(working) "Typing…" else if(recorder!=null) "Stop & type" else "Dictate"
        mic.setTextColor(Color.rgb(20,21,25))
        (mic.background as GradientDrawable).setColor(if(recorder!=null) Color.rgb(255,155,128) else Color.rgb(174,231,216))
        mic.alpha=if(mic.isEnabled) 1f else .5f
        cancel.isEnabled=recorder!=null || working
        cancel.alpha=if(cancel.isEnabled) 1f else .45f
        message.text=note ?: if(ok) "Tap Dictate to speak" else "Dictation is off in this field"
    }
    override fun onStartInput(attribute:EditorInfo?,restarting:Boolean) {
        stop()
        super.onStartInput(attribute,restarting)
    }
    override fun onStartInputView(info:EditorInfo?,restarting:Boolean) {
        super.onStartInputView(info,restarting)
        visible=true
        Bus.send("keyboard")
        ready()
        if(eligible()) Speech.warm()
    }
    private fun leave(){
        visible=false; stop(); Bus.send("keyboard")
        if(::message.isInitialized) message.text=""
    }
    override fun onFinishInputView(finishingInput:Boolean){ leave(); super.onFinishInputView(finishingInput) }
    override fun onFinishInput(){ leave(); super.onFinishInput() }
    override fun onWindowHidden(){ leave(); super.onWindowHidden() }
    override fun onDestroy(){ leave(); super.onDestroy() }
    private fun stop(){
        session++
        main.removeCallbacks(timer)
        recorder?.stop(); recorder=null
        take?.let { Speech.cancel(it) }; take=null
        working=false
    }
    private fun record() {
        if(!eligible() || working || KeylessService.running?.busy==true) return ready("Finish the floating mic first")
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            return ready("Allow microphone access in Keyless Local Plus first")
        val id=++session
        val t=Speech.Take(app.keyless.local.data.Lexicon.hints()){ if(session==id && recorder!=null) message.text=it.takeLast(115) }
        val r=Recorder(this,{ Speech.feed(t,it) },{}, { if(it && id==session) message.text="Microphone is in use" },
            { if(session==id){ stop(); ready("Recording stopped. Try again.") } })
        Speech.begin(t)
        take=t
        if(!r.start()){stop(); return ready("Microphone unavailable")}
        recorder=r
        main.postDelayed(timer,600000)
        ready("Listening…")
    }
    private fun finishTake() {
        val t=take ?: return
        val id=session
        val info=currentInputEditorInfo
        val connection=currentInputConnection
        main.removeCallbacks(timer)
        recorder?.stop(); recorder=null; take=null
        working=true; ready("Transcribing on this device…")
        Speech.end(t){ result->
            if(session!=id) return@end
            working=false
            if(!eligible() || info==null || currentInputEditorInfo!==info ||
                connection==null || currentInputConnection!==connection) return@end ready("Field changed. Dictation cancelled.")
            if(result==null) return@end ready("Unable to transcribe. Try again.")
            val text=Polish.clean(result.text,result.lang,Settings.removeFillers)
            if(text.isBlank()) return@end ready("No speech detected. Try again.")
            val ok=runCatching {
                val before=connection.getTextBeforeCursor(64,0)
                val after=connection.getTextAfterCursor(1,0)
                val fitted=Polish.fit(text,result.lang,before,after,Fields.multiline(info.inputType))
                session==id && eligible() && connection.commitText(fitted,1)
            }.getOrDefault(false)
            if(ok && Settings.keepHistory && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING==0)
                History.add(text,"Keyless Voice Plus",result.lang,result.seconds)
            ready(if(ok) "Inserted · Tap Keyboard to switch back" else "The field didn’t accept the text")
        }
    }
}
