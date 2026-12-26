package pl.adixlink.spectra.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

data class BitcoinSpot(val change: Boolean, val index: Int) {
    companion object {
        val First = BitcoinSpot(false, 0)
    }
}

class BitcoinAccount private constructor(private val receiving: Pair<ByteArray, ByteArray>, private val changing: Pair<ByteArray, ByteArray>, val test: Boolean) {
    private val keys = ConcurrentHashMap<BitcoinSpot, ByteArray>()

    val first: String = address(BitcoinSpot.First)

    fun publicKey(spot: BitcoinSpot): ByteArray = keys.getOrPut(spot) {
        val (key, chain) = if (spot.change) changing else receiving
        LitecoinKeys.publicBelow(key, chain, spot.index).first
    }

    fun address(spot: BitcoinSpot): String = Bech32.segwit(BitcoinAddress.hrp(test), 0, Hashes.hash160(publicKey(spot)))

    fun script(spot: BitcoinSpot): ByteArray = LitecoinAddress.script(publicKey(spot))

    companion object {
        fun node(seed: ByteArray, test: Boolean): ByteArray =
            LitecoinKeys.node(seed, intArrayOf(84 or LitecoinKeys.HARDENED, (if (test) 1 else 0) or LitecoinKeys.HARDENED, LitecoinKeys.HARDENED))

        fun of(node: ByteArray, test: Boolean): BitcoinAccount {
            val private = node.copyOf(32)
            val public = Secp256k1.publicKey(private).also { private.fill(0) }
            val chain = node.copyOfRange(32, 64)
            return BitcoinAccount(LitecoinKeys.publicBelow(public, chain, 0), LitecoinKeys.publicBelow(public, chain, 1), test)
        }

        fun privateKey(node: ByteArray, spot: BitcoinSpot): ByteArray {
            val below = LitecoinKeys.below(node, intArrayOf(if (spot.change) 1 else 0, spot.index))
            return below.copyOf(32).also { below.fill(0) }
        }
    }
}

sealed interface BitcoinTarget {
    class Valid(val address: String, val script: ByteArray) : BitcoinTarget
    data object Litecoin : BitcoinTarget
    data object OtherNetwork : BitcoinTarget
    data object Invalid : BitcoinTarget
}

object BitcoinAddress {
    private val SCHEME = Regex("^bitcoin:", RegexOption.IGNORE_CASE)

    fun hrp(test: Boolean) = if (test) "tb" else "bc"

    fun named(input: String): Boolean = SCHEME.containsMatchIn(input.trim())

    fun read(input: String, test: Boolean): BitcoinTarget {
        val text = input.trim().replace(SCHEME, "").substringBefore('?')
        if (text.isEmpty() || text.length > 90) return BitcoinTarget.Invalid
        Bech32.readSegwit(hrp(test), text)?.let { (version, program) ->
            if (version > 1 || version == 1 && program.size != 32) return BitcoinTarget.Invalid
            val op = if (version == 0) 0x00 else 0x50 + version
            return BitcoinTarget.Valid(text.lowercase(), byteArrayOf(op.toByte(), program.size.toByte()) + program)
        }
        val lower = text.lowercase()
        if (lower.startsWith("ltc1") || lower.startsWith("tltc1")) return BitcoinTarget.Litecoin
        if (Bech32.readSegwit(hrp(!test), text) != null) return BitcoinTarget.OtherNetwork
        val raw = Base58.decode(text)?.takeIf { it.size == 25 } ?: return BitcoinTarget.Invalid
        val body = raw.copyOf(21)
        if (!Hashes.double(body).copyOf(4).contentEquals(raw.copyOfRange(21, 25))) return BitcoinTarget.Invalid
        val hash = body.copyOfRange(1, 21)
        val (pay, shared) = if (test) 0x6f to 0xc4 else 0x00 to 0x05
        return when (body[0].toInt() and 0xff) {
            pay -> BitcoinTarget.Valid(text, byteArrayOf(0x76, 0xa9.toByte(), 0x14) + hash + byteArrayOf(0x88.toByte(), 0xac.toByte()))
            shared -> BitcoinTarget.Valid(text, byteArrayOf(0xa9.toByte(), 0x14) + hash + byteArrayOf(0x87.toByte()))
            0x30, 0x32, 0x3a -> BitcoinTarget.Litecoin
            0x00, 0x05, 0x6f, 0xc4 -> BitcoinTarget.OtherNetwork
            else -> BitcoinTarget.Invalid
        }
    }
}

