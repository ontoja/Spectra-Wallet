package pl.adixlink.spectra.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import java.math.BigInteger

enum class EntryKind { Received, Sent, Swapped, Staked, Unstaked, Withdrawn, Failed, Other }

class Change(val mint: String?, val amount: BigInteger, val decimals: Int)

class Entry(val signature: String, val time: Long?, val kind: EntryKind, val outgoing: Change?, val incoming: Change?, val other: String?) {
    val mints: List<String?> get() = listOfNotNull(outgoing, incoming).map { it.mint }
}

object EntryReader {
    private val DUST: BigInteger = BigInteger.valueOf(100_000)

    fun read(signature: String, address: String, transaction: JsonElement): Entry? {
        val meta = transaction["meta"]
        val message = transaction["transaction"]["message"]
        val keys = message["accountKeys"].list
        val index = keys.indexOfFirst { it["pubkey"].text == address }
        val signer = index >= 0 && keys[index]["signer"].bool
        val payer = index == 0
        val time = transaction["blockTime"].long
        if (meta["err"] != null) return if (signer) Entry(signature, time, EntryKind.Failed, null, null, null) else null

        val before = meta["preBalances"].list
        val after = meta["postBalances"].list
        fun lamports(position: Int) = BigInteger.valueOf((after.getOrNull(position).long ?: 0) - (before.getOrNull(position).long ?: 0))

        val tokens = tokenChanges(meta)
        var sol = if (index >= 0) lamports(index) else BigInteger.ZERO
        if (payer) {
            sol += BigInteger.valueOf(meta["fee"].long ?: 0)
            sol += tokens.filter { it.mint != Holding.SOL_MINT }.map { it.position }.distinct().sumOf(::lamports)
        }

        val mine = tokens.filter { it.owner == address }.groupBy { it.mint }
            .map { (mint, found) -> Change(mint, found.sumOf { it.amount }, found.first().decimals) }
            .filter { it.amount.signum() != 0 }
        val solCounts = if (mine.isEmpty()) sol.signum() != 0 && (signer || sol.abs() >= DUST) else signer && sol.abs() >= DUST
        val changes = mine + if (solCounts) listOf(Change(null, sol, Holding.SOL_DECIMALS)) else emptyList()
        val outgoing = changes.firstOrNull { it.amount.signum() < 0 }
        val incoming = changes.firstOrNull { it.amount.signum() > 0 }
        val steps = message["instructions"].list + meta["innerInstructions"].list.flatMap { it["instructions"].list }
        val stake = steps.filter { it["program"].text == "stake" }.mapNotNull { it["parsed"]["type"].text }
        val pooled = steps.any { it["programId"].text == Programs.STAKE_POOL }
        val kind = when {
            signer && ("delegate" in stake || pooled && outgoing != null && outgoing.mint == null && incoming != null) -> EntryKind.Staked
            signer && "deactivate" in stake -> EntryKind.Unstaked
            signer && "withdraw" in stake && incoming != null -> EntryKind.Withdrawn
            outgoing != null && incoming != null -> EntryKind.Swapped
            incoming != null -> EntryKind.Received
            outgoing != null -> EntryKind.Sent
            signer -> EntryKind.Other
            else -> return null
        }
        val other = if (kind == EntryKind.Received || kind == EntryKind.Sent && signer) counterparty(address, kind, (incoming ?: outgoing)?.mint, tokens, message, meta) else null
        return Entry(signature, time, kind, outgoing, incoming, other)
    }

    private class TokenChange(val position: Int, val mint: String, val owner: String?, val amount: BigInteger, val decimals: Int)

