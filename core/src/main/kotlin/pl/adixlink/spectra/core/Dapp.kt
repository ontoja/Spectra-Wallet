package pl.adixlink.spectra.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

class TableLookup(val table: String, val writable: List<Int>, val readable: List<Int>)

class Envelope internal constructor(
    val signatures: List<ByteArray>,
    val message: ByteArray,
    val keys: List<String>,
    private val required: Int,
    private val readonlySigned: Int,
    private val readonlyUnsigned: Int,
    val lookups: List<TableLookup>,
    val programs: List<String>,
    private val limit: Long?,
    private val price: BigInteger?,
    private val work: Int,
    val lasting: Boolean = false,
) {
    val signers: List<String> get() = keys.take(required)
    val payer: String get() = keys.first()

    val fee: Long
        get() {
            val units = minOf(MAX_UNITS, limit ?: (DEFAULT_UNITS * work))
            val priority = (price ?: BigInteger.ZERO).multiply(BigInteger.valueOf(units)).add(MICRO - BigInteger.ONE).divide(MICRO)
            return BASE_FEE * required + priority.min(BigInteger.valueOf(Long.MAX_VALUE / 2)).toLong()
        }

    fun writable(tables: Map<String, List<String>>): List<String> {
        val fixed = keys.filterIndexed { place, _ -> if (place < required) place < required - readonlySigned else place < keys.size - readonlyUnsigned }
        val looked = lookups.flatMap { lookup ->
            val table = tables[lookup.table] ?: throw IOException("Unreadable answer")
            lookup.writable.map { table.getOrNull(it) ?: throw IOException("Unreadable answer") }
        }
        return (fixed + looked).distinct()
    }

    fun sign(owner: String, privateKey: ByteArray): ByteArray {
        val place = signers.indexOf(owner)
        require(place >= 0)
        val signature = Transaction.sign(message, privateKey)
        return ByteArrayOutputStream().apply {
            writeLength(signatures.size)
            signatures.forEachIndexed { index, old -> write(if (index == place) signature else old) }
            write(message)
        }.toByteArray()
    }

    companion object {
        private const val BASE_FEE = 5_000L
        private const val DEFAULT_UNITS = 200_000L
        private const val MAX_UNITS = 1_400_000L
        private val MICRO: BigInteger = BigInteger.valueOf(1_000_000)

        fun read(transaction: ByteArray): Envelope? = parse(transaction, signed = true)

        fun readMessage(message: ByteArray): Envelope? = parse(message, signed = false)

        fun hidden(payload: ByteArray): Boolean = read(payload) != null || readMessage(payload) != null

        fun hidden(payload: ByteArray, owner: String): Boolean = hidden(payload) || !offline(payload) && carries(payload, Base58.decode(owner) ?: return true)

        private fun offline(payload: ByteArray): Boolean = payload.size > OFFLINE.size && OFFLINE.indices.all { payload[it] == OFFLINE[it] }

        private fun carries(payload: ByteArray, key: ByteArray): Boolean = (0..payload.size - key.size).any { start -> key.indices.all { payload[start + it] == key[it] } }

        private fun parse(data: ByteArray, signed: Boolean): Envelope? = try {
            val cursor = Cursor(data)
            val signatures = if (signed) List(cursor.length()) { cursor.bytes(SIGNATURE) } else emptyList()
            val start = cursor.at
            val first = cursor.byte()
            val versioned = first and 0x80 != 0
            if (versioned && first and 0x7f != 0) throw Broken()
            val required = if (versioned) cursor.byte() else first
            val readonlySigned = cursor.byte()
            val readonlyUnsigned = cursor.byte()
            val keys = List(cursor.length()) { Base58.encode(cursor.bytes(Address.LENGTH)) }
            cursor.bytes(Address.LENGTH)
            var limit: Long? = null
            var price: BigInteger? = null
            var work = 0
            var lasting = false
            var highest = -1
            val programs = LinkedHashSet<String>()
            repeat(cursor.length()) {
                val program = keys.getOrNull(cursor.byte()) ?: throw Broken()
                repeat(cursor.length()) { highest = maxOf(highest, cursor.byte()) }
                val body = cursor.bytes(cursor.length())
                if (it == 0 && program == Programs.SYSTEM && body.size >= 4 && body[0].toInt() == ADVANCE_NONCE && body.slice(1..3).all { part -> part.toInt() == 0 }) lasting = true
                programs += program
                if (program != Programs.COMPUTE_BUDGET) work++
                else if (body.size == 5 && body[0].toInt() == 2) limit = ByteBuffer.wrap(body, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
                else if (body.size == 9 && body[0].toInt() == 3) price = BigInteger(1, body.copyOfRange(1, 9).reversedArray())
            }
            val lookups = if (versioned) List(cursor.length()) {
                TableLookup(Base58.encode(cursor.bytes(Address.LENGTH)), List(cursor.length()) { cursor.byte() }, List(cursor.length()) { cursor.byte() })
            } else emptyList()
            val total = keys.size + lookups.sumOf { it.writable.size + it.readable.size }
            val sane = cursor.done && required in 1..keys.size && readonlySigned < required && required + readonlyUnsigned <= keys.size &&
                highest < total && total <= Transaction.MAX_ACCOUNTS * 4 && keys.distinct().size == keys.size &&
                (!signed || signatures.size == required)
            if (!sane) null
            else Envelope(signatures, data.copyOfRange(start, data.size), keys, required, readonlySigned, readonlyUnsigned, lookups, programs.toList(), limit, price, work, lasting)
        } catch (_: Broken) {
            null
        }

        private fun ByteArrayOutputStream.writeLength(length: Int) {
            var rest = length
            while (rest >= 0x80) {
                write(rest and 0x7f or 0x80)
                rest = rest shr 7
            }
            write(rest)
        }

        private const val SIGNATURE = 64
        private const val ADVANCE_NONCE = 4
        private val OFFLINE = byteArrayOf(-1) + "solana offchain".toByteArray()
    }
}

private class Broken : Exception()

private class Cursor(private val data: ByteArray) {
    var at = 0
        private set
    val done: Boolean get() = at == data.size

    fun byte(): Int = if (at < data.size) data[at++].toInt() and 255 else throw Broken()

    fun bytes(count: Int): ByteArray {
        if (count < 0 || count > data.size - at) throw Broken()
        return data.copyOfRange(at, at + count).also { at += count }
    }

    fun length(): Int {
        var value = 0
        var shift = 0
        while (true) {
            val part = byte()
            value = value or ((part and 0x7f) shl shift)
            if (part and 0x80 == 0) return value
            shift += 7
            if (shift > 14) throw Broken()
        }
    }
}

object Messages {
    private val SIGN_IN = Regex("^(\\S{1,253}) wants you to sign in with your Solana account:")
    private val ADDRESS_LINE = Regex("^[1-9A-HJ-NP-Za-km-z]{32,44}$")

    fun sign(message: ByteArray, privateKey: ByteArray): ByteArray = message + Transaction.sign(message, privateKey)

    fun text(payload: ByteArray): String? {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(payload)).let(CharBuffer::toString)
        } catch (_: CharacterCodingException) {
            return null
        }
        val hidden = text.any { (it.isISOControl() && it != '\n' && it != '\t' && it != '\r') || Character.getType(it) == Character.FORMAT.toInt() }
        return if (hidden || text.isBlank()) null else text
    }

    fun signInDomain(text: String): String? = SIGN_IN.find(text.lineSequence().first())?.groupValues?.get(1)?.lowercase()?.removePrefix("https://")

    fun signInAddress(text: String): String? = text.lines().getOrNull(1)?.trim()?.takeIf(ADDRESS_LINE::matches)

    fun hex(payload: ByteArray): String = payload.take(256).joinToString(" ") { "%02x".format(it) } + if (payload.size > 256) " …" else ""
}

