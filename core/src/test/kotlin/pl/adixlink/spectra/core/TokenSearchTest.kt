package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Test

class TokenSearchTest {
    private val jito = "jtojtomepa8beP8AuQc6eXt5FriJwfFMwQx2v2f9mCL"
    private val small = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val fake = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"

    private fun token(id: String, price: String, liquidity: Int, verified: Boolean) =
        """{"id":"$id","name":"Jito","symbol":"JTO","decimals":9,"usdPrice":$price,"liquidity":$liquidity,"isVerified":$verified,"mcap":94392254,"stats24h":{"priceChange":4.2,"buyVolume":1000,"sellVolume":500}}"""

    @Test
    fun putsVerifiedTokensFirstAndHidesEmptyFakes() = runBlocking {
        var asked = ""
        val prices = Prices(object : Http {
            override suspend fun get(url: String): JsonElement {
                asked = url
                return Json.parseToJsonElement("[${listOf(token(small, "0.1", 50_000, false), token(fake, "0.2", 3_000, false), token(Holding.SOL_MINT, "90", 9, true), token("nonsense", "1", 99_999, true), token(jito, "0.17", 2_000, true)).joinToString(",")}]")
            }

            override suspend fun post(url: String, body: String): JsonElement = error(url)
        })
        val found = prices.search("jito & co")
        assertEquals("jito+%26+co", asked.substringAfter("query="))
        assertEquals(listOf(jito, small), found.map { it.mint })
        assertEquals(1500.0, found.first().info?.volume)
        assertEquals("$94.39M", Format.bigUsd(found.first().info?.cap ?: 0.0))
    }
}
