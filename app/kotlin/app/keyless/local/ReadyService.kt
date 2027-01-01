package app.keyless.local

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.keyless.local.bubble.KeylessService
import app.keyless.local.data.Bus
import app.keyless.local.data.Settings

/** An explicitly started dictation session. This service never opens the microphone. */
class ReadyService : Service() {
    companion object {
        const val CHANNEL = "dictation_session"
        const val ID = 812
        var active = false
            private set
        private var recording = false
        fun microphone(open:Boolean) {
            recording=open
            if(active) Bus.send("mic")
        }
    }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val changed:(String,Any?)->Unit = { key,_ ->
        if(active && key in setOf("service","mic","settings","keyboard"))
            runCatching { manager.notify(ID,notification()) }
    }
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="stop") {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            check(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Always ready",NotificationManager.IMPORTANCE_LOW))
            check(manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL).importance!=NotificationManager.IMPORTANCE_NONE)
            startForeground(ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            active=true
            Bus.add(changed)
            Bus.send("ready")
        } catch(e:RuntimeException) {
            Bus.send("ready","Couldn’t start Always ready. Check microphone and notification permissions.")
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }
    private fun notification():Notification {
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open=PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java),flags)
        val stop=PendingIntent.getService(this,2,Intent(this,ReadyService::class.java).setAction("stop"),flags)
        val text=when {
            recording -> "Microphone in use for dictation"
            VoiceKeyboard.visible -> "Voice keyboard ready · Mic idle"
            KeylessService.running==null -> "Floating mic disconnected · Tap for setup"
            !Settings.enabled -> "Floating mic paused · Mic idle"
            else -> "Floating mic ready · Mic idle"
        }
        return Notification.Builder(this,CHANNEL).apply {
            setSmallIcon(R.drawable.ic_mic); setContentTitle("Keyless Local Plus")
            setContentText(text); setContentIntent(open); setOngoing(true)
            setOnlyAlertOnce(true); setShowWhen(false); setCategory(Notification.CATEGORY_SERVICE)
            if(Build.VERSION.SDK_INT>=31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,"Stop Always ready",stop).build())
        }.build()
    }
    override fun onDestroy() {
        active=false
        Bus.remove(changed)
        Bus.send("ready")
        super.onDestroy()
    }
}
