package io.github.hxyspace.zte.devicetools

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal class RootUnavailable : IOException()

internal data class DeviceReading(val pair: Identifiers, val hasBackup: Boolean = false)

internal interface DeviceAccess {
    suspend fun read(): DeviceReading
    suspend fun change(expected: Identifiers, replacement: String?, password: String?): Int
}

internal class ZteDevice(private val context: Context) : DeviceAccess {
    override suspend fun read(): DeviceReading {
        val ordinary = withContext(Dispatchers.IO) { ModemIdentifiers.readFramework(context) }
        val fallback = DeviceReading(ordinary)
        if (android.os.Build.VERSION.SDK_INT != 33) return fallback

        return try {
            withService { service ->
                val vendor = service.readIdentifiers()
                val pair = if (vendor?.size == 2) Identifiers(vendor[0], vendor[1]).fillFrom(ordinary) else ordinary
                DeviceReading(pair, service.hasBackup())
            }
        } catch (_: RootUnavailable) {
            fallback
        } catch (_: RemoteException) {
            fallback
        }
    }

    override suspend fun change(expected: Identifiers, replacement: String?, password: String?): Int =
        withService { it.applyChange(checkNotNull(expected.first), checkNotNull(expected.second), replacement, password) }

    private suspend fun <T> withService(request: (IZteBackup) -> T): T {
        val isRoot = withContext(Dispatchers.IO) {
            try {
                Shell.getShell().isRoot
            } catch (_: RuntimeException) {
                false
            }
        }
        if (!isRoot) throw RootUnavailable()
        return withContext(Dispatchers.Main.immediate) {
            val connection = BackupConnection()
            try {
                val service = withTimeoutOrNull(20_000) { connection.bind() } ?: throw RootUnavailable()
                withContext(Dispatchers.IO) { request(service) }
            } finally {
                RootService.unbind(connection)
            }
        }
    }

    private inner class BackupConnection : ServiceConnection {
        private var listener: ((IZteBackup?) -> Unit)? = null

        suspend fun bind(): IZteBackup? = suspendCancellableCoroutine { continuation ->
            listener = { service ->
                if (continuation.isActive) continuation.resume(service)
            }
            try {
                RootService.bind(Intent(context, BackupService::class.java), this)
            } catch (_: RuntimeException) {
                result(null)
            }
        }

        private fun result(service: IZteBackup?) {
            val callback = listener
            listener = null
            callback?.invoke(service)
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            result(IZteBackup.Stub.asInterface(service))
        }

        override fun onServiceDisconnected(name: ComponentName) {
            result(null)
        }
    }
}
