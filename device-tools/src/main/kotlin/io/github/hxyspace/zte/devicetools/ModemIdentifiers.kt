package io.github.hxyspace.zte.devicetools

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object ModemIdentifiers {
    private val parcelWord = Regex("\\b[0-9a-fA-F]{8}\\b")
    private val lineOffset = Regex("^\\s*0x[0-9a-fA-F]+:\\s*")
    private val imei = Regex("(?<![0-9])[0-9]{15}(?![0-9])")
    private val rejection = Regex("(?im)^\\s*(?:ERROR|\\+CM[ES] ERROR[^\\r\\n]*)\\s*$")

    fun readFramework(context: Context): Identifiers {
        val phone = context.getSystemService(TelephonyManager::class.java) ?: return Identifiers()
        @SuppressLint("MissingPermission")
        fun slot(index: Int) = runCatching { phone.getImei(index) }.getOrNull()?.takeIf(Imei::hasFormat)
        return Identifiers(slot(0), slot(1))
    }

    fun readVendor(): Identifiers {
        if (Build.VERSION.SDK_INT != 33) return Identifiers()
        fun query(index: Int) = command(index, "AT+SPIMEI?")?.let { parseQuery(it, index) } ?: Identifiers()
        val first = query(0)
        if (first.complete) return first
        val result = first.fillFrom(query(1))
        if (result.complete && result.first != result.second) return result
        fun serial(index: Int) = command(index, "AT+CGSN")?.let { imei.findAll(it).singleOrNull()?.value }
        val a = result.first ?: serial(0)
        val b = result.second?.takeUnless { it == a } ?: serial(1)
        return Identifiers(a, b.takeUnless { it == a })
    }

    private val tagged = Regex("""(?i)(?:\+SPIMEI\s*:\s*|(?:^|[\r\n,])\s*)([01])\s*[,：:]\s*"?([0-9]{15})(?![0-9])""")

    internal fun parseQuery(reply: String, slot: Int): Identifiers {
        if (rejection.containsMatchIn(reply)) return Identifiers()
        val fields = tagged.findAll(reply).map { it.groupValues }.toList()
        if (fields.isNotEmpty()) {
            fun value(id: String) = fields.filter { it[1] == id }.map { it[2] }.distinct().singleOrNull()
            return Identifiers(value("0"), value("1"))
        }
        val value = imei.findAll(reply).singleOrNull()?.value
        return if (slot == 0) Identifiers(first = value) else Identifiers(second = value)
    }

    fun writeFirst(value: String): Boolean? {
        require(Imei.isValid(value))
        if (Build.VERSION.SDK_INT != 33) return false
        val reply = command(0, "AT+SPIMEI=0,\"$value\"") ?: return null
        return when {
            rejection.containsMatchIn(reply) -> false
            reply.trim().endsWith("OK", ignoreCase = true) -> true
            else -> null
        }
    }

    private fun command(slot: Int, at: String): String? {
        val process = try {
            ProcessBuilder("/system/bin/service", "call", "vendor.sprd.hardware.log.ILogControl/default",
                "1", "s16", "miscserver", "s16", "sendAt $slot $at").redirectErrorStream(true).start()
        } catch (_: IOException) {
            return null
        }
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) return null
            val reply = process.inputStream.use { it.readNBytes(4097) }
            return if (reply.size <= 4096) decodeParcel(reply.toString(Charsets.US_ASCII)) else null
        } catch (_: IOException) {
            return null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        } finally {
            process.destroyForcibly()
        }
    }

    internal fun decodeParcel(reply: String): String? {
        val words = reply.substringAfter("Parcel(", "").lineSequence().flatMap { line ->
            parcelWord.findAll(line.substringBefore('\'').replaceFirst(lineOffset, ""))
        }.map { it.value.toLong(16) }.iterator()
        if (!words.hasNext() || words.next() != 0L || !words.hasNext()) return null
        val length = words.next()
        if (length !in 1..2048) return null
        val text = buildString {
            while (words.hasNext() && this.length < length) {
                val word = words.next()
                append((word and 0xFFFF).toInt().toChar())
                if (this.length < length) append((word ushr 16).toInt().toChar())
            }
        }
        return text.takeIf { it.length.toLong() == length }
    }
}
