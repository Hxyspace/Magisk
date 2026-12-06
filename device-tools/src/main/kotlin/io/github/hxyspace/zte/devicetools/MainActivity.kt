package io.github.hxyspace.zte.devicetools

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.hxyspace.zte.devicetools.databinding.ActivityDeviceManagerBinding
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: DeviceViewModel by viewModels()
    private lateinit var views: ActivityDeviceManagerBinding
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ActivityDeviceManagerBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.refresh.setOnClickListener { model.refresh() }
        views.editFirst.setOnClickListener { edit(model.screen.value.pair) }
        views.restore.setOnClickListener { confirmRestore(model.screen.value.pair) }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.screen.collect(::render) } }
    }

    private fun render(state: DeviceScreen) {
        val missing = getString(R.string.missing)
        views.imeiFirst.text = state.pair.first ?: missing
        views.imeiSecond.text = state.pair.second ?: missing
        views.refresh.isEnabled = !state.busy
        views.editFirst.isEnabled = !state.busy && state.pair.complete
        views.restore.isVisible = state.hasBackup
        views.restore.isEnabled = views.editFirst.isEnabled
        val msg = if (state.busy) R.string.working else state.message
        views.message.isVisible = msg != null
        views.message.text = msg?.let(::getString)
        if (state.legacy != null && dialog == null) legacyPassword(state.legacy)
    }

    private fun edit(pair: Identifiers) {
        inputDialog(R.string.edit, getString(R.string.current_value, pair.first), R.string.input_hint,
            InputType.TYPE_CLASS_NUMBER, R.string.save) { value ->
            when {
                !Imei.isValid(value) -> R.string.invalid
                value == pair.first -> R.string.unchanged
                else -> { model.change(pair, value); null }
            }
        }
    }

    private fun confirmRestore(pair: Identifiers) {
        show(AlertDialog.Builder(this)
            .setTitle(R.string.restore_title).setMessage(R.string.restore_detail)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.restore) { _, _ -> model.change(pair, null) }.create())
    }

    private fun legacyPassword(request: PendingChange) {
        inputDialog(R.string.legacy_password, getString(R.string.legacy_detail), R.string.password,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, R.string.continue_action) { value ->
            if (value.length < BackupEnvelope.MIN_PASSWORD_LENGTH) R.string.invalid_password
            else { model.change(request.expected, request.target, value); null }
        }
        dialog?.setOnCancelListener { model.dismissLegacy() }
        dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener { model.dismissLegacy(); dialog?.dismiss() }
    }

    private fun inputDialog(title: Int, detail: String, hintId: Int, type: Int, action: Int, submit: (String) -> Int?) {
        val input = EditText(this).apply {
            setSingleLine()
            inputType = type
            setHint(hintId)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
        }
        val inset = (24 * resources.displayMetrics.density).toInt()
        val holder = FrameLayout(this).apply { setPadding(inset, inset / 2, inset, 0); addView(input) }
        val prompt = AlertDialog.Builder(this).setTitle(title).setMessage(detail).setView(holder)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(action, null).create()
        show(prompt)
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val error = submit(input.text.toString())
            if (error == null) prompt.dismiss() else input.error = getString(error)
        }
    }

    private fun show(prompt: AlertDialog) {
        dialog = prompt
        prompt.setOnDismissListener { if (dialog === prompt) dialog = null }
        prompt.show()
        prompt.window?.setBackgroundDrawableResource(R.drawable.dialog_surface)
    }

    override fun onDestroy() {
        dialog?.dismiss()
        super.onDestroy()
    }
}
