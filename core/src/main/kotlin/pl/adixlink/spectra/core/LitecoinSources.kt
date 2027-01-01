package pl.adixlink.spectra.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.math.ceil

internal interface LitecoinSource {
    suspend fun tip(): Long
    suspend fun balance(address: String): LitecoinBalance
    suspend fun coins(address: String): List<LitecoinCoin>
    suspend fun history(address: String): List<LitecoinEntry>
    suspend fun fees(): LitecoinFees
    suspend fun broadcast(hex: String): String
    suspend fun arrived(txid: String): Boolean
}

private fun hash(text: String) = text.length == 64 && text.all { it in "0123456789abcdef" }

internal class LitecoinSpace(private val http: Http) : LitecoinSource {
    override suspend fun tip(): Long = http.get("$BASE/v1/blocks").list.mapNotNull { it["timestamp"].long }.maxOrNull() ?: throw IOException("Unreadable answer")

    override suspend fun balance(address: String): LitecoinBalance {
        val answer = http.get("$BASE/address/$address")
        fun part(key: String) = (answer[key]["funded_txo_sum"].long ?: 0) - (answer[key]["spent_txo_sum"].long ?: 0)
        if (answer["address"].text != address) throw IOException("Unreadable answer")
        return LitecoinBalance(part("chain_stats"), part("mempool_stats"))
    }

    override suspend fun coins(address: String): List<LitecoinCoin> = http.get("$BASE/address/$address/utxo").list.mapNotNull { coin ->
        val txid = coin["txid"].text?.takeIf(::hash) ?: return@mapNotNull null
        val vout = coin["vout"].long?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val value = coin["value"].long?.takeIf { it > 0 } ?: return@mapNotNull null
        LitecoinCoin(txid, vout, value, coin["status"]["confirmed"].bool)
    }

    override suspend fun history(address: String): List<LitecoinEntry> = http.get("$BASE/address/$address/txs").list.mapNotNull { tx ->
        val txid = tx["txid"].text?.takeIf(::hash) ?: return@mapNotNull null
        val ins = tx["vin"].list.map { it["prevout"] }
        val outs = tx["vout"].list
        val spent = ins.filter { it["scriptpubkey_address"].text == address }.sumOf { it["value"].long ?: 0 }
        val got = outs.filter { it["scriptpubkey_address"].text == address }.sumOf { it["value"].long ?: 0 }
        val change = got - spent
        val other = (if (change < 0) outs else ins).firstNotNullOfOrNull { coin -> coin["scriptpubkey_address"].text?.takeIf { it != address } }
        val time = tx["status"]["block_time"].long?.takeIf { tx["status"]["confirmed"].bool }
        LitecoinEntry(txid, change, tx["fee"].long ?: 0, time, other)
    }

    override suspend fun fees(): LitecoinFees {
        val answer = http.get("$BASE/v1/fees/recommended")
        val floor = maxOf(1, answer["minimumFee"].long ?: 1)
        val slow = maxOf(floor, answer["hourFee"].long ?: floor)
        val normal = maxOf(slow, answer["halfHourFee"].long ?: slow)
        return LitecoinFees(slow, normal, maxOf(normal, answer["fastestFee"].long ?: normal))
    }

    override suspend fun broadcast(hex: String): String = http.postText("$BASE/tx", hex).trim()

    override suspend fun arrived(txid: String): Boolean = http.get("$BASE/tx/$txid")["txid"].text == txid

    private companion object {
        const val BASE = "https://litecoinspace.org/api"
    }
}

internal class Blockbook(private val http: Http, host: String) : LitecoinSource {
    private val base = "https://$host/api/v2"

    override suspend fun tip(): Long {
        val about = http.get(base)["blockbook"]
        if (about["coin"].text != "Litecoin" || !about["inSync"].bool) throw IOException("The server is not ready")
        return try {
            Instant.parse(about["lastBlockTime"].text.orEmpty()).epochSecond
        } catch (failure: DateTimeParseException) {
            throw IOException("Unreadable answer", failure)
        }
    }

    override suspend fun balance(address: String): LitecoinBalance {
        val answer = http.get("$base/address/$address?details=basic")
        val confirmed = answer["balance"].long
        if (answer["address"].text != address || confirmed == null) throw IOException("Unreadable answer")
        return LitecoinBalance(confirmed, answer["unconfirmedBalance"].long ?: 0)
    }

    override suspend fun coins(address: String): List<LitecoinCoin> = http.get("$base/utxo/$address").list.mapNotNull { coin ->
        val txid = coin["txid"].text?.takeIf(::hash) ?: return@mapNotNull null
        val vout = coin["vout"].long?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val value = coin["value"].long?.takeIf { it > 0 } ?: return@mapNotNull null
        LitecoinCoin(txid, vout, value, (coin["confirmations"].long ?: 0) > 0)
    }

    override suspend fun history(address: String): List<LitecoinEntry> {
        val answer = http.get("$base/address/$address?details=txs&pageSize=25")
        if (answer["address"].text != address) throw IOException("Unreadable answer")
        return answer["transactions"].list.mapNotNull { tx ->
            val txid = tx["txid"].text?.takeIf(::hash) ?: return@mapNotNull null
            fun sides(key: String) = tx[key].list.map { side -> side["addresses"].list.mapNotNull { it.text } to (side["value"].long ?: 0) }
            val ins = sides("vin")
            val outs = sides("vout")
            val mine = listOf(address)
            val change = outs.filter { it.first == mine }.sumOf { it.second } - ins.filter { it.first == mine }.sumOf { it.second }
            val other = (if (change < 0) outs else ins).firstNotNullOfOrNull { (owners, _) -> owners.singleOrNull()?.takeIf { it != address } }
            LitecoinEntry(txid, change, tx["fees"].long ?: 0, tx["blockTime"].long?.takeIf { (tx["confirmations"].long ?: 0) > 0 }, other)
        }
    }

    override suspend fun fees(): LitecoinFees {
        val (fast, normal, slow) = listOf(2, 6, 24).map { rate(it) }
        return LitecoinFees(slow, maxOf(slow, normal), maxOf(slow, normal, fast))
    }

    private suspend fun rate(blocks: Int): Long {
        val perThousand = http.get("$base/estimatefee/$blocks")["result"].text?.toDoubleOrNull()?.takeIf { it > 0 && it < 1 } ?: throw IOException("Unreadable answer")
        return maxOf(1, ceil(perThousand * 100_000 - 1e-6).toLong())
    }

    override suspend fun broadcast(hex: String): String = try {
        Json.parseToJsonElement(http.postText("$base/sendtx/", hex))["result"].text.orEmpty()
    } catch (failure: SerializationException) {
        throw IOException("Unreadable answer", failure)
    }

    override suspend fun arrived(txid: String): Boolean = http.get("$base/tx/$txid")["txid"].text == txid
}
