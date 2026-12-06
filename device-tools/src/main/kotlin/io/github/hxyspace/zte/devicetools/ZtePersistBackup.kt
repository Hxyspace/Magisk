package io.github.hxyspace.zte.devicetools

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.FileDescriptor
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.util.UUID

internal class BackupMountUnavailable(cause: Throwable? = null) : IOException(cause)
internal class InvalidDefaultValue : IOException()
internal class LegacyPasswordRequired : IOException()
internal class InvalidExistingBackup : IOException()

internal class ZtePersistBackup {
    fun hasBackup(): Boolean = openMount().use { mount ->
        openFolder(mount, create = false)?.use { readRecord(it) != null } ?: false
    }

    // The password for new records lives on the same root-only mount so a data wipe
    // cannot strand the original IMEIs. Older developer builds used a user password.
    fun original(beforeChange: Identifiers?, legacyPassword: String?): Identifiers? = openMount().use { mount ->
        val folder = openFolder(mount, create = beforeChange != null) ?: return null
        folder.use {
            val existing = readRecord(folder)
            if (existing == null && beforeChange == null) return null
            if (existing == null && !Imei.isValid(beforeChange?.first)) throw InvalidDefaultValue()
            val secret = password(folder, existing == null, legacyPassword)
            try {
                if (existing == null) {
                    val pair = checkNotNull(beforeChange)
                    val snapshot = BackupSnapshot(checkNotNull(pair.first), checkNotNull(pair.second),
                        android.os.Build.FINGERPRINT, System.currentTimeMillis())
                    publish(folder, FILE, BackupEnvelope.encrypt(snapshot, secret))
                }
                val record = existing ?: readRecord(folder) ?: throw IOException()
                val decoded = BackupEnvelope.decrypt(record, secret)
                Identifiers(decoded.first, decoded.second)
            } catch (_: java.security.GeneralSecurityException) {
                throw InvalidExistingBackup()
            } finally {
                secret.fill('\u0000')
            }
        }
    }

    private fun password(folder: ParcelFileDescriptor, create: Boolean, legacy: String?): CharArray {
        val path = "${descriptorPath(folder)}/original.key"
        val device = Os.fstat(folder.fileDescriptor).st_dev
        var key = readFile(path, device)
        if (key == null && create) {
            val fresh = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
            publish(folder, "original.key", fresh)
            key = readFile(path, device) ?: throw IOException()
        }
        if (key == null) return legacy?.toCharArray() ?: throw LegacyPasswordRequired()
        if (key.size != 32) throw InvalidExistingBackup()
        return android.util.Base64.encodeToString(key, android.util.Base64.NO_WRAP).toCharArray()
    }

