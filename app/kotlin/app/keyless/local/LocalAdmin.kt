package app.keyless.local

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.keyless.local.data.Bus

/** Optional standard registration only. No remote actions or device control policies. */
class LocalAdmin:DeviceAdminReceiver() {
    override fun onEnabled(context:Context,intent:Intent) { Bus.send("admin") }
    override fun onDisabled(context:Context,intent:Intent) { Bus.send("admin") }
    companion object {
        fun component(c:Context)=ComponentName(c,LocalAdmin::class.java)
        fun active(c:Context)=runCatching { c.getSystemService(DevicePolicyManager::class.java).isAdminActive(component(c)) }.getOrDefault(false)
        fun request(c:Context)=Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,component(c))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,"Optional registration. No device policies. Accessibility and dictation work independently.")
        fun remove(c:Context)=c.getSystemService(DevicePolicyManager::class.java).removeActiveAdmin(component(c))
    }
}
