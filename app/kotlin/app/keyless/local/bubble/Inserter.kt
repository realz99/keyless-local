package app.keyless.local.bubble

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.annotation.TargetApi
import app.keyless.local.speech.Polish
import java.util.concurrent.Executors

/** Types text at the cursor of the focused field. Asking the other app can take a while, so it runs on its own thread. */
class Inserter(private val s: KeylessService) {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    fun close() = io.shutdown()

    /** `done(false)`: the text is not in the field. */
    fun insert(text: String, lang: String, editor: EditorInfo?, done: (Boolean) -> Unit) {
        io.execute {
            val ok = try {
                if (!s.sameField()) { main.post { done(false) }; return@execute }
                (if (Build.VERSION.SDK_INT >= 33) type(text, lang, editor) else null) ?: paste(text, lang)
            } catch (e: Exception) {
                Log.w("Keyless", "could not type", e)
                false
            }
            main.post { done(ok) }
        }
    }

    /** The way a keyboard does it (Android 13+). Null: no field is connected. */
    @TargetApi(33)
    private fun type(text: String, lang: String, editor: EditorInfo?): Boolean? {
        val c = s.inputMethod?.currentInputConnection ?: return null
        val around = c.getSurroundingText(NEAR, 1, 0)
        val before = around?.run { this.text.subSequence(0, minOf(selectionStart, selectionEnd).coerceIn(0, this.text.length)) }
        val after = around?.run { this.text.subSequence(maxOf(selectionStart, selectionEnd).coerceIn(0, this.text.length), this.text.length) }
        val fitted = Polish.fit(text, lang, before, after, editor == null || editor.inputType == 0 || Fields.multiline(editor.inputType))
        if (!s.sameField()) return false
        c.commitText(fitted, 1, null)
        if (around == null) return true // the app doesn't say what is in its field; typing itself reports nothing
        val end = fitted.trimEnd().takeLast(12)
        repeat(8) {
            Thread.sleep(80)
            if (!s.sameField()) return true
            val now = c.getSurroundingText(NEAR, 0, 0)?.text ?: return true
            if (now.contains(end) || now.toString() != before.toString()) return true
        }
        return false
    }

    /** Android 11 and 12, or a field no keyboard is connected to. */
    private fun paste(text: String, lang: String): Boolean {
        val n = s.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (!s.sameField() || !n.isEditable || n.isPassword || !Fields.takesProse(n.inputType)) return false
        val old = if (n.isShowingHintText) "" else n.text?.toString().orEmpty()
        val a = n.textSelectionStart.let { if (it in 0..old.length) it else old.length }
        val b = n.textSelectionEnd.let { if (it in 0..old.length) it else old.length }
        val (from, to) = minOf(a, b) to maxOf(a, b)
        val fitted = Polish.fit(text, lang, old.substring(0, from), old.substring(to), n.isMultiLine)
        if (n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) {
            val whole = old.substring(0, from) + fitted + old.substring(to)
            if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, whole) })) {
                n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, from + fitted.length)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, from + fitted.length)
                })
                return true
            }
        }
        return false
    }

    fun copy(text: String) {
        val clip = ClipData.newPlainText("Dictation", text)
        // Not shown in Android's "copied" preview, which would cover the field.
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        s.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    private companion object {
        const val NEAR = 64
    }
}