object ProgramNames {
    private val names = mapOf(
        Programs.SYSTEM to "System",
        Programs.TOKEN to "Token",
        Programs.TOKEN_2022 to "Token 2022",
        Programs.ASSOCIATED_TOKEN to "Token accounts",
        Programs.JUPITER to "Jupiter",
        Programs.STAKE to "Stake",
        Programs.STAKE_POOL to "Stake pool",
        "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr" to "Memo",
        "Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo" to "Memo",
        "whirLbMiicVdio4qvUfM5KAg6Ct8VwpYzGff3uctyCc" to "Orca",
        "675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8" to "Raydium",
        "CAMMCzo5YL8w4VFF8KVHrK22GGUsp5VTaW7grrKgrWqK" to "Raydium",
        "LBUZKhRxPF3XUpBCjp4YzTKgLccjZhTSDM9YuVaPwxo" to "Meteora",
        "6EF8rrecthR5Dkzon8Nwu78hRvfCKubJ14M5uBEwF6P" to "Pump.fun",
        "jitodontfront111111111111111111111111111111" to "Jito",
    )

    fun of(program: String): String = names[program] ?: Address.short(program)

    fun shown(programs: List<String>): List<String> = programs.filter { it != Programs.COMPUTE_BUDGET }.map(::of).distinct()
}