class BitcoinSent(val txid: String, val inputs: List<LitecoinCoin>, val pay: LitecoinOutput, val to: String, val change: LitecoinOutput?, val vsize: Int, val confirmed: Boolean) {
    val fee: Long get() = inputs.sumOf { it.value } - pay.value - (change?.value ?: 0)
}

object BitcoinTx {
    const val DUST = 546L
    const val REPLACEABLE = 0xfffffffdL

    fun faster(sent: BitcoinSent, extra: List<LitecoinCoin>, rate: Long, change: ByteArray): LitecoinPlan {
        val back = sent.change?.script ?: change
        val wanted = maxOf(rate, sent.fee / sent.vsize + 1)
        val used = sent.inputs.map { it.txid to it.vout }.toSet()
        val spare = ArrayDeque(extra.filter { it.confirmed && (it.txid to it.vout) !in used }.sortedByDescending { it.value })
        val inputs = sent.inputs.toMutableList()
        fun needed(scripts: List<Int>): Long {
            val size = (LitecoinTx.weight(inputs.size, scripts) + 3) / 4
            return maxOf(size * wanted, sent.fee + size)
        }
        while (true) {
            val left = inputs.sumOf { it.value } - sent.pay.value
            val split = needed(listOf(sent.pay.script.size, back.size))
            if (left - split >= DUST) return LitecoinPlan(inputs.toList(), listOf(sent.pay, LitecoinOutput(back, left - split)), sent.pay.value, split, left - split, wanted)
            if (left >= needed(listOf(sent.pay.script.size))) return LitecoinPlan(inputs.toList(), listOf(sent.pay), sent.pay.value, left, 0, wanted)
            inputs += spare.removeFirstOrNull() ?: throw LitecoinRefused(LitecoinRefusal.NotEnough)
            if (inputs.size > LitecoinTx.MAX_INPUTS) throw LitecoinRefused(LitecoinRefusal.NotEnough)
        }
    }

    internal fun readSent(tx: JsonElement?, txid: String, account: BitcoinAccount, own: Map<String, BitcoinSpot>): BitcoinSent? {
        if (tx["txid"].text != txid) return null
        val version = tx["version"].long?.toInt() ?: return null
        val lock = tx["locktime"].long ?: return null
        val vin = tx["vin"].list
        val inputs = vin.map { input ->
            val owner = input["prevout"]["scriptpubkey_address"].text?.takeIf { it in own } ?: return null
            LitecoinCoin(input["txid"].text?.takeIf(::hash) ?: return null, input["vout"].long?.toInt()?.takeIf { it >= 0 } ?: return null, input["prevout"]["value"].long?.takeIf { it > 0 } ?: return null, true, owner)
        }
        val sequences = vin.map { it["sequence"].long ?: return null }
        if (inputs.isEmpty() || sequences.none { it <= REPLACEABLE }) return null
        val outs = tx["vout"].list.map { out -> LitecoinOutput(bytes(out["scriptpubkey"].text) ?: return null, out["value"].long?.takeIf { it >= 0 } ?: return null) to out["scriptpubkey_address"].text }
        val scripts = own.values.map { account.script(it).toList() }.toSet()
        val (mine, theirs) = outs.partition { it.first.script.toList() in scripts }
        if (theirs.size != 1 || mine.size > 1) return null
        val witnesses = vin.map { input -> input["witness"].list.map { bytes(it.text) ?: return null } }
        if (witnesses.any { it.size != 2 || it[0].size < 9 }) return null
        val points = inputs.map { LitecoinTx.outpoint(it.txid, it.vout) }
        val rebuilt = LitecoinTx.assemble(version, points, sequences, outs.map { it.first }, witnesses, lock)
        if (rebuilt.txid != txid) return null
        val signed = inputs.withIndex().all { (index, coin) ->
            val key = account.publicKey(own.getValue(coin.owner!!))
            val (signature, public) = witnesses[index]
            public.contentEquals(key) && signature.last() == 0x01.toByte() &&
                Secp256k1.verify(LitecoinTx.sighash(version, points, sequences, outs.map { it.first }, index, LitecoinTx.code(key), coin.value, lock), signature.copyOf(signature.size - 1), key)
        }
        if (!signed) return null
        val (pay, to) = theirs.single()
        return BitcoinSent(txid, inputs, pay, to ?: return null, mine.singleOrNull()?.first, rebuilt.vsize, tx["status"]["confirmed"].bool).takeIf { it.fee > 0 }
    }

