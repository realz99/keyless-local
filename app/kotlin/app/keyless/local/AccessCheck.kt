package app.keyless.local

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.*
import android.provider.Settings.Secure
import app.keyless.local.bubble.KeylessService
import rikka.shizuku.Shizuku
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object AccessCheck {
    fun adbGrants(sdk:Int)=listOfNotNull(
        "adb shell pm grant --user current app.keyless.local.plus android.permission.RECORD_AUDIO",
        if(sdk>=33) "adb shell pm grant --user current app.keyless.local.plus android.permission.POST_NOTIFICATIONS" else null
    ).joinToString("\n")

    fun selected(c:Context):Boolean? = runCatching {
        val component=ComponentName(c,KeylessService::class.java)
        val enabled=Secure.getString(c.contentResolver,Secure.ENABLED_ACCESSIBILITY_SERVICES)
        enabled.orEmpty().split(':').any { ComponentName.unflattenFromString(it)==component }
    }.getOrNull()

    fun status(c:Context)=when {
        KeylessService.running!=null -> "Connected"
        selected(c)==true -> "Selected, waiting for Android to connect"
        selected(c)==false -> "Off in Android"
        else -> "No connection"
    }

    fun report(c:Context):String {
        val h=c.getSharedPreferences("health",Context.MODE_PRIVATE)
        val last=h.getLong("connected",0L)
        fun time(t:Long)=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(t))
        val exit=runCatching { c.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(c.packageName,0,5).firstOrNull { it.processName==c.packageName } }.getOrNull()
        val exitText=when(exit?.reason) {
            ApplicationExitInfo.REASON_CRASH -> "App crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
            ApplicationExitInfo.REASON_ANR -> "Not responding"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Startup failure"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "User requested stop or update"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "Permission changed"
            ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "App updated"
            null -> "No record"
            else -> "Android reason ${exit.reason}"
        }
        val manager=c.getSystemService(android.app.NotificationManager::class.java)
        val notify=manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(ReadyService.CHANNEL)?.importance!=android.app.NotificationManager.IMPORTANCE_NONE
        val exempt=c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
        val audio=c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
        return listOfNotNull("Keyless Local Plus 1.0.2 · Android ${Build.VERSION.RELEASE}",
            "Device administrator · "+if(LocalAdmin.active(c)) "Active" else "Off",
            "Accessibility · ${status(c)}",
            "Last connected · "+if(last==0L) "Not yet recorded" else time(last),
            h.getString("fault",null)?.let { "Last issue · $it" },
            "Last app exit · $exitText"+(exit?.let { " · ${time(it.timestamp)}" } ?: ""),
            "Microphone · "+if(audio) "Granted" else "Missing",
            "Notifications · "+if(notify) "Allowed" else "Blocked",
            "Battery exemption · "+if(exempt) "Yes" else "No",
            "Background restricted · "+if(c.getSystemService(ActivityManager::class.java).isBackgroundRestricted) "Yes" else "No",
            "Always ready · "+if(ReadyService.active) "Running" else "Off",
            "Shizuku · "+if(runCatching { Shizuku.pingBinder() }.getOrDefault(false)) "Available" else "Not connected"
        ).joinToString("\n")
    }
}

/** Optional, fixed read-only checks. No commands or package names are accepted from the client. */
class AppOpsProbe : Binder() {
    companion object {
        const val ID="app.keyless.local.AppOpsProbe"
        const val READ=IBinder.FIRST_CALL_TRANSACTION
    }
    private fun checkOp(op:String):String {
        val process=ProcessBuilder("/system/bin/cmd","appops","get","--user","current","app.keyless.local.plus",op)
            .redirectErrorStream(true).start()
        try {
            if(!process.waitFor(2,TimeUnit.SECONDS)) return "Timed out"
            val answer=process.inputStream.bufferedReader().use { it.readText() }
            if(process.exitValue()!=0) return "Unavailable"
            return Regex("\\b(allow|ignore|deny|errored|foreground|default)\\b").find(answer)?.value
                ?: if("No operations" in answer) "No explicit rule" else "Unavailable"
        } finally { process.destroy() }
    }
    override fun onTransact(code:Int,data:Parcel,reply:Parcel?,flags:Int):Boolean {
        if(code==16777115) { kotlin.system.exitProcess(0) }
        if(code!=READ || reply==null) return super.onTransact(code,data,reply,flags)
        data.enforceInterface(ID)
        val checks=listOf("Restricted settings" to "ACCESS_RESTRICTED_SETTINGS",
            "Background" to "RUN_ANY_IN_BACKGROUND", "Microphone" to "RECORD_AUDIO")
        val results=checks.joinToString("\n"){ (title,op) ->
            "$title · "+runCatching {checkOp(op)}.getOrDefault("Unavailable")
        }
        reply.writeNoException()
        reply.writeString(results)
        return true
    }
}

class ShizukuCheck(private val host:Activity,private val display:(String)->Unit) : ServiceConnection {
    private val handler=Handler(Looper.getMainLooper())
    private val args=Shizuku.UserServiceArgs(ComponentName(host,AppOpsProbe::class.java))
        .daemon(false).processNameSuffix("app_ops_check").version(2)
    private var awaiting=false
    private var bound=false
    private var generation=0
    private val timeout=Runnable { finish("Shizuku did not respond. Check that it is running.") }
    private val permission=Shizuku.OnRequestPermissionResultListener { code,result ->
        if(code==23 && awaiting) {
            awaiting=false
            if(result==PackageManager.PERMISSION_GRANTED) bind() else display("Shizuku permission declined.")
        }
    }
    init { Shizuku.addRequestPermissionResultListener(permission) }
    fun runCheck() {
        if(bound) return
        try {
            if(!Shizuku.pingBinder()) return display("Start Shizuku and reopen Keyless Local Plus, then try again.")
            if(Shizuku.isPreV11()) return display("Please update Shizuku.")
            if(Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED) bind()
            else { awaiting=true; Shizuku.requestPermission(23) }
        } catch(e:Exception){ finish("Shizuku is unavailable. Check its authorisation list.") }
    }
    private fun bind(){
        bound=true
        handler.postDelayed(timeout,12000)
        try { Shizuku.bindUserService(args,this) }
        catch(e:Exception){ finish("Unable to start the read-only check.") }
    }
    override fun onServiceConnected(name:ComponentName?,service:IBinder) {
        if(!bound) return
        val id=generation
        thread(name="keyless-check") {
            val data=Parcel.obtain()
            val reply=Parcel.obtain()
            val msg=try {
                data.writeInterfaceToken(AppOpsProbe.ID)
                check(service.transact(AppOpsProbe.READ,data,reply,0))
                reply.readException()
                reply.readString() ?: "No result."
            } catch(e:Exception){ "Shizuku could not read the app settings." }
            finally { data.recycle(); reply.recycle() }
            handler.post { if(id==generation && bound) finish(msg) }
        }
    }
    override fun onServiceDisconnected(name:ComponentName?){ if(bound) finish("Shizuku disconnected.") }
    private fun finish(msg:String) {
        close()
        if(!host.isFinishing && !host.isDestroyed) display(msg)
    }
    private fun close() {
        handler.removeCallbacks(timeout)
        awaiting=false; generation++
        if(bound){ bound=false; runCatching { Shizuku.unbindUserService(args,this,true) } }
    }
    fun dispose(){ Shizuku.removeRequestPermissionResultListener(permission); close() }
}
