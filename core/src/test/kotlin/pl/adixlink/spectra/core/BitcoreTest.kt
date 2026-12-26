package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BitcoreTest {
    private val mine = "tltc1qmine"
    private val friend = "tltc1qfriend"
    private val old = "aa".repeat(32)
    private val sent = "bb".repeat(32)
    private val asked = mutableListOf<String>()

    private val http = object : Http {
        override suspend fun get(url: String): JsonElement {
            asked += url
            return Json.parseToJsonElement(
                when {
                    "unspent=true" in url -> """[
                        {"mintTxid":"$sent","mintIndex":1,"mintHeight":-1,"spentHeight":-2,"value":700},
                        {"mintTxid":"$old","mintIndex":0,"mintHeight":90,"spentHeight":-1,"value":1000},
                        {"mintTxid":"$old","mintIndex":2,"mintHeight":90,"spentHeight":-2,"value":50},
                        {"mintTxid":"$old","mintIndex":3,"mintHeight":-3,"spentHeight":-2,"value":9}]"""
                    "/txs" in url -> """[
                        {"mintTxid":"$old","mintHeight":90,"spentTxid":"$sent","spentHeight":-1,"value":1000},
                        {"mintTxid":"$sent","mintHeight":-1,"spentTxid":"","spentHeight":-2,"value":700}]"""
                    url.endsWith("$sent/coins") -> """{"inputs":[{"address":"$mine","value":1000}],"outputs":[{"address":"false","value":0},{"address":"$friend","value":200},{"address":"$mine","value":700}]}"""
                    url.endsWith("$old/coins") -> """{"inputs":[{"address":"$friend","value":1100}],"outputs":[{"address":"$mine","value":1000}]}"""
                    url.endsWith(sent) -> """{"txid":"$sent","blockHeight":-1,"blockTime":"2026-12-22T09:27:25.000Z","fee":100}"""
                    url.endsWith(old) -> """{"txid":"$old","blockHeight":90,"blockTime":"1970-01-01T00:01:40.000Z","fee":-1}"""
                    url.endsWith("/fee/2") -> """{"feerate":0.00001006}"""
                    url.endsWith("/fee/6") -> """{"feerate":0.00003}"""
                    url.endsWith("/fee/25") -> """{"feerate":-1}"""
                    else -> throw IOException(url)
                },
            )
        }

        override suspend fun post(url: String, body: String): JsonElement = throw IOException(url)
    }

    @Test
    fun readsBalanceCoinsHistoryAndFees() = runBlocking {
        val client = LitecoinClient(http, true)
        val balance = client.balance(mine)
        assertEquals(50L, balance.confirmed)
        assertEquals(700L, balance.pending)
        assertEquals(listOf(1 to false, 2 to true), client.coins(mine).map { it.vout to it.confirmed })
        val (newest, first) = client.history(mine)
        assertEquals(sent, newest.txid)
        assertEquals(-300L, newest.change)
        assertEquals(100L, newest.fee)
        assertEquals(friend, newest.other)
        assertFalse(newest.confirmed)
        assertEquals(1000L, first.change)
        assertEquals(100L, first.time)
        assertEquals(friend, first.other)
        val fees = client.fees()
        assertEquals(listOf(1L, 3L, 3L), listOf(fees.slow, fees.normal, fees.fast))
        asked.clear()
        client.history(mine)
        assertTrue(asked.none { old in it })
        assertTrue(asked.any { sent in it })
    }
}
