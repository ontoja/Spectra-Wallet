package pl.adixlink.spectra.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

internal class Bitcore(private val http: Http) : LitecoinSource {
    private val known = ConcurrentHashMap<String, LitecoinEntry>()

    override suspend fun tip(): Long = throw IOException("Not supported")

    override suspend fun balance(address: String): LitecoinBalance {
        val (settled, waiting) = coins(address).partition { it.confirmed }
        return LitecoinBalance(settled.sumOf { it.value }, waiting.sumOf { it.value })
    }

    override suspend fun coins(address: String): List<LitecoinCoin> = array("$BASE/address/$address/?unspent=true&limit=$MOST_COINS").mapNotNull { coin ->
        val height = coin["mintHeight"].long ?: return@mapNotNull null
        if (coin["spentHeight"].long != UNSPENT || height < WAITING) return@mapNotNull null
        val txid = coin["mintTxid"].text?.takeIf(::hash) ?: return@mapNotNull null
        val vout = coin["mintIndex"].long?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val value = coin["value"].long?.takeIf { it > 0 } ?: return@mapNotNull null
        LitecoinCoin(txid, vout, value, height >= 0)
    }

    override suspend fun history(address: String): List<LitecoinEntry> {
        val heights = mutableMapOf<String, Long>()
        array("$BASE/address/$address/txs?limit=$MOST_EVENTS").forEach { coin ->
            for ((id, height) in listOf("mintTxid" to "mintHeight", "spentTxid" to "spentHeight")) {
                val at = coin[height].long ?: continue
                if (at >= WAITING) coin[id].text?.takeIf(::hash)?.let { heights[it] = at }
            }
        }
        val newest = heights.entries.sortedByDescending { if (it.value < 0) Long.MAX_VALUE else it.value }.take(MOST_ENTRIES).map { it.key }
        return coroutineScope {
            newest.chunked(AT_ONCE).flatMap { part -> part.map { async { known["$address $it"] ?: entry(address, it) } }.awaitAll() }
        }
    }

    private suspend fun entry(address: String, txid: String): LitecoinEntry = coroutineScope {
        val details = async { http.get("$BASE/tx/$txid") }
        val coins = http.get("$BASE/tx/$txid/coins")
        val ins = coins["inputs"].list
        val outs = coins["outputs"].list
        fun sum(list: List<JsonElement>) = list.sumOf { it["value"].long ?: 0 }
        val change = sum(outs.filter { it["address"].text == address }) - sum(ins.filter { it["address"].text == address })
        val other = (if (change < 0) outs else ins).firstNotNullOfOrNull { coin -> coin["address"].text?.takeIf { it != address && it != "false" } }
        val about = details.await()
        if (about["txid"].text != txid) throw IOException("Unreadable answer")
        val time = if ((about["blockHeight"].long ?: -1) >= 0) seconds(about["blockTime"].text) else null
        LitecoinEntry(txid, change, maxOf(0, about["fee"].long ?: 0), time, other).also { if (it.confirmed) known["$address $txid"] = it }
    }

    override suspend fun fees(): LitecoinFees = coroutineScope {
        val (fast, normal, slow) = listOf(2, 6, 25).map { blocks -> async { rate(blocks) } }.awaitAll()
        LitecoinFees(slow, maxOf(slow, normal), maxOf(slow, normal, fast))
    }

    private suspend fun rate(blocks: Int): Long {
        val perThousand = http.get("$BASE/fee/$blocks")["feerate"].double ?: throw IOException("Unreadable answer")
        val rate = ceil(perThousand * 100_000 - 1e-6)
        if (rate > MAX_RATE) throw IOException("Unreadable answer")
        return maxOf(1, rate.toLong())
    }

    override suspend fun broadcast(hex: String): String = http.post("$BASE/tx/send", buildJsonObject { put("rawTx", hex) }.toString())["txid"].text.orEmpty()

    override suspend fun arrived(txid: String): Boolean = http.get("$BASE/tx/$txid")["txid"].text == txid

    private suspend fun array(url: String): List<JsonElement> = http.get(url) as? JsonArray ?: throw IOException("Unreadable answer")

    private fun hash(text: String) = text.length == 64 && text.all { it in "0123456789abcdef" }

    private fun seconds(text: String?): Long = try {
        Instant.parse(text.orEmpty()).epochSecond
    } catch (failure: DateTimeParseException) {
        throw IOException("Unreadable answer", failure)
    }

    private companion object {
        const val BASE = "https://api.bitcore.io/api/LTC/testnet"
        const val UNSPENT = -2L
        const val WAITING = -1L
        const val MOST_COINS = 500
        const val MOST_EVENTS = 100
        const val MOST_ENTRIES = 15
        const val AT_ONCE = 5
        const val MAX_RATE = 5_000.0
    }
}
