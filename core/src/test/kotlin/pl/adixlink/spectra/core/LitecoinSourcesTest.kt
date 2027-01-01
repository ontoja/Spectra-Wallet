package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

class LitecoinSourcesTest {
    private val mine = "ltc1qmine"
    private val friend = "ltc1qfriend"
    private val first = "aa".repeat(32)
    private val second = "bb".repeat(32)
    private var clock = 1_800_000_000L
    private var space: Long? = clock
    private val books = mutableMapOf<String, Long?>("litecoin.atomicwallet.io" to clock, "blockbook.ltc.zelcore.io" to clock)
    private var spaceBroken = false
    private val asked = mutableListOf<String>()

    private val http = object : Http {
        override suspend fun get(url: String): JsonElement {
            asked += url
            val host = url.substringAfter("https://").substringBefore('/')
            return Json.parseToJsonElement(if (host == "litecoinspace.org") old(url) else book(url, books[host] ?: throw IOException(host)))
        }

        private fun old(url: String): String {
            val tip = space ?: throw IOException(url)
            return when {
                url.endsWith("/v1/blocks") -> """[{"timestamp":${tip - 150}},{"timestamp":$tip}]"""
                spaceBroken -> throw IOException(url)
                url.endsWith("/address/$mine") -> """{"address":"$mine","chain_stats":{"funded_txo_sum":0,"spent_txo_sum":0},"mempool_stats":{"funded_txo_sum":0,"spent_txo_sum":0}}"""
                else -> throw IOException(url)
            }
        }

        private fun book(url: String, tip: Long) = when {
            url.endsWith("/api/v2") -> """{"blockbook":{"coin":"Litecoin","inSync":true,"lastBlockTime":"${Instant.ofEpochSecond(tip)}"}}"""
            "details=basic" in url -> """{"address":"$mine","balance":"8000000","unconfirmedBalance":"-500"}"""
            "details=txs" in url -> """{"address":"$mine","transactions":[
                {"txid":"$second","vin":[{"addresses":["$mine"],"value":"9000000"}],"vout":[{"addresses":["$friend"],"value":"1000"},{"addresses":["$mine"],"value":"8998500"}],"confirmations":0,"blockTime":$tip,"fees":"500"},
                {"txid":"$first","vin":[{"addresses":["$friend"],"value":"9000500"}],"vout":[{"addresses":["$mine"],"value":"9000000"}],"confirmations":4,"blockTime":${tip - 600},"fees":"500"}]}"""
            "/utxo/" in url -> """[{"txid":"$second","vout":1,"value":"8998500","confirmations":0},{"txid":"$first","vout":0,"value":"7","confirmations":4},{"txid":"bad","vout":0,"value":"7"}]"""
            "/estimatefee/" in url -> """{"result":"0.00000998"}"""
            else -> throw IOException(url)
        }

        override suspend fun post(url: String, body: String): JsonElement = throw IOException(url)
    }

    private fun client() = LitecoinClient(http, false) { clock }

    @Test
    fun aServerThatStoppedIsNotBelieved() = runBlocking {
        space = clock - 44 * 3600
        val client = client()
        val balance = client.balance(mine)
        assertEquals(8_000_000L, balance.confirmed)
        assertEquals(-500L, balance.pending)
        assertEquals(listOf(8_998_500L to false, 7L to true), client.coins(mine).map { it.value to it.confirmed })
        val (newest, oldest) = client.history(mine)
        assertEquals(listOf(-1_500L, 500L, null, friend), listOf(newest.change, newest.fee, newest.time, newest.other))
        assertEquals(listOf(9_000_000L, clock - 600, friend), listOf(oldest.change, oldest.time, oldest.other))
        assertEquals(1L, client.fees().fast)
        assertEquals(1, asked.count { "litecoinspace" in it })
        space = clock
        clock += 600
        space = clock
        assertEquals(0L, client.balance(mine).total)
    }

    @Test
    fun aGoodServerIsAskedAlone() = runBlocking {
        val client = client()
        assertEquals(0L, client.balance(mine).total)
        assertEquals(0L, client.balance(mine).total)
        assertEquals(3, asked.size)
        assertTrue(asked.all { "litecoinspace" in it })
    }

    @Test
    fun aBrokenServerIsReplacedButNeverByALateOne() = runBlocking {
        spaceBroken = true
        assertEquals(8_000_000L, client().balance(mine).confirmed)
        books["litecoin.atomicwallet.io"] = clock - 90_000
        asked.clear()
        assertEquals(8_000_000L, client().balance(mine).confirmed)
        assertFalse(asked.any { "atomicwallet" in it && "address" in it })
        books["blockbook.ltc.zelcore.io"] = null
        val client = client()
        assertThrows(IOException::class.java) { runBlocking { client.balance(mine) } }
        Unit
    }

    @Test
    fun aWrongClockPicksTheNewestServer() = runBlocking {
        space = clock - 44 * 3600
        clock += 900_000
        assertEquals(8_000_000L, client().balance(mine).confirmed)
    }
}
