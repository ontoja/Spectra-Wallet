package pl.adixlink.spectra.core

import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

object Dollars {
    const val DECIMALS = 6
    const val LENT = "9BEcn9aPEmhSPbPQeFGjidRiEKki46fVQDyPpSQXPA2D"
    private const val LIVE = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private const val TEST = "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"

    fun mint(test: Boolean): String = if (test) TEST else LIVE

    fun value(units: BigInteger): Double = BigDecimal(units, DECIMALS).toDouble()
}

class LendRate(val yearly: Double, private val share: BigInteger) {
    fun dollars(shares: BigInteger): BigInteger = shares * share / ONE

    fun shares(dollars: BigInteger): BigInteger = (dollars * ONE + share - BigInteger.ONE) / share

    fun dollarsAt(shares: BigInteger, seconds: Long): BigInteger {
        val grown = 1 + yearly / 100 * seconds.coerceAtLeast(0) / YEAR
        return BigDecimal(dollars(shares)).divide(BigDecimal.valueOf(grown), 0, RoundingMode.HALF_UP).toBigInteger()
    }

    fun gain(dollars: BigInteger, days: Int): Double = Dollars.value(dollars) * yearly / 100 * days / 365

    private companion object {
        val ONE: BigInteger = BigInteger.TEN.pow(Dollars.DECIMALS)
        const val YEAR = 365.0 * 24 * 3600
    }
}

class Lend(private val http: Http) {
    suspend fun rate(): LendRate {
        val token = http.get("$SITE/tokens").list.firstOrNull { it["address"].text == Dollars.LENT } ?: throw IOException("Unreadable answer")
        val yearly = token["totalRate"].double?.div(100)?.takeIf { it in 0.0..MAX_RATE } ?: throw IOException("Unreadable answer")
        val share = token["convertToAssets"].text?.toBigIntegerOrNull()?.takeIf { it in SHARES } ?: throw IOException("Unreadable answer")
        if (token["decimals"].long != Dollars.DECIMALS.toLong()) throw IOException("Unreadable answer")
        return LendRate(yearly, share)
    }

    suspend fun earned(owner: String): BigInteger =
        http.get("$SITE/earnings?user=$owner&positions=${Dollars.LENT}").list.firstOrNull { it["address"].text == Dollars.LENT && it["ownerAddress"].text == owner }["earnings"].text?.toBigIntegerOrNull()
            ?: throw IOException("Unreadable answer")

    private companion object {
        const val SITE = "https://api.jup.ag/lend/v1/earn"
        const val MAX_RATE = 100.0
        val SHARES = BigInteger.valueOf(1_000_000)..BigInteger.valueOf(10_000_000)
    }
}