    internal fun hash(text: String): Boolean = text.length == 64 && text.all { it in HEX }

    private fun bytes(text: String?): ByteArray? {
        if (text == null || text.length % 2 != 0 || text.any { it !in HEX }) return null
        return ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private const val HEX = "0123456789abcdef"
}

class BitcoinEntry(val txid: String, val change: Long, val fee: Long, val time: Long?, val other: String?, val replaceable: Boolean) {
    val confirmed: Boolean get() = time != null
}

internal class BitcoinStats(val confirmed: Long, val pending: Long, val spent: Boolean, val used: Boolean, val open: Boolean, val mark: String)

internal class BitcoinMove(val txid: String, val from: List<Pair<String?, Long>>, val to: List<Pair<String?, Long>>, val fee: Long, val time: Long?, val replaceable: Boolean)

class BitcoinClient(private val http: Http, val test: Boolean) {
    private val sites = if (test) listOf("https://mempool.space/signet/api", "https://blockstream.info/signet/api") else listOf("https://mempool.space/api", "https://blockstream.info/api")

    @Volatile
    private var favorite = 0

    private val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun order(): List<Int> = favorite.let { first -> sites.indices.map { (first + it) % sites.size } }

    private suspend fun ask(path: String): JsonElement = race { site -> http.get(sites[site] + path) }

    private suspend fun <T> race(call: suspend (Int) -> T): T {
        val waiting = ArrayDeque(order())
        val answers = Channel<Pair<Int, Result<T>>>(Channel.UNLIMITED)
        var running = 0
        fun start() {
            val site = waiting.removeFirst()
            running++
            detached.launch {
                val result = try {
                    Result.success(call(site))
                } catch (failure: IOException) {
                    Result.failure(failure)
                } catch (failure: RuntimeException) {
                    Result.failure(IOException("Unreadable answer", failure))
                }
                if (site == 0 && result.isSuccess) favorite = 0
                answers.trySend(site to result)
            }
        }
        start()
        while (true) {
            val answer = if (waiting.isEmpty()) answers.receive() else withTimeoutOrNull(PATIENCE) { answers.receive() }
            if (answer == null) {
                start()
                continue
            }
            running--
            val (site, result) = answer
            if (result.isSuccess) {
                favorite = site
                return result.getOrThrow()
            }
            if (waiting.isNotEmpty()) start() else if (running == 0) return result.getOrThrow()
        }
    }

    internal suspend fun stats(address: String): BitcoinStats {
        val answer = ask("/address/$address")
        if (answer["address"].text != address) throw IOException("Unreadable answer")
        fun part(key: String, field: String) = answer[key][field].long ?: 0
        fun left(key: String) = part(key, "funded_txo_sum") - part(key, "spent_txo_sum")
        val mark = listOf("chain_stats", "mempool_stats").flatMap { key -> listOf("funded_txo_sum", "spent_txo_sum", "tx_count").map { part(key, it) } }
        return BitcoinStats(
            confirmed = left("chain_stats"),
            pending = left("mempool_stats"),
            spent = part("chain_stats", "spent_txo_sum") + part("mempool_stats", "spent_txo_sum") > 0,
            used = part("chain_stats", "tx_count") + part("mempool_stats", "tx_count") > 0,
            open = part("mempool_stats", "tx_count") > 0,
            mark = mark.joinToString(","),
        )
    }

