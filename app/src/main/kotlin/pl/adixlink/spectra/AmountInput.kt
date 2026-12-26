package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.adixlink.spectra.core.Format
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

class AmountInput(private val decimals: Int, private val price: () -> Double?, private val available: () -> BigInteger) {
    private val places = if (decimals > LONG) MOST_PLACES else decimals
    var typed by mutableStateOf("0")
        private set
    var cash by mutableStateOf("0")
        private set
    var money by mutableStateOf((price() ?: 0.0) > 0)
        private set
    var max by mutableStateOf(false)
        private set

    val amount: BigInteger get() = Format.parse(typed, decimals)
    val worth: Double? get() = price()?.let { BigDecimal(amount, decimals).toDouble() * it }
    val priced: Boolean get() = (price() ?: 0.0) > 0
    val part: Float get() = available().let { if (it.signum() == 0) 0f else (amount.toDouble() / it.toDouble()).coerceIn(0.0, 1.0).toFloat() }

    fun press(key: Char) {
        max = false
        if (money && priced) spendOn(next(cash, key, 2)) else typed = next(typed, key, places)
    }

    fun erase() {
        max = false
        if (money && priced) spendOn(cash.dropLast(1).ifEmpty { "0" }) else typed = typed.dropLast(1).ifEmpty { "0" }
    }

    fun toggle() {
        if (money) money = false
        else if (priced) {
            money = true
            matchCash()
        }
    }

    fun useMax() {
        max = true
        set(available())
    }

    fun share(part: Float) {
        if (part >= 0.98f) return useMax()
        max = false
        typed = Format.share(available(), decimals, if (part < 0.02f) 0f else part)
        matchCash()
    }

    fun set(units: BigInteger) {
        typed = BigDecimal(units, decimals).setScale(places, RoundingMode.DOWN).let { if (it.signum() == 0) "0" else it.stripTrailingZeros().toPlainString() }
        matchCash()
    }

    fun still(units: BigInteger, everything: Boolean): Boolean = max == everything && (everything || amount == units)

    private fun matchCash() {
        val rate = price()?.takeIf { it > 0 } ?: return
        cash = BigDecimal(amount, decimals).multiply(BigDecimal.valueOf(rate)).setScale(2, RoundingMode.DOWN).stripTrailingZeros().toPlainString()
    }

    private fun spendOn(text: String) {
        val rate = price()?.takeIf { it > 0 } ?: return
        cash = text
        val units = (text.toBigDecimalOrNull() ?: BigDecimal.ZERO).divide(BigDecimal.valueOf(rate), places, RoundingMode.DOWN)
        typed = if (units.signum() == 0) "0" else units.stripTrailingZeros().toPlainString()
    }

    private fun next(text: String, key: Char, places: Int): String {
        val after = text.substringAfter('.', "").length
        return when {
            key == '.' -> if ('.' in text || places == 0) text else "$text."
            text == "0" -> key.toString()
            '.' in text && after >= places || text.length >= 18 -> text
            else -> text + key
        }
    }

    private companion object {
        const val LONG = 12
        const val MOST_PLACES = 9
    }
}