    private fun publish(folder: ParcelFileDescriptor, name: String, envelope: ByteArray): Boolean {
        val dirFd = folder.fileDescriptor
        val device = Os.fstat(dirFd).st_dev
        val path = descriptorPath(folder)
        val staging = "$path/.pending-${UUID.randomUUID()}"
        val destination = "$path/$name"
        val file = Os.open(
            staging,
            OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_EXCL or
                OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC,
            FILE_MODE,
        )
        try {
            try {
                var offset = 0
                while (offset < envelope.size) {
                    val count = Os.write(file, envelope, offset, envelope.size - offset)
                    if (count <= 0) throw IOException("Incomplete backup write")
                    offset += count
                }
                Os.fsync(file)
            } finally {
                Os.close(file)
            }
            checkBytes(envelope, readFile(staging, device))
            // A hard link publishes the fully synced file without replacing the destination.
            try {
                Os.link(staging, destination)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EEXIST) return false
                throw e
            }
            Os.fsync(dirFd)
            checkBytes(envelope, readFile(destination, device))
            return true
        } finally {
            Files.deleteIfExists(Paths.get(staging))
            Os.fsync(dirFd)
        }
    }

    private fun checkBytes(expected: ByteArray, actual: ByteArray?) {
        if (!expected.contentEquals(actual)) throw IOException("Backup readback did not match")
    }

    private fun openMount(): ParcelFileDescriptor {
        val block = try {
            Os.stat(BLOCK)
        } catch (e: ErrnoException) {
            throw BackupMountUnavailable(e)
        }
        val mount = try {
            openDirectory(MOUNT)
        } catch (e: ErrnoException) {
            throw BackupMountUnavailable(e)
        }
        try {
            val mounted = Os.fstat(mount.fileDescriptor)
            if (!OsConstants.S_ISBLK(block.st_mode) || mounted.st_dev != block.st_rdev ||
                mounted.st_dev == Os.stat("/mnt/vendor").st_dev ||
                mounted.st_uid != 0 || mounted.st_mode and GROUP_OR_WORLD_WRITE != 0 ||
                !hasPersistMount()
            ) {
                throw BackupMountUnavailable()
            }
            return mount
        } catch (e: Exception) {
            mount.close()
            throw e
        }
    }

    private fun hasPersistMount(): Boolean =
        Files.newBufferedReader(Paths.get("/proc/self/mountinfo")).useLines { lines ->
            lines.any { line ->
                val fields = line.split(' ')
                val separator = fields.indexOf("-")
                separator >= 6 && fields.getOrNull(separator + 1) == "ext4" &&
                    fields[3] == "/" && fields[4] == MOUNT
            }
        }

    private fun openFolder(mount: ParcelFileDescriptor, create: Boolean): ParcelFileDescriptor? {
        val path = "${descriptorPath(mount)}/$DIRECTORY"
        val device = Os.fstat(mount.fileDescriptor).st_dev
        val folder = try {
            openDirectory(path)
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.ENOENT) throw e
            if (!create) return null
            try {
                Os.mkdir(path, DIR_MODE)
            } catch (mkdir: ErrnoException) {
                if (mkdir.errno != OsConstants.EEXIST) throw mkdir
            }
            openDirectory(path)
        }
        try {
            val info = Os.fstat(folder.fileDescriptor)
            if (!isPrivate(info, device, DIR_MODE)) {
                throw IOException("Unexpected backup directory owner, mode or mount")
            }
            if (create) Os.fsync(mount.fileDescriptor)
            return folder
        } catch (e: Exception) {
            folder.close()
            throw e
        }
    }

    private fun openDirectory(path: String): ParcelFileDescriptor {
        val file = Os.open(path, READ_FLAGS, 0)
        return try {
            if (!OsConstants.S_ISDIR(Os.fstat(file).st_mode)) {
                throw IOException("Backup path is not a directory")
            }
            ParcelFileDescriptor.dup(file)
        } finally {
            Os.close(file)
        }
    }

    private fun readRecord(folder: ParcelFileDescriptor): ByteArray? {
        val path = "${descriptorPath(folder)}/$FILE"
        val device = Os.fstat(folder.fileDescriptor).st_dev
        return readFile(path, device)?.also {
            if (!BackupEnvelope.isEnvelope(it)) throw InvalidExistingBackup()
        }
    }

    private fun readFile(path: String, device: Long): ByteArray? {
        val file = try {
            Os.open(path, READ_FLAGS, 0)
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.ENOENT) return null
            if (e.errno == OsConstants.ELOOP) throw InvalidExistingBackup()
            throw e
        }
        try {
            val info = Os.fstat(file)
            if (!OsConstants.S_ISREG(info.st_mode) || !isPrivate(info, device, FILE_MODE) ||
                info.st_size !in 1L..BackupEnvelope.MAX_BYTES.toLong()
            ) {
                throw InvalidExistingBackup()
            }
            return ByteArray(info.st_size.toInt()).also { data ->
                var offset = 0
                while (offset < data.size) {
                    val count = Os.read(file, data, offset, data.size - offset)
                    if (count <= 0) throw InvalidExistingBackup()
                    offset += count
                }
            }
        } finally {
            Os.close(file)
        }
    }

    private fun descriptorPath(descriptor: ParcelFileDescriptor) = "/proc/self/fd/${descriptor.fd}"

    private fun isPrivate(info: StructStat, device: Long, mode: Int): Boolean =
        info.st_uid == 0 && info.st_dev == device && info.st_mode and PERMISSION_BITS == mode

    private companion object {
        const val MOUNT = "/mnt/vendor/persist"
        const val BLOCK = "/dev/block/by-name/ztepersist"
        const val DIRECTORY = "device-manager"
        const val FILE = "original-imeis.zdm"
        const val DIR_MODE = 0x1C0 // 0700
        const val FILE_MODE = 0x180 // 0600
        const val PERMISSION_BITS = 0xFFF // 07777
        const val GROUP_OR_WORLD_WRITE = 0x12 // 0022
        val READ_FLAGS = OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or
            OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC
    }
}