    internal suspend fun coins(address: String): List<LitecoinCoin> = ask("/address/$address/utxo").list.mapNotNull { coin ->
        val txid = coin["txid"].text?.takeIf(BitcoinTx::hash) ?: return@mapNotNull null
        val vout = coin["vout"].long?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val value = coin["value"].long?.takeIf { it > 0 } ?: return@mapNotNull null
        LitecoinCoin(txid, vout, value, coin["status"]["confirmed"].bool, address)
    }

    internal suspend fun moves(address: String): List<BitcoinMove> = ask("/address/$address/txs").list.mapNotNull { tx ->
        val txid = tx["txid"].text?.takeIf(BitcoinTx::hash) ?: return@mapNotNull null
        BitcoinMove(
            txid,
            tx["vin"].list.map { it["prevout"]["scriptpubkey_address"].text to (it["prevout"]["value"].long ?: 0) },
            tx["vout"].list.map { it["scriptpubkey_address"].text to (it["value"].long ?: 0) },
            tx["fee"].long ?: 0,
            tx["status"]["block_time"].long?.takeIf { tx["status"]["confirmed"].bool },
            tx["vin"].list.any { (it["sequence"].long ?: Long.MAX_VALUE) <= BitcoinTx.REPLACEABLE },
        )
    }

    internal suspend fun transaction(txid: String): JsonElement {
        require(BitcoinTx.hash(txid))
        return ask("/tx/$txid")
    }

    suspend fun fees(): LitecoinFees {
        val fees = race { site ->
            val answer = http.get(sites[site] + if (site == 0) "/v1/fees/recommended" else "/fee-estimates")
            fun rate(key: String) = answer[key].double ?: throw IOException("Unreadable answer")
            if (site == 0) Triple(maxOf(rate("minimumFee"), rate("hourFee")), rate("halfHourFee"), rate("fastestFee")) else Triple(rate("6"), rate("3"), rate("1"))
        }
        val slow = maxOf(1, ceil(fees.first).toLong())
        val normal = maxOf(slow, ceil(fees.second).toLong())
        val fast = maxOf(normal, ceil(fees.third).toLong())
        if (fast > MAX_RATE) throw IOException("Unreadable answer")
        return LitecoinFees(slow, normal, fast)
    }

    suspend fun broadcast(signed: LitecoinSigned): String {
        var refused: IOException? = null
        var unsure: IOException? = null
        for (site in order().map(sites::get)) {
            try {
                if (http.postText("$site/tx", signed.hex).trim() != signed.txid) throw IOException("Unexpected answer")
                return signed.txid
            } catch (failure: HttpFailure) {
                if (failure.status in 400..499) refused = refused ?: failure else unsure = failure
                if (failure.status in 400..499 && failure.status != 429) break
            } catch (failure: IOException) {
                unsure = failure
            }
        }
        if (arrived(signed.txid)) return signed.txid
        throw unsure ?: refused ?: IOException("No server answered")
    }

    private suspend fun arrived(txid: String): Boolean = try {
        transaction(txid)["txid"].text == txid
    } catch (_: IOException) {
        false
    }

    companion object {
        const val SITE = "Mempool"
        private const val MAX_RATE = 5_000L
        private const val PATIENCE = 2_000L

        fun page(address: String, test: Boolean): String = "https://mempool.space/${if (test) "signet/" else ""}address/$address"

        fun transaction(txid: String, test: Boolean): String = "https://mempool.space/${if (test) "signet/" else ""}tx/$txid"
    }
}

class BitcoinKnown {
    internal val used = ConcurrentHashMap.newKeySet<BitcoinSpot>()

    @Volatile
    internal var searched = false
}

class BitcoinWallet(val account: BitcoinAccount, private val client: BitcoinClient, private val known: BitcoinKnown = BitcoinKnown()) {
    private class Page(val mark: String, val moves: List<BitcoinMove>)

    private val stats = ConcurrentHashMap<BitcoinSpot, BitcoinStats>()
    private val pages = ConcurrentHashMap<BitcoinSpot, Page>()
    private var round = 0

    val ready: Boolean get() = known.searched

    val balance: LitecoinBalance get() = LitecoinBalance(stats.values.sumOf { it.confirmed }, stats.values.sumOf { it.pending })

