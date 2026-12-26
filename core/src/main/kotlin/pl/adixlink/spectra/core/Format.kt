package pl.adixlink.spectra.core

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

object Format {
    const val MINUS = "−"
    const val CLOSE = 8

    fun usd(value: Double): String {
        val size = abs(value)
        val sign = if (value < 0) MINUS else ""
        if (size == 0.0 || size >= 1) return sign + "$" + grouped(BigDecimal(size).setScale(2, RoundingMode.HALF_UP), 2)
        val rounded = BigDecimal(size).round(MathContext(if (size >= 0.01) 3 else 4, RoundingMode.HALF_UP)).stripTrailingZeros()
        return sign + "$" + grouped(rounded, 2)
    }

    fun total(value: Double): String = if (value > 0 && value < 0.01) "under $0.01" else "$" + grouped(BigDecimal(value).setScale(2, RoundingMode.HALF_UP), 2)

    fun bigUsd(value: Double): String = when {
        value >= 1e12 -> "$%.2fT".format(Locale.US, value / 1e12)
        value >= 1e9 -> "$%.2fB".format(Locale.US, value / 1e9)
        value >= 1e6 -> "$%.2fM".format(Locale.US, value / 1e6)
        value >= 1e3 -> "$%.1fK".format(Locale.US, value / 1e3)
        else -> usd(value)
    }

    fun signedUsd(value: Double): String = (if (value < 0) MINUS else "+") + usd(abs(value))

    fun percent(value: Double): String {
        val rounded = BigDecimal(abs(value)).setScale(1, RoundingMode.HALF_UP)
        val sign = if (rounded.signum() == 0) "" else if (value < 0) MINUS else "+"
        return "$sign${grouped(rounded, 1)}%"
    }

    fun amount(raw: BigInteger, decimals: Int): String {
        val value = BigDecimal(raw.abs(), decimals)
        val places = when {
            value >= BigDecimal(1000) -> 2
            value >= BigDecimal.ONE -> 4
            else -> minOf(decimals, value.scale() - value.precision() + 4).coerceAtLeast(0)
        }
        return grouped(value.setScale(minOf(places, maxOf(decimals, 0)), RoundingMode.DOWN).stripTrailingZeros(), 0)
    }

    fun exact(raw: BigInteger, decimals: Int): String = grouped(BigDecimal(raw.abs(), decimals).stripTrailingZeros(), 0)

    fun close(raw: BigInteger, decimals: Int): String {
        val value = BigDecimal(raw.abs(), decimals)
        val cut = value.setScale(minOf(CLOSE, decimals), RoundingMode.DOWN)
        return if (cut.signum() == 0 && value.signum() != 0) "under 0.00000001" else grouped(cut.stripTrailingZeros(), 0)
    }

    fun plain(value: BigDecimal): String = grouped(value, maxOf(0, value.scale()))

    fun typed(raw: BigInteger, decimals: Int): String = BigDecimal(raw, decimals).stripTrailingZeros().toPlainString()

    fun share(available: BigInteger, decimals: Int, part: Float): String {
        val all = BigDecimal(available, decimals)
        if (available.signum() <= 0 || part <= 0) return "0"
        if (part >= 1) return typed(available, decimals)
        val places = minOf(decimals, 3 - (all.precision() - all.scale()))
        val value = all.multiply(BigDecimal(part.toDouble())).setScale(places, RoundingMode.DOWN)
        return if (value.signum() == 0) "0" else value.stripTrailingZeros().toPlainString()
    }

    fun parse(text: String, decimals: Int): BigInteger = text.toBigDecimalOrNull()?.movePointRight(decimals)?.setScale(0, RoundingMode.DOWN)?.toBigInteger() ?: BigInteger.ZERO

    private fun grouped(value: BigDecimal, minimum: Int): String =
        DecimalFormat("#,##0", DecimalFormatSymbols(Locale.US)).apply {
            minimumFractionDigits = minimum
            maximumFractionDigits = maxOf(minimum, value.scale())
        }.format(value)
}
