package app.keyless.local.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import java.util.concurrent.Executors

/** Opt-in, process-local names. No contact identifiers or address book files are retained. */
object NameBook {
    private lateinit var app:Context
    private val handler=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private var watching=false
    @Volatile private var generation=0L
    @Volatile private var current=Names(emptyList())
    var status="Off"
        private set
    private val observer=object:ContentObserver(handler) {
        override fun onChange(selfChange:Boolean) { schedule(550) }
    }
    fun init(context:Context) {
        app=context.applicationContext
        refresh()
    }
    fun granted()=app.checkSelfPermission(Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED
    private fun enabled()=Settings.contacts && granted()
    fun snapshot()=if(enabled()) current else empty
    private val empty=Names(emptyList())
    fun refresh() {
        if(!enabled()) {
            generation++
            handler.removeCallbacks(read)
            if(watching) runCatching { app.contentResolver.unregisterContentObserver(observer) }
            watching=false
            current=empty
            status=if(Settings.contacts) "Permission needed" else "Off"
            Bus.send("names")
            return
        }
        if(!watching) watching=runCatching {
            app.contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI,true,observer)
        }.isSuccess
        schedule(0)
    }
    private fun schedule(delay:Long) {
        generation++
        handler.removeCallbacks(read)
        handler.postDelayed(read,delay)
    }
    private val read=Runnable {
        if(!enabled()) return@Runnable
        val id=generation
        status="Refreshing names…"
        Bus.send("names")
        io.execute {
            val updated=runCatching {
                val entries=linkedMapOf<String,Boolean>()
                // Only actual structured name rows. Contacts.DISPLAY_NAME can fall back to an email or phone.
                val columns=arrayOf(StructuredName.DISPLAY_NAME,Data.STARRED)
                checkNotNull(app.contentResolver.query(Data.CONTENT_URI, columns, Data.MIMETYPE+"=?",
                    arrayOf(StructuredName.CONTENT_ITEM_TYPE),null)).use { c ->
                    while(id==generation && c.moveToNext()) {
                        val name=c.getString(0)?.trim() ?: continue
                        if(name.length in 2..100 && name.any(Char::isLetter) && '@' !in name &&
                           name.none { it.isISOControl() } && name.count(Char::isDigit)<5) entries[name]=c.getInt(1)!=0 || entries[name]==true
                    }
                }
                Names(entries.keys.sortedWith(compareByDescending<String> { entries[it]==true }
                    .then(String.CASE_INSENSITIVE_ORDER)).distinctBy { it.lowercase() })
            }.getOrNull()
            handler.post {
                if(id!=generation || !enabled()) return@post
                current=updated ?: empty
                status=if(updated==null) "Couldn’t read names. Tap to retry." else
                    "${updated.list.size} names · "+if(watching) "Auto refresh on" else "Refresh on open"
                Bus.send("names")
            }
        }
    }
}