    private fun next(change: Boolean): BitcoinSpot = BitcoinSpot(change, (known.used.filter { it.change == change }.maxOfOrNull { it.index } ?: -1) + 1)

    private fun own(): Map<String, BitcoinSpot> = (known.used + BitcoinSpot.First + next(false) + next(true)).associateBy { account.address(it) }

    fun receiving(fresh: Boolean): String = if (fresh) account.address(next(false)) else account.first

    fun returning(fresh: Boolean): BitcoinSpot = if (fresh) next(true) else BitcoinSpot.First

    val latest: String get() = known.used.filter { !it.change }.maxByOrNull { it.index }?.let(account::address) ?: account.first

    fun owns(address: String): Boolean = address in own()

    fun spot(coin: LitecoinCoin): BitcoinSpot = own()[coin.owner] ?: throw IOException("Unknown address")

    suspend fun refresh(): Boolean {
        if (!known.searched) {
            search(false)
            if (stats.values.any { it.spent }) search(true)
            known.searched = true
            return true
        }
        val all = round % EVERY == 0
        val spots = known.used.filter { spot -> all || stats[spot].let { it == null || it.confirmed != 0L || it.open } } + BitcoinSpot.First + next(false) + next(true)
        val before = spots.distinct().associateWith { stats[it]?.mark }
        load(before.keys.toList())
        round++
        return before.any { (spot, mark) -> stats[spot]?.mark != mark }
    }

    private suspend fun search(change: Boolean) {
        var index = 0
        while (index < next(change).index + GAP) {
            val batch = (index until index + BATCH).map { BitcoinSpot(change, it) }
            load(batch.filter { !stats.containsKey(it) })
            index += BATCH
        }
    }

    private suspend fun load(spots: List<BitcoinSpot>) = spots.chunked(BATCH).forEach { part ->
        coroutineScope { part.map { spot -> async { spot to client.stats(account.address(spot)) } }.awaitAll() }.forEach { (spot, found) ->
            stats[spot] = found
            if (found.used) known.used += spot
        }
    }

    suspend fun coins(): List<LitecoinCoin> {
        if (!known.searched) refresh()
        val spots = (known.used + BitcoinSpot.First).filter { spot -> stats[spot].let { it == null || it.confirmed != 0L || it.pending != 0L || it.open } }
        return spots.chunked(BATCH).flatMap { part -> coroutineScope { part.map { async { client.coins(account.address(it)) } }.awaitAll().flatten() } }.distinctBy { it.txid to it.vout }
    }

    suspend fun history(): List<BitcoinEntry> {
        val spots = known.used.sortedByDescending { it.index }.take(PAGES)
        val stale = spots.filter { spot -> stats[spot]?.let { it.open || it.mark != pages[spot]?.mark } == true }
        stale.chunked(BATCH).forEach { part ->
            coroutineScope { part.map { spot -> async { Triple(spot, stats[spot]?.mark.orEmpty(), client.moves(account.address(spot))) } }.awaitAll() }.forEach { (spot, mark, moves) -> pages[spot] = Page(mark, moves) }
        }
        val own = own().keys
        return spots.mapNotNull { pages[it] }.flatMap { it.moves }.groupBy { it.txid }.map { (_, same) -> same.firstOrNull { it.time != null } ?: same.first() }.map { move ->
            val change = move.to.filter { it.first in own }.sumOf { it.second } - move.from.filter { it.first in own }.sumOf { it.second }
            val others = (if (change < 0) move.to else move.from).mapNotNull { it.first }.filter { it !in own }
            BitcoinEntry(move.txid, change, move.fee, move.time, others.firstOrNull(), change < 0 && move.time == null && move.replaceable && others.size == 1 && move.from.all { it.first in own })
        }.sortedByDescending { it.time ?: Long.MAX_VALUE }
    }

    suspend fun sent(txid: String): BitcoinSent? = BitcoinTx.readSent(client.transaction(txid), txid, account, own())

    private companion object {
        const val GAP = 20
        const val BATCH = 5
        const val EVERY = 8
        const val PAGES = 40
    }
}
