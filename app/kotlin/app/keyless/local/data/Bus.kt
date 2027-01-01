package app.keyless.local.data

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/** Tells the app's screens and the bubble that something they show has changed. Listeners run on the main thread. */
object Bus {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(String, Any?) -> Unit>()

    fun add(l: (String, Any?) -> Unit) = listeners.add(l)
    fun remove(l: (String, Any?) -> Unit) = listeners.remove(l)
    fun send(what: String, value: Any? = null) {
        main.post { listeners.forEach { it(what, value) } }
    }
}
