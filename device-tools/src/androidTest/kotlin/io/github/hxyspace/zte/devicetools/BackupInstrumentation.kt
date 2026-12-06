package io.github.hxyspace.zte.devicetools

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

private val baseline = Identifiers("000000001234566", "000000006543219")
private const val newValue = "260531793113837"

class DemoApplication : DeviceManagerApp() {
    internal override fun device(): DeviceAccess = object : DeviceAccess {
        private var pair = baseline
        private var defaults: Identifiers? = null
        private val settings = ImeiSettings({ pair }, { pair = pair.copy(first = it); true },
            { current, _ -> (defaults ?: current).also { defaults = it } })
        override suspend fun read() = DeviceReading(pair, defaults != null)
        override suspend fun change(expected: Identifiers, replacement: String?, password: String?) =
            settings.apply(expected, replacement, password)
    }
}

class BackupInstrumentation : Instrumentation() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, DemoApplication::class.java.name, context)

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val results = Bundle()
        try {
            check(Build.HARDWARE in setOf("ranchu", "goldfish"))
            verifyOperations()
            checkScreens()
            results.putString("result", "query parsing, write guards, edit, restore, repeated restore and screenshots passed")
            finish(Activity.RESULT_OK, results)
        } catch (e: Throwable) {
            results.putString("failure", e.stackTraceToString())
            finish(Activity.RESULT_CANCELED, results)
        }
    }

    private fun verifyOperations() {
        check(Imei.isValid(baseline.first) && Imei.isValid(baseline.second) && Imei.isValid(newValue))
        val query = "+SPIMEI: 0,\"${baseline.first}\"\r\n+SPIMEI: 1,\"${baseline.second}\"\r\nOK"
        check(ModemIdentifiers.parseQuery(query, 0) == baseline)
        check(ModemIdentifiers.parseQuery(baseline.second!!, 1) == Identifiers(second = baseline.second))
        check(ModemIdentifiers.parseQuery(query + "\r\nERROR", 0) == Identifiers())
        check(ModemIdentifiers.decodeParcel("Result: Parcel(00000000 00000002 004b004f)") == "OK")
        check(ModemIdentifiers.decodeParcel("Result: Parcel(00000000 00000005 004b004f)") == null)
        var writes = 0
        var saves = 0
        var pair = baseline
        val s = ImeiSettings({ pair }, { writes++; false }, { _, _ -> saves++; baseline })
        check(s.apply(pair, "111", null) == R.string.invalid)
        check(s.apply(pair, pair.first, null) == R.string.unchanged)
        check(s.apply(pair.copy(first = newValue), newValue, null) == R.string.changed)
        check(writes == 0 && saves == 0)
        check(s.apply(pair, newValue, null) == R.string.rejected && writes == 1)
        val unknown = ImeiSettings({ pair }, { true }, { _, _ -> baseline })
        check(unknown.apply(pair, newValue, null) == R.string.unconfirmed)
        val wrongSlot = ImeiSettings({ pair }, { pair = Identifiers(it, it); true }, { _, _ -> baseline })
        check(wrongSlot.apply(pair, newValue, null) == R.string.second_changed)
        check(s.apply(pair, null, null) == R.string.other_device)
    }

    private fun checkScreens() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        node(baseline.first!!)
        capture("01-home")
        check(uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("恢复默认").isEmpty())
        val icon = targetContext.packageManager.getApplicationIcon(targetContext.packageName)
        val bitmap = Bitmap.createBitmap(288, 288, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, bitmap.width, bitmap.height)
        icon.draw(android.graphics.Canvas(bitmap))
        File(targetContext.cacheDir, "launcher.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        click("修改 IMEI 1")
        node("保存修改")
        capture("02-edit")
        input("123")
        click("保存修改")
        node("123")
        input(newValue)
        click("保存修改")
        node("IMEI 1 已更新")
        node(newValue)
        node(baseline.second!!)
        click("恢复默认")
        node("恢复默认 IMEI 1？")
        capture("03-restore")
        click("取消")
        node(newValue)
        click("恢复默认")
        click("恢复默认", button = true)
        node("已恢复默认 IMEI 1")
        node(baseline.first!!)
        click("恢复默认")
        click("恢复默认", button = true)
        node("当前已是默认值")
        runOnMainSync { activity.finish() }
    }

    private fun node(text: String, button: Boolean = false): AccessibilityNodeInfo {
        repeat(60) {
            val result = uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text)?.firstOrNull {
                (it.text?.toString() == text || it.hintText?.toString() == text) &&
                    (!button || it.viewIdResourceName == "android:id/button1" || it.className == "android.widget.Button")
            }
            if (result != null) return result
            SystemClock.sleep(100)
        }
        error("Missing UI element: $text")
    }

    private fun click(text: String, button: Boolean = false) {
        check(node(text, button).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        waitForIdleSync()
        SystemClock.sleep(200)
    }

    private fun input(value: String) {
        val root = checkNotNull(uiAutomation.rootInActiveWindow)
        fun field(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isEditable) return n
            return (0 until n.childCount).firstNotNullOfOrNull { n.getChild(it)?.let(::field) }
        }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        check(checkNotNull(field(root)).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
    }

    private fun capture(name: String) {
        uiAutomation.waitForIdle(250, 3000)
        val bmp = checkNotNull(uiAutomation.takeScreenshot())
        File(targetContext.cacheDir, "$name.png").outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bmp.recycle()
    }
}

/** Invoke with app_process on the emulator's isolated ext4 mount. */
object StorageCheck {
    @JvmStatic fun main(args: Array<String>) {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && android.os.Process.myUid() == 0)
        val store = ZtePersistBackup()
        when (args.single()) {
            "absent" -> check(runCatching { store.original(baseline, null) }.exceptionOrNull() is BackupMountUnavailable)
            "new" -> {
                check(!store.hasBackup())
                check(store.original(null, null) == null)
                check(runCatching { store.original(baseline.copy(first = "000000001234567"), null) }.exceptionOrNull() is InvalidDefaultValue)
                check(!store.hasBackup())
                check(store.original(null, null) == null)
                check(store.original(baseline, null) == baseline)
                check(store.hasBackup())
                check(store.original(baseline.copy(first = newValue), null) == baseline)
            }
            "reopen" -> check(store.original(null, null) == baseline)
            "legacy" -> {
                check(runCatching { store.original(null, null) }.exceptionOrNull() is LegacyPasswordRequired)
                check(store.original(null, "emulator-only") == Identifiers(newValue, "000000000000000"))
            }
            else -> error("Unknown check")
        }
        println("Storage check passed: ${args.single()}")
    }
}