class DappCheck(val envelope: Envelope, val outcome: Outcome, val decimals: Map<String, Int>, owner: String) {
    val payer: Boolean = envelope.payer == owner
    val fee: Long get() = if (payer) envelope.fee else 0
    val failure: String? get() = outcome.failure
    val sol: Long get() = outcome.sol + fee + (outcome.tokens[Holding.SOL_MINT]?.toLong() ?: 0)
    val tokens: Map<String, BigInteger> get() = outcome.tokens - Holding.SOL_MINT
    val staked: Long get() = outcome.staked
    val blocked: Boolean get() = Danger.WalletTakenOver in outcome.dangers || Danger.AccountGivenAway in outcome.dangers

    fun worsens(now: DappCheck): Boolean {
        if (failure != null) return now.failure == null
        if (now.failure != null || (now.outcome.dangers - outcome.dangers).isNotEmpty()) return true
        val coins = tokens.keys + now.tokens.keys
        return falls(BigInteger.valueOf(sol), BigInteger.valueOf(now.sol), SMALL) || falls(BigInteger.valueOf(staked), BigInteger.valueOf(now.staked), SMALL) ||
            coins.any { falls(tokens[it] ?: BigInteger.ZERO, now.tokens[it] ?: BigInteger.ZERO, BigInteger.ZERO) }
    }

    private fun falls(shown: BigInteger, now: BigInteger, spare: BigInteger): Boolean {
        val slack = if (shown.signum() > 0) shown / BigInteger.TEN else -shown / BigInteger.valueOf(50)
        return shown - now > slack.max(spare)
    }

    private companion object {
        val SMALL: BigInteger = BigInteger.valueOf(10_000)
    }
}

class Dapps(private val rpc: SolanaRpc) {
    private val simulator = Simulator(rpc)

    suspend fun check(owner: String, transactions: List<ByteArray>): List<DappCheck> {
        val envelopes = transactions.map { Envelope.read(it) ?: throw IOException("Unreadable transaction") }
        val tables = envelopes.flatMap { envelope -> envelope.lookups.map { it.table } }.distinct().let { if (it.isEmpty()) emptyMap() else simulator.tables(it) }
        val outcomes = envelopes.zip(transactions).map { (envelope, raw) -> simulator.run(raw, envelope.writable(tables), owner) }
        val mints = outcomes.flatMap { it.tokens.keys }.distinct() - Holding.SOL_MINT
        val decimals = if (mints.isEmpty()) emptyMap() else simulator.decimals(mints)
        return envelopes.zip(outcomes).map { (envelope, outcome) -> DappCheck(envelope, outcome, decimals, owner) }
    }

    suspend fun send(transaction: ByteArray, skipPreflight: Boolean, minContextSlot: Int?, commitment: String?): String =
        Sender(rpc).broadcast(transaction, skipPreflight, minContextSlot, commitment)

    suspend fun settle(signature: String): SendResult? = Sender(rpc).settle(signature)
}
