package app.keyless.local.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/** Everything the person can choose, kept on the phone. */
object Settings {
    private lateinit var p: SharedPreferences

    fun init(c: Context) {
        p = c.getSharedPreferences("keyless", Context.MODE_PRIVATE)
    }

    private fun list(k: String, or: List<String>): List<String> {
        val s = p.getString(k, null) ?: return or
        return JSONArray(s).let { a -> List(a.length()) { a.getString(it) } }
    }

    /** Languages to listen for; with several, the spoken one is detected. Never empty. */
    val languages get() = list("languages", listOf("en")).ifEmpty { listOf("en") }
    val words get() = list("words", emptyList())
    val compatibility get() = p.getBoolean("compatibility",
        android.os.Build.MANUFACTURER.equals("vivo",true) || android.os.Build.BRAND.equals("vivo",true))
    val enabled get() = p.getBoolean("enabled", true)
    val removeFillers get() = p.getBoolean("removeFillers", true)
    val livePreview get() = p.getBoolean("livePreview", true)
    val haptics get() = p.getBoolean("haptics", true)
    val keepHistory get() = p.getBoolean("keepHistory", false)
    val contacts get()=p.getBoolean("contacts",false)
    val developer get()=p.getBoolean("developer",false)
    val idleColor get()=p.getInt("idleColor",0xfff59e0b.toInt())
    val recordColor get()=p.getInt("recordColor",0xff14b8a6.toInt())
    val size get()=p.getInt("size",58).coerceIn(32,80)
    val bubbleScale get()=size/52f
    val opacity get()=p.getInt("opacity",100).coerceIn(25,100)
    val pulse get()=p.getBoolean("pulse",true)
    val speed get()=p.getInt("speed",100).coerceIn(50,200)
    val intensity get()=p.getInt("intensity",75).coerceIn(10,100)
    fun resetAppearance(){
        val e=p.edit()
        for(k in listOf("size","opacity","idleColor","recordColor","speed","intensity","pulse")) e.remove(k)
        e.apply()
        Bus.send("settings")
    }
    val setupDone get() = p.getBoolean("setupDone", false)

    /** Where the bubble was dragged to: its side, and its height above the keyboard in dp. */
    var bubbleOnRight
        get() = p.getBoolean("bubbleOnRight", true)
        set(v) = p.edit().putBoolean("bubbleOnRight", v).apply()
    var bubbleLift
        get() = p.getFloat("bubbleLift", 76f)
        set(v) = p.edit().putFloat("bubbleLift", v).apply()

    fun set(key: String, value: Any?) {
        val e = p.edit()
        when (key) {
            "idleColor", "recordColor", "size", "opacity", "speed", "intensity" -> e.putInt(key,value as Int)
            "contacts","developer","pulse","compatibility", "enabled", "removeFillers", "livePreview", "haptics", "keepHistory", "setupDone" -> e.putBoolean(key, value as Boolean)
            "bubbleScale" -> e.putFloat(key, (value as Number).toFloat())
            "languages", "words" -> e.putString(key, JSONArray(value as List<*>).toString())
            else -> throw IllegalArgumentException("no setting called $key")
        }
        e.apply()
        Bus.send("settings", key)
    }

    fun all() = mapOf(
        "enabled" to enabled, "removeFillers" to removeFillers, "livePreview" to livePreview, "haptics" to haptics,
        "keepHistory" to keepHistory, "bubbleScale" to bubbleScale.toDouble(), "setupDone" to setupDone,
        "languages" to languages, "words" to words,
    )
}