    private fun tokenChanges(meta: JsonElement?): List<TokenChange> {
        val before = meta["preTokenBalances"].list.associateBy { it["accountIndex"].long }
        val after = meta["postTokenBalances"].list.associateBy { it["accountIndex"].long }
        return (before.keys + after.keys).filterNotNull().flatMap { position ->
            val sample = after[position] ?: before[position]
            val given = before[position]["owner"].text?.takeIf { old -> after[position]["owner"].text.let { it != null && it != old } }
            fun amount(entry: JsonElement?) = entry["uiTokenAmount"]["amount"].text?.toBigIntegerOrNull() ?: BigInteger.ZERO
            val mint = sample["mint"].text ?: return@flatMap emptyList()
            fun change(owner: String?, amount: BigInteger) = TokenChange(position.toInt(), mint, owner, amount, sample["uiTokenAmount"]["decimals"].long?.toInt() ?: 0)
            if (given == null) listOf(change(sample["owner"].text, amount(after[position]) - amount(before[position])))
            else listOf(change(given, amount(before[position]).negate()), change(sample["owner"].text, amount(after[position])))
        }
    }

    private fun counterparty(address: String, kind: EntryKind, mint: String?, tokens: List<TokenChange>, message: JsonElement?, meta: JsonElement?): String? {
        val wanted = if (kind == EntryKind.Sent) 1 else -1
        if (mint != null) return tokens.filter { it.mint == mint && it.owner != address && it.amount.signum() == wanted }.maxByOrNull { it.amount.abs() }?.owner
        val (mine, theirs) = if (kind == EntryKind.Sent) "source" to "destination" else "destination" to "source"
        return (message["instructions"].list + meta["innerInstructions"].list.flatMap { it["instructions"].list })
            .filter { it["program"].text == "system" }
            .map { it["parsed"]["info"] }
            .filter { it[mine].text == address && it[theirs].text != null }
            .maxByOrNull { it["lamports"].long ?: 0 }?.get(theirs).text
    }
}

class History(
    private val rpc: SolanaRpc,
    private val address: String,
    tokenAccounts: List<String>,
    private val known: MutableMap<String, Entry?> = mutableMapOf(),
) {
    private class Signature(val text: String, val slot: Long)
    private class Source(val address: String) {
        val queue = ArrayDeque<Signature>()
        var before: String? = null
        var finished = false
    }

    private val sources = (listOf(address) + tokenAccounts).map(::Source)
    private val seen = mutableSetOf<String>()
    private val picked = mutableListOf<String>()

    val finished: Boolean get() = picked.isEmpty() && sources.all { it.finished && it.queue.isEmpty() }

    suspend fun next(count: Int = PAGE): List<Entry> {
        while (picked.size < count) {
            coroutineScope { sources.filter { it.queue.isEmpty() && !it.finished }.map { async { fill(it) } }.awaitAll() }
            val source = sources.filter { it.queue.isNotEmpty() }.maxByOrNull { it.queue.first().slot } ?: break
            val signature = source.queue.removeFirst().text
            if (seen.add(signature)) picked += signature
        }
        val gate = Semaphore(PARALLEL)
        coroutineScope {
            picked.filter { it !in known }.map { signature ->
                async {
                    val transaction = gate.withPermit { load(signature) }
                    if (transaction !is JsonNull) known[signature] = EntryReader.read(signature, address, transaction)
                }
            }.awaitAll()
        }
        return picked.mapNotNull { known[it] }.also { picked.clear() }
    }

    private suspend fun fill(source: Source) {
        val page = rpc.call("getSignaturesForAddress", text(source.address), options {
            put("limit", PAGE)
            source.before?.let { put("before", it) }
        }).list
        source.queue += page.mapNotNull { Signature(it["signature"].text ?: return@mapNotNull null, it["slot"].long ?: 0) }
        source.before = source.queue.lastOrNull()?.text
        source.finished = page.size < PAGE
    }

    private suspend fun load(signature: String) = rpc.call("getTransaction", text(signature), options {
        put("encoding", "jsonParsed")
        put("maxSupportedTransactionVersion", 1)
    })

    private companion object {
        const val PAGE = 8
        const val PARALLEL = 4
    }
}
