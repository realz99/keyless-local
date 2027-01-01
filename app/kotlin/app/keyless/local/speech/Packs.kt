package app.keyless.local.speech

import android.content.Context
import android.util.Log
import app.keyless.local.data.Bus
import app.keyless.local.data.Settings
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/** The language packs: which exist, which are on the phone, and getting more. */
object Packs {
    class Language(val code: String, val name: String, val native: String)
    class Pack(val id: String, val bytes: Long, val sha256: String, val bundled: Boolean, val languages: List<Language>)

    private lateinit var app: Context
    private lateinit var dir: File
    private lateinit var base: String
    lateinit var all: List<Pack>
        private set
    private val io = Executors.newSingleThreadExecutor()

    /** Downloads under way: bytes so far, or -1 once told to stop. */
    private val downloads = ConcurrentHashMap<String, Long>()

    fun init(c: Context) {
        app = c
        dir = File(c.filesDir, "models").apply { mkdirs() }
        dir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
        val j = JSONObject(c.assets.open("packs.json").use { it.readBytes().decodeToString() })
        base = j.getString("base")
        all = j.getJSONArray("packs").let { a ->
            List(a.length()) { i ->
                val p = a.getJSONObject(i)
                val l = p.getJSONArray("languages")
                Pack(p.getString("id"), p.getLong("bytes"), p.getString("sha256"), p.getBoolean("bundled"),
                    List(l.length()) { k -> l.getJSONObject(k).run { Language(getString("code"), getString("name"), getString("native")) } })
            }
        }
    }

    val dev=Pack("tinyasr-dev",33379613L,"b22d89e77ea5c71195293b1852e03351019aa136b2a90ab0d028decab06029fb",false,
        listOf(Language("en","English","English")))
    private const val DEV_URL="https://huggingface.co/reubenroy/tinyasr-dev/resolve/3b2ab3a1ea51bed77a6c115c55de8f73411b6c79/tinyasr-dev.tzf.gz"
    fun devProgress()=downloads[dev.id]
    fun of(lang: String) = if(lang=="en" && Settings.developer && installed(dev)) dev else all.first { p -> p.languages.any { it.code == lang } }
    fun installed(p: Pack) = p.bundled || File(dir, "${p.id}.tzf").exists()

    /** The chosen languages whose pack is here, or English, which always is. */
    fun usable(): List<String> =
        Settings.languages.filter { l -> all.any { p -> installed(p) && p.languages.any { it.code == l } } }.ifEmpty { listOf("en") }

    /** The pack's model as a plain file. */
    fun model(p: Pack): File = if (p.bundled) asset("${p.id}.tzf") else File(dir, "${p.id}.tzf")

    /** A model shipped inside the app, unpacked on first use and again after an update. */
    @Synchronized
    fun asset(name: String): File {
        val version = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
        val f = File(dir, "$name.$version")
        if (!f.exists()) {
            app.assets.open("models/$name.packed").use { unpack(it, f) }
            dir.listFiles { o -> o != f && o.name.startsWith("$name.") }?.forEach { it.delete() }
        }
        return f
    }

    private fun unpack(from: InputStream, to: File) {
        val part = File(dir, "${to.name}.part")
        try {
            GZIPInputStream(from, 1 shl 16).use { i -> part.outputStream().use { i.copyTo(it, 1 shl 16) } }
            check(part.renameTo(to)) { "cannot write ${to.name}" }
        } finally {
            part.delete()
        }
    }

    fun download(id: String) {
        val p = if(id==dev.id) dev else all.first { it.id == id }
        if (installed(p) || downloads.putIfAbsent(id, 0) != null) return
        Bus.send("packs")
        io.execute {
            val gz = File(dir, "$id.gz.part")
            var error: String? = null
            try {
                fetch(p, gz)
                gz.inputStream().use { unpack(it, File(dir, "$id.tzf")) }
            } catch (_: Stopped) {
            } catch (e: Exception) {
                Log.w("Keyless", "download of $id failed", e)
                error = when (e) {
                    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "No internet connection."
                    is BadFile -> "The download was damaged. Try again."
                    else -> if (dir.usableSpace < 100_000_000) "Not enough free space." else "The download failed. Try again."
                }
            } finally {
                gz.delete()
                downloads.remove(id)
            }
            Bus.send("packs", error)
        }
    }

    private class Stopped : Exception()
    private class BadFile : Exception()

    private fun fetch(p: Pack, to: File) {
        if (downloads[p.id] == -1L) throw Stopped()
        val c = URL(if(p.id==dev.id) DEV_URL else "$base${p.id}.tzf.gz").openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            val sha = MessageDigest.getInstance("SHA-256")
            var got = 0L
            var told = 0L
            DigestInputStream(c.inputStream, sha).use { i ->
                to.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        if(got+n>p.bytes) throw BadFile()
                        o.write(buf, 0, n)
                        got += n
                        if (downloads.replace(p.id, got) == -1L) throw Stopped()
                        if (got - told > 400_000) {
                            told = got
                            Bus.send("packs")
                        }
                    }
                }
            }
            if (got != p.bytes || sha.digest().joinToString("") { "%02x".format(it) } != p.sha256) throw BadFile()
        } finally {
            c.disconnect()
        }
    }

    fun stop(id: String) {
        downloads.replace(id, -1)
    }

    /** Deletes a downloaded pack and stops listening for its languages. */
    fun remove(id: String) {
        val p = if(id==dev.id) dev else all.first { it.id == id }
        if (p.bundled) return
        val gone = p.languages.map { it.code }.toSet()
        if(p.id==dev.id) Settings.set("developer",false) else Settings.set("languages", Settings.languages.filter { it !in gone }.ifEmpty { listOf("en") })
        Speech.forget(id)
        File(dir, "$id.tzf").delete()
        Bus.send("packs")
    }

    fun state(): List<Map<String, Any?>> = all.map { p ->
        mapOf("id" to p.id, "bytes" to p.bytes, "bundled" to p.bundled, "installed" to installed(p), "got" to downloads[p.id]?.coerceAtLeast(0),
            "languages" to p.languages.map { mapOf("code" to it.code, "name" to it.name, "native" to it.native) })
    }
}
