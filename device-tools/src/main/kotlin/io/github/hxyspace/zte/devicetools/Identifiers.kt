package io.github.hxyspace.zte.devicetools

internal data class Identifiers(val first: String? = null, val second: String? = null) {
    val complete: Boolean get() = first != null && second != null

    fun fillFrom(other: Identifiers): Identifiers {
        if (conflicts(first, other.first, other.second) || conflicts(second, other.second, other.first)) {
            return this
        }
        return Identifiers(first ?: other.first, second ?: other.second)
    }

    private fun conflicts(known: String?, matched: String?, opposite: String?): Boolean =
        known != null && (known == opposite || matched != null && known != matched)
}

internal object Imei {
    private val decimal = Regex("[0-9]{15}")

    fun hasFormat(value: String?): Boolean = value != null && decimal.matches(value)

    fun isValid(value: String?): Boolean {
        if (value == null || !hasFormat(value)) return false
        var sum = 0
        value.forEachIndexed { index, character ->
            var digit = character - '0'
            if (index % 2 != 0) {
                digit *= 2
                if (digit > 9) digit -= 9
            }
            sum += digit
        }
        return sum % 10 == 0
    }
}
