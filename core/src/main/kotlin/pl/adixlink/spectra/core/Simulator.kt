package pl.adixlink.spectra.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

enum class Danger { SpendingApproval, AccountGivenAway, WalletTakenOver }

class Outcome internal constructor(
    val failure: String?,
    val code: Long?,
    val units: Int,
    val sol: Long,
    val solBefore: Long,
    val deposits: Long,
    val tokens: Map<String, BigInteger>,
    val dangers: Set<Danger>,
    internal val after: Map<String, AccountState?> = emptyMap(),
    val staked: Long = 0,
)

internal class AccountState(json: JsonElement) {
    val lamports = json["lamports"].long ?: 0
    val program = json["owner"].text
    val data: ByteArray = json["data"].list.firstOrNull().text?.let { Base64.getDecoder().decode(it) } ?: ByteArray(0)
    private val token = (program == Programs.TOKEN || program == Programs.TOKEN_2022) && data.size >= TOKEN_SIZE && data[STATE].toInt() != 0

    val mint = if (token) key(0) else null
    val holder = if (token) key(32) else null
    val amount: BigInteger = if (token) unsigned(64) else BigInteger.ZERO
    val deposit: Long = lamports - if (mint == Holding.SOL_MINT) amount.toLong() else 0
    val delegate = if (token && int(72) == 1) key(76) else null
    val delegated: BigInteger = if (delegate != null) unsigned(121) else BigInteger.ZERO
    val closer = if (token && int(129) == 1) key(133) else null
    private val stake = program == Programs.STAKE && data.size >= STAKE_KEYS && int(0) in 1..2
    val staker = if (stake) key(12) else null
    val withdrawer = if (stake) key(44) else null

    fun key(at: Int): String = Base58.encode(data.copyOfRange(at, at + Address.LENGTH))
    fun int(at: Int): Int = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(at)
    fun long(at: Int): Long = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getLong(at)
    fun unsigned(at: Int) = BigInteger(java.lang.Long.toUnsignedString(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getLong(at)))

    companion object {
        const val TOKEN_SIZE = 165
        private const val STAKE_KEYS = 76
        private const val STATE = 108

        fun read(json: JsonElement?): AccountState? = json?.takeIf { it is JsonObject && (it["lamports"].long ?: 0) > 0 }?.let(::AccountState)
    }
}

class Simulator(private val rpc: SolanaRpc) {
    internal suspend fun accounts(addresses: List<String>, length: Int? = null): Map<String, AccountState?> = addresses.distinct().chunked(100).flatMap { part ->
        val found = rpc.value("getMultipleAccounts", JsonArray(part.map(::text)), options {
            put("encoding", "base64")
            if (length != null) putJsonObject("dataSlice") {
                put("offset", 0)
                put("length", length)
            }
        }).list
        if (found.size != part.size) throw IOException("Unreadable answer")
        part.zip(found.map(AccountState::read))
    }.toMap()

    suspend fun tables(addresses: List<String>): Map<String, List<String>> = accounts(addresses).mapValues { (_, table) ->
        if (table == null || table.program != Programs.LOOKUP_TABLE || table.data.size < TABLE_HEAD) throw IOException("Unreadable answer")
        (TABLE_HEAD..table.data.size - Address.LENGTH step Address.LENGTH).map(table::key)
    }

    suspend fun decimals(mints: List<String>): Map<String, Int> = accounts(mints, MINT_HEAD).mapNotNull { (mint, state) ->
        state?.takeIf { (it.program == Programs.TOKEN || it.program == Programs.TOKEN_2022) && it.data.size >= MINT_HEAD }?.let { mint to (it.data[MINT_HEAD - 1].toInt() and 255) }
    }.toMap()

    suspend fun run(compiled: Compiled, owner: String, also: List<String> = emptyList()): Outcome =
        run(Transaction.unsigned(compiled.message(Programs.SYSTEM)), compiled.writable, owner, also)

    suspend fun run(transaction: ByteArray, writable: List<String>, owner: String, also: List<String> = emptyList()): Outcome {
        val before = accounts(writable, AccountState.TOKEN_SIZE)
        val watched = writable.filter { it == owner || it in also || before[it] == null || before[it].let { old -> old?.holder == owner || old?.withdrawer == owner || old?.staker == owner } }
        val value = rpc.value("simulateTransaction", text(Base64.getEncoder().encodeToString(transaction)), options {
            put("encoding", "base64")
            put("sigVerify", false)
            put("replaceRecentBlockhash", true)
            putJsonObject("accounts") {
                put("encoding", "base64")
                put("addresses", JsonArray(watched.map(::text)))
            }
        })
        val solBefore = before[owner]?.lamports ?: 0
        if (value["err"] != null) {
            val code = value["err"]["InstructionError"].list.getOrNull(1)["Custom"].long
            return Outcome(explain(value as? JsonObject), code, 0, 0, solBefore, 0, emptyMap(), emptySet())
        }
        val found = value["accounts"].list
        if (found.size != watched.size) throw IOException("Unreadable answer")
        val after = watched.zip(found.map(AccountState::read)).toMap()
        val tokens = mutableMapOf<String, BigInteger>()
        val dangers = mutableSetOf<Danger>()
        var deposits = 0L
        var staked = 0L
        var handed = false
        for (address in watched) {
            val old = before[address]
            val new = after[address]
            if (address == owner) {
                if (new != null && (new.program != Programs.SYSTEM || new.data.isNotEmpty())) dangers += Danger.WalletTakenOver
                continue
            }
            if (old?.withdrawer == owner) staked -= old.lamports
            if (new?.withdrawer == owner) staked += new.lamports
            if (new != null && (old?.withdrawer == owner && new.withdrawer != owner || old?.staker == owner && new.staker != owner)) handed = true
            if (old?.holder == owner && new != null && new.holder != owner) dangers += Danger.AccountGivenAway
            val mine = new?.takeIf { it.holder == owner }
            if (mine != null) {
                if (old == null) deposits += mine.deposit
                if (mine.delegate != null && (mine.delegate != old?.delegate || mine.delegated > old.delegated)) dangers += Danger.SpendingApproval
                if (mine.closer != null && mine.closer != owner && mine.closer != old?.closer) dangers += Danger.AccountGivenAway
            }
            if (old?.holder == owner && new == null) deposits -= old.deposit
            val mint = old?.mint ?: mine?.mint ?: continue
            tokens.merge(mint, (mine?.amount ?: BigInteger.ZERO) - (old?.amount ?: BigInteger.ZERO), BigInteger::add)
        }
        val sol = (after[owner]?.lamports ?: 0) - solBefore
        if (handed && sol <= 0 && tokens.values.none { it.signum() > 0 }) dangers += Danger.AccountGivenAway
        return Outcome(
            failure = null,
            code = null,
            units = value["unitsConsumed"].long?.toInt() ?: throw IOException("Unreadable answer"),
            sol = sol,
            solBefore = solBefore,
            deposits = deposits,
            tokens = tokens.filterValues { it.signum() != 0 },
            dangers = dangers,
            after = after,
            staked = staked,
        )
    }

    private companion object {
        const val TABLE_HEAD = 56
        const val MINT_HEAD = 45
    }
}
