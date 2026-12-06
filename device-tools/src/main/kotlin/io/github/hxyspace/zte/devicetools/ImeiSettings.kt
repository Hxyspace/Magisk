package io.github.hxyspace.zte.devicetools

/** Runs on the serialized root service. Only an explicit edit can create defaults. */
internal class ImeiSettings(
    private val read: () -> Identifiers,
    private val writeFirst: (String) -> Boolean?,
    private val original: (beforeChange: Identifiers?, legacyPassword: String?) -> Identifiers?,
) {
    fun apply(expected: Identifiers, replacement: String?, password: String?): Int {
        val before = read()
        if (!before.complete || expected != before) return R.string.changed
        if (replacement != null) {
            if (!Imei.isValid(replacement)) return R.string.invalid
            if (replacement == before.first) return R.string.unchanged
        }
        val defaults = original(before.takeIf { replacement != null }, password) ?: return R.string.no_default
        if (defaults.second != before.second) return R.string.other_device
        val defaultFirst = defaults.first
        if (defaultFirst == null || !Imei.isValid(defaultFirst)) return R.string.invalid_default
        val target = replacement ?: defaultFirst
        if (target == before.first) return R.string.already_default
        val accepted = writeFirst(target)
        val after = read()
        return when {
            after.second != null && after.second != before.second -> R.string.second_changed
            after.first == target && after.second == before.second ->
                if (replacement == null) R.string.restored else R.string.modified
            accepted == false && before == after -> R.string.rejected
            else -> R.string.unconfirmed
        }
    }
}
