package io.github.hxyspace.zte.devicetools

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.system.ErrnoException
import com.topjohnwu.superuser.ipc.RootService
import java.io.IOException

class BackupService : RootService() {
    private val store = ZtePersistBackup()
    private val settings = ImeiSettings(ModemIdentifiers::readVendor, ModemIdentifiers::writeFirst,
        store::original)

    override fun onBind(intent: Intent): IBinder = object : IZteBackup.Stub() {
        private fun checkCaller() {
            if (Process.myUid() != 0 || Binder.getCallingUid() != applicationInfo.uid) {
                throw SecurityException("Device access denied")
            }
        }

        @Synchronized
        override fun readIdentifiers(): Array<String?> {
            checkCaller()
            val pair = ModemIdentifiers.readVendor()
            return arrayOf(pair.first, pair.second)
        }

        @Synchronized
        override fun hasBackup(): Boolean {
            checkCaller()
            return try {
                store.hasBackup()
            } catch (_: IOException) {
                false
            } catch (_: ErrnoException) {
                false
            }
        }

        @Synchronized
        override fun applyChange(first: String, second: String, replacement: String?, password: String?): Int {
            checkCaller()
            return try {
                settings.apply(Identifiers(first, second), replacement, password)
            } catch (_: InvalidDefaultValue) {
                R.string.invalid_default
            } catch (_: LegacyPasswordRequired) {
                R.string.legacy_password
            } catch (_: BackupMountUnavailable) {
                R.string.no_mount
            } catch (_: InvalidExistingBackup) {
                R.string.invalid_backup
            } catch (_: IOException) {
                R.string.storage_error
            } catch (_: ErrnoException) {
                R.string.storage_error
            }
        }
    }
}
