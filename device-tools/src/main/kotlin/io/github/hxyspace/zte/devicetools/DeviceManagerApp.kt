package io.github.hxyspace.zte.devicetools

import android.app.Application
import com.topjohnwu.superuser.Shell
import java.io.File

open class DeviceManagerApp : Application() {
    internal open fun device(): DeviceAccess = ZteDevice(this)

    override fun onCreate() {
        super.onCreate()
        val builder = Shell.Builder.create().setTimeout(15).setFlags(Shell.FLAG_MOUNT_MASTER)
        // The emulator can expose the system su before Magisk on PATH.
        listOf("/debug_ramdisk/su", "/sbin/su").firstOrNull { File(it).canExecute() }?.let {
            builder.setCommands(it, "--mount-master")
        }
        Shell.setDefaultBuilder(builder)
    }
}
