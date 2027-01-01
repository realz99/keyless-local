package app.keyless.local.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** What was dictated, newest first, so a text that landed in the wrong place is never lost. */
object History {
    private const val MAX = 300
    private lateinit var file: AtomicFile
    private val io = Executors.newSingleThreadExecutor()
    private val items = ArrayList<Map<String, Any?>>()

    fun init(c: Context) {
        file = AtomicFile(File(c.filesDir, "history.json"))
        io.execute {
            try {
                if (!file.baseFile.exists()) return@execute
                val a = JSONArray(String(file.readFully()))
                val read = List(a.length()) { i ->
                    val o = a.getJSONObject(i)
                    mapOf("id" to o.getLong("id"), "text" to o.getString("text"), "app" to o.optString("app"),
                        "lang" to o.optString("lang"), "seconds" to o.optDouble("seconds", 0.0))
                }
                synchronized(items) { items.addAll(read) }
                Bus.send("history")
            } catch (e: Exception) {
                Log.w("Keyless", "history is unreadable", e)
            }
        }
    }

    fun all(): List<Map<String, Any?>> = synchronized(items) { items.toList() }

    fun add(text: String, app: String, lang: String, seconds: Float) {
        synchronized(items) {
            val last = items.firstOrNull()?.get("id") as Long? ?: 0
            items.add(0, mapOf("id" to maxOf(System.currentTimeMillis(), last + 1), "text" to text, "app" to app,
                "lang" to lang, "seconds" to seconds.toDouble()))
            while (items.size > MAX) items.removeAt(items.size - 1)
        }
        save()
    }

    fun revise(id:Long,text:String) {
        synchronized(items) {
            val i=items.indexOfFirst { it["id"]==id }
            if(i<0) return
            items[i]=items[i]+("text" to text)
        }
        save()
    }

    fun remove(id: Long) {
        synchronized(items) { items.removeAll { it["id"] == id } }
        save()
    }

    fun clear() {
        synchronized(items) { items.clear() }
        save()
    }

    private fun save() {
        Bus.send("history")
        io.execute {
            val out = try { file.startWrite() } catch (e: Exception) { Log.w("Keyless", "history not saved", e); return@execute }
            try {
                out.write(JSONArray(all().map { JSONObject(it) }).toString().toByteArray())
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                Log.w("Keyless", "history not saved", e)
            }
        }
    }
}
