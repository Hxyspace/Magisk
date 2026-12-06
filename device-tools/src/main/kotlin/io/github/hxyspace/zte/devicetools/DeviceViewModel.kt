package io.github.hxyspace.zte.devicetools

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class DeviceScreen(
    val pair: Identifiers = Identifiers(),
    val hasBackup: Boolean = false,
    val busy: Boolean = false,
    val message: Int? = null,
    val legacy: PendingChange? = null,
)

internal data class PendingChange(val expected: Identifiers, val target: String?)

internal class DeviceViewModel(app: Application) : AndroidViewModel(app) {
    private val device = (app as DeviceManagerApp).device()
    private val state = MutableStateFlow(DeviceScreen())
    val screen = state.asStateFlow()

    init { refresh() }

    fun refresh() = perform(null, null)

    fun change(expected: Identifiers, target: String?, password: String? = null) =
        perform(PendingChange(expected, target), password)

    fun dismissLegacy() { state.value = state.value.copy(legacy = null) }

    private fun perform(request: PendingChange?, password: String?) {
        if (state.value.busy) return
        state.value = state.value.copy(busy = true, message = null, legacy = null)
        viewModelScope.launch {
            var result: Int? = null
            var reading = DeviceReading(Identifiers())
            try {
                if (request != null) result = device.change(request.expected, request.target, password)
                reading = device.read()
                if (result == null && !reading.pair.complete) result = R.string.read_failed
            } catch (e: CancellationException) {
                throw e
            } catch (_: RootUnavailable) {
                result = R.string.no_root
                reading = DeviceReading(state.value.pair)
            } catch (_: Exception) {
                result = if (request == null) R.string.read_failed else R.string.unconfirmed
            }
            state.value = if (result == R.string.legacy_password) DeviceScreen(reading.pair, reading.hasBackup, legacy = request)
                else DeviceScreen(reading.pair, reading.hasBackup, message = result)
        }
    }
}
