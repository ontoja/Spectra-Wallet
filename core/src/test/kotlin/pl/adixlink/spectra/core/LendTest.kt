package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

class LendTest {
    private val owner = "vines1vzrYbzLMRdu58ou5XTby4qAqVRLmqo36NKPTg"

    private fun lend(answer: String) = Lend(object : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(answer)
        override suspend fun post(url: String, body: String): JsonElement = error(url)
    })

    private fun token(address: String = Dollars.LENT, rate: String = "492", share: String = "1074323", decimals: Int = 6) =
        """[{"address":"other","decimals":9,"totalRate":"9000","convertToAssets":"1"},{"address":"$address","decimals":$decimals,"totalRate":"$rate","convertToAssets":"$share"}]"""

    @Test
    fun readsTheRateAndTheShare() = runBlocking<Unit> {
        val rate = lend(token()).rate()
        assertEquals(4.92, rate.yearly, 1e-9)
        assertEquals(BigInteger.valueOf(107_432_300), rate.dollars(BigInteger.valueOf(100_000_000)))
        assertEquals(0.5034, rate.gain(BigInteger.valueOf(124_500_000), 30), 0.0002)
    }

    @Test
    fun takesOutAtLeastTheAskedAmount() = runBlocking<Unit> {
        val rate = lend(token()).rate()
        listOf(1L, 999_999, 20_000_000, 123_456_789).map(BigInteger::valueOf).forEach { wanted ->
            val shares = rate.shares(wanted)
            assertEquals(true, rate.dollars(shares) >= wanted - BigInteger.ONE)
            assertEquals(true, rate.dollars(shares) <= wanted + BigInteger.TWO)
        }
    }

    @Test
    fun valuesOldSharesAtTheirTime() = runBlocking<Unit> {
        val rate = lend(token()).rate()
        val shares = BigInteger.valueOf(100_000_000)
        assertEquals(rate.dollars(shares), rate.dollarsAt(shares, 0))
        assertEquals(107.4323 / 1.0492, Dollars.value(rate.dollarsAt(shares, 365L * 24 * 3600)), 0.001)
    }

    @Test
    fun refusesUnreadableRates() {
        listOf("{}", "[]", token(address = "other"), token(rate = "-1"), token(rate = "20000"), token(share = "0"), token(share = "x"), token(decimals = 9)).forEach {
            assertThrows(it, IOException::class.java) { runBlocking { lend(it).rate() } }
        }
    }

    @Test
    fun readsOnlyThisWalletsEarnings() = runBlocking<Unit> {
        fun answer(who: String) = """[{"address":"${Dollars.LENT}","ownerAddress":"$who","earnings":"85300502","slot":1}]"""
        assertEquals(BigInteger.valueOf(85_300_502), lend(answer(owner)).earned(owner))
        assertThrows(IOException::class.java) { runBlocking { lend(answer("someone")).earned(owner) } }
    }
}
