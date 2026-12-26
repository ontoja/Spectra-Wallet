package pl.adixlink.spectra.core

import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.math.BigInteger
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Epoch(val number: Long, val left: Long, val length: Long) {
    val perYear: Double get() = if (length > 0) YEAR / length else 0.0

    private companion object {
        const val YEAR = 31_557_600_000.0
    }
}

class Validator(val vote: String, val identity: String, val fee: Int, val stake: Long, val online: Boolean, val name: String? = null) {
    val label: String get() = name ?: Address.short(vote)
}

class Validators(val all: Map<String, Validator>, private val good: List<Validator>, private val yearly: Double?) {
    val suggested: List<Validator> = good.sortedWith(compareBy<Validator> { it.fee }.thenBy { it.name == null }.thenByDescending { it.stake }).take(SUGGESTED)

    fun yearly(validator: Validator): Double? = yearly?.let { it * (100 - validator.fee) / 100 }

    fun named(names: Map<String, String>): Validators {
        val known = all.mapValues { (_, one) -> Validator(one.vote, one.identity, one.fee, one.stake, one.online, names[one.identity]) }
        return Validators(known, good.map { known.getValue(it.vote) }, yearly)
    }

    private companion object {
        const val SUGGESTED = 30
    }
}

enum class StakeState { Idle, Activating, Active, Deactivating, Inactive }

class StakeAccount(val address: String, val lamports: Long, val vote: String?, val state: StakeState)

class Positions(val epoch: Epoch, val accounts: List<StakeAccount>) {
    val lamports: Long get() = accounts.sumOf { it.lamports }
}

class Pool(
    val address: String,
    val reserve: String,
    val mint: String,
    val feeAccount: String,
    val open: Boolean,
    private val total: BigInteger,
    private val supply: BigInteger,
    private val fee: Pair<BigInteger, BigInteger>,
    private val growth: Double?,
) {
    val authority: String = Address.derived(Programs.STAKE_POOL, Address.bytes(address), "withdraw".toByteArray())

    fun tokens(lamports: Long): BigInteger {
        val minted = BigInteger.valueOf(lamports) * supply / total
        return if (fee.second.signum() == 0) minted else minted - minted * fee.first / fee.second
    }

    fun lamports(tokens: BigInteger): BigInteger = tokens * total / supply

    fun yearly(epoch: Epoch): Double? = growth?.let { it * epoch.perYear }

    companion object {
        const val JITO = "Jito4APyf642JPZPx3hGc6WWJ8zPKtRbRs4P815Awbb"
        const val JITOSOL = "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn"
        private const val RESERVE = 130
        private const val MAX_GROWTH = 0.002

        internal fun read(address: String, state: AccountState): Pool {
            val data = ByteBuffer.wrap(state.data).order(ByteOrder.LITTLE_ENDIAN)
            fun key() = Base58.encode(ByteArray(Address.LENGTH).also { data.get(it) })
            fun number() = BigInteger(java.lang.Long.toUnsignedString(data.long))
            fun fee() = number().let { bottom -> number() to bottom }
            fun maybe(read: () -> Any) = if (data.get().toInt() != 0) read() else null
            try {
                if (state.program != Programs.STAKE_POOL || data.get().toInt() != 1) throw IOException("Unreadable answer")
                data.position(RESERVE)
                val reserve = key()
                val mint = key()
                val feeAccount = key()
                val tokenProgram = key()
                val total = number()
                val supply = number()
                data.position(data.position() + 56)
                fee()
                maybe(::fee)
                maybe(::key)
                maybe(::key)
                fee()
                fee()
                maybe(::fee)
                data.get()
                val guarded = maybe(::key) != null
                val deposit = fee()
                data.get()
                maybe(::key)
                fee()
                maybe(::fee)
                val supplyBefore = number()
                val totalBefore = number()
                if (mint != JITOSOL || tokenProgram != Programs.TOKEN || total.signum() <= 0 || supply.signum() <= 0) throw IOException("Unreadable answer")
                val growth = if (supplyBefore.signum() > 0 && totalBefore.signum() > 0) (total.toDouble() / supply.toDouble()) / (totalBefore.toDouble() / supplyBefore.toDouble()) - 1 else null
                return Pool(address, reserve, mint, feeAccount, !guarded, total, supply, deposit, growth?.takeIf { it > 0 && it < MAX_GROWTH })
            } catch (failure: BufferUnderflowException) {
                throw IOException("Unreadable answer", failure)
            } catch (failure: IllegalArgumentException) {
                throw IOException("Unreadable answer", failure)
            }
        }
    }
}

enum class StakeMove { Deposit, Delegate, Deactivate, Withdraw }

class StakePlan(
    val move: StakeMove,
    val amount: Long,
    val arrives: BigInteger,
    val fee: Long,
    val deposit: Long,
    val solLeft: Long,
    val validator: Validator?,
    val account: String?,
    internal val compiled: Compiled,
)

sealed interface StakeRefusal {
    data class TooSmall(val minimum: Long) : StakeRefusal
    data object NeedsSol : StakeRefusal
    data object Busy : StakeRefusal
    data object Closed : StakeRefusal
    data object Locked : StakeRefusal
    data object NoRoom : StakeRefusal
    data object Gone : StakeRefusal
    data object Unexpected : StakeRefusal
    data class Rejected(val reason: String) : StakeRefusal
}

class StakeRefused(val refusal: StakeRefusal) : Exception(refusal.toString())

class Stakes(private val rpc: SolanaRpc, private val poolAddress: String? = Pool.JITO) {
    private class Vote(val validator: Validator, val pace: Double)
    private class Checked(val outcome: Outcome, val fee: Long, val compiled: Compiled) {
        val left: Long get() = outcome.solBefore + outcome.sol
    }

    private val simulator = Simulator(rpc)
    private var names: Map<String, String>? = null

    val liquid: Boolean get() = poolAddress != null

    suspend fun epoch(): Epoch {
        val info = rpc.call("getEpochInfo", options())
        val samples = rpc.call("getRecentPerformanceSamples", number(SAMPLES)).list
        val slots = samples.sumOf { it["numSlots"].long ?: 0 }
        val slot = if (slots > 0) samples.sumOf { it["samplePeriodSecs"].long ?: 0 } * 1000.0 / slots else 400.0
        val size = info["slotsInEpoch"].long ?: throw IOException("Unreadable answer")
        val place = info["slotIndex"].long ?: throw IOException("Unreadable answer")
        return Epoch(info["epoch"].long ?: throw IOException("Unreadable answer"), ((size - place) * slot).toLong(), (size * slot).toLong())
    }

    suspend fun positions(owner: String): Positions = coroutineScope {
        val epoch = async { epoch() }
        val found = rpc.call("getProgramAccounts", text(Programs.STAKE), options {
            put("encoding", "base64")
            putJsonArray("filters") {
                addJsonObject { put("dataSize", STAKE_SIZE) }
                addJsonObject {
                    putJsonObject("memcmp") {
                        put("offset", WITHDRAWER)
                        put("bytes", owner)
                    }
                }
            }
        }).list
        val now = epoch.await()
        Positions(now, found.mapNotNull { entry -> position(entry["pubkey"].text, AccountState.read(entry["account"]), owner, now.number) }.sortedByDescending { it.lamports })
    }

    private fun position(address: String?, state: AccountState?, owner: String, epoch: Long): StakeAccount? {
        if (address == null || state == null || state.program != Programs.STAKE || state.data.size < STAKE_SIZE) return null
        val kind = state.int(0)
        if (kind !in 1..2 || state.key(STAKER) != owner || state.key(WITHDRAWER) != owner) return null
        if (kind == 1) return StakeAccount(address, state.lamports, null, StakeState.Idle)
        val starts = state.long(ACTIVATION)
        val ends = state.long(DEACTIVATION)
        val status = when {
            ends == NEVER -> if (starts >= epoch) StakeState.Activating else StakeState.Active
            starts == ends || ends < epoch -> StakeState.Inactive
            else -> StakeState.Deactivating
        }
        return StakeAccount(address, state.lamports, state.key(VOTER), status)
    }

    suspend fun validators(): Validators = coroutineScope {
        val rate = async { quietly { rpc.call("getInflationRate")["validator"].double } }
        val supply = async { quietly { rpc.value("getSupply", options { put("excludeNonCirculatingAccountsList", true) })["total"].double } }
        val answer = rpc.call("getVoteAccounts", options())
        val epoch = answer["current"].list.maxOfOrNull { it["epochCredits"].list.lastOrNull().list.firstOrNull().long ?: 0 } ?: 0
        fun read(entry: JsonElement, online: Boolean): Vote? {
            val vote = entry["votePubkey"].text?.takeIf { Base58.decode(it)?.size == Address.LENGTH } ?: return null
            val stake = entry["activatedStake"].long ?: return null
            val earned = entry["epochCredits"].list.map { it.list }.firstOrNull { it.firstOrNull().long == epoch - 1 }?.let { (it.getOrNull(1).long ?: 0) - (it.getOrNull(2).long ?: 0) } ?: 0
            val validator = Validator(vote, entry["nodePubkey"].text ?: return null, entry["commission"].long?.toInt()?.coerceIn(0, 100) ?: return null, stake, online)
            return Vote(validator, if (stake > 0) earned.toDouble() / stake else 0.0)
        }
        val current = answer["current"].list.mapNotNull { read(it, true) }
        val all = current + answer["delinquent"].list.mapNotNull { read(it, false) }
        val total = all.sumOf { it.validator.stake }
        var counted = 0L
        val largest = current.sortedByDescending { it.validator.stake }.takeWhile { vote -> (counted <= total / 3).also { counted += vote.validator.stake } }.map { it.validator.vote }.toSet()
        val usual = current.map { it.pace }.sorted().getOrNull(current.size / 2) ?: 0.0
        val good = current.filter { it.validator.fee <= MAX_FEE && it.validator.vote !in largest && it.validator.stake >= total / SMALLEST && it.pace >= usual * SLOWEST }.map { it.validator }
        val suggested = if (good.size >= FEW) good else current.map { it.validator }.filter { it.fee < 100 }.ifEmpty { current.map { it.validator } }
        val inflation = rate.await()
        val coins = supply.await()
        Validators(
            all = all.associate { it.validator.vote to it.validator },
            good = suggested,
            yearly = if (inflation != null && coins != null && total > 0) (inflation * coins / total).takeIf { it > 0 && it < 1 } else null,
        )
    }

    suspend fun names(): Map<String, String> = names ?: rpc.call("getProgramAccounts", text(Programs.CONFIG), options { put("encoding", "jsonParsed") }).list.mapNotNull { entry ->
        val parsed = entry["account"]["data"]["parsed"]
        if (parsed["type"].text != "validatorInfo") return@mapNotNull null
        val identity = parsed["info"]["keys"].list.firstOrNull { it["signer"].bool }?.get("pubkey").text ?: return@mapNotNull null
        val name = clean(parsed["info"]["configData"]["name"].text?.replace(SYMBOLS, " ")?.replace(SPACES, " "), NAME) ?: return@mapNotNull null
        identity to name
    }.toMap().also { names = it }

    suspend fun pool(): Pool? {
        val address = poolAddress ?: return null
        return Pool.read(address, simulator.accounts(listOf(address))[address] ?: throw IOException("Unreadable answer"))
    }

    suspend fun rewards(accounts: List<String>, epoch: Long): Map<String, Long>? = quietly {
        val answer = rpc.call("getInflationReward", buildJsonArray { accounts.forEach { add(it) } }, options { put("epoch", epoch) }).list
        accounts.zip(answer).mapNotNull { (address, reward) -> reward["amount"].long?.let { address to it } }.toMap()
    }

    suspend fun minimum(): Long = rpc.value("getStakeMinimumDelegation", options()).long ?: throw IOException("Unreadable answer")

    suspend fun deposit(owner: String, lamports: Long): StakePlan {
        val pool = pool()?.takeIf { it.open } ?: refuse(StakeRefusal.Closed)
        val target = Address.tokenAccount(owner, pool.mint, Programs.TOKEN)
        val rent = if (simulator.accounts(listOf(target), 0)[target] == null) minimumBalance(AccountState.TOKEN_SIZE) else 0
        val least = pool.tokens(lamports) * BigInteger.valueOf(999) / BigInteger.valueOf(1000)
        if (least.signum() <= 0) refuse(StakeRefusal.TooSmall(pool.lamports(BigInteger.valueOf(1000)).toLong()))
        val body = listOfNotNull(
            Instructions.createTokenAccount(owner, target, owner, pool.mint, Programs.TOKEN).takeIf { rent > 0 },
            Instructions.depositSol(pool, owner, target, lamports, least.toLong()),
        )
        val done = check(owner, body, emptyList(), POOL_BUSY)
        val arrives = done.outcome.tokens[pool.mint] ?: BigInteger.ZERO
        if (done.outcome.tokens.keys != setOf(pool.mint) || arrives < least || done.outcome.deposits != rent || done.outcome.sol != -(lamports + rent + done.fee)) refuse(StakeRefusal.Unexpected)
        return StakePlan(StakeMove.Deposit, lamports, arrives, done.fee, rent, done.left, null, null, done.compiled)
    }

    suspend fun delegate(owner: String, validator: Validator, lamports: Long): StakePlan {
        val minimum = minimum()
        if (lamports < minimum) refuse(StakeRefusal.TooSmall(minimum))
        val rent = minimumBalance(STAKE_SIZE)
        val seats = (0 until SEATS).map { "stake:$it" }.associateBy { Address.seeded(owner, it, Programs.STAKE) }
        val taken = simulator.accounts(seats.keys.toList(), 0)
        val address = seats.keys.firstOrNull { taken[it] == null } ?: refuse(StakeRefusal.NoRoom)
        val body = listOf(
            Instructions.createWithSeed(owner, address, seats.getValue(address), lamports + rent, STAKE_SIZE.toLong(), Programs.STAKE),
            Instructions.initializeStake(address, owner),
            Instructions.delegateStake(address, validator.vote, owner),
        )
        val done = check(owner, body, listOf(address), STAKE_BUSY)
        val made = done.outcome.after[address]
        val right = made != null && mine(made, owner) && made.lamports == lamports + rent && made.int(0) == 2 && made.data.copyOfRange(LOCKUP, VOTER).all { it.toInt() == 0 } &&
            made.key(VOTER) == validator.vote && made.long(DELEGATED) == lamports
        if (!right || done.outcome.tokens.isNotEmpty() || done.outcome.sol != -(lamports + rent + done.fee)) refuse(StakeRefusal.Unexpected)
        return StakePlan(StakeMove.Delegate, lamports, BigInteger.ZERO, done.fee, rent, done.left, validator, address, done.compiled)
    }

    suspend fun deactivate(owner: String, address: String): StakePlan {
        val before = simulator.accounts(listOf(address))[address] ?: refuse(StakeRefusal.Gone)
        val done = check(owner, listOf(Instructions.deactivateStake(address, owner)), listOf(address), STAKE_BUSY)
        val after = done.outcome.after[address]
        val right = after != null && mine(after, owner) && after.lamports == before.lamports && after.long(DEACTIVATION) != NEVER
        if (!right || done.outcome.tokens.isNotEmpty() || done.outcome.sol != -done.fee) refuse(StakeRefusal.Unexpected)
        return StakePlan(StakeMove.Deactivate, before.lamports, BigInteger.ZERO, done.fee, 0, done.left, null, address, done.compiled)
    }

    suspend fun withdraw(owner: String, address: String): StakePlan {
        val lamports = simulator.accounts(listOf(address), 0)[address]?.lamports ?: refuse(StakeRefusal.Gone)
        val done = check(owner, listOf(Instructions.withdrawStake(address, owner, lamports)), listOf(address), STAKE_BUSY)
        if (done.outcome.after[address] != null || done.outcome.tokens.isNotEmpty() || done.outcome.sol != lamports - done.fee) refuse(StakeRefusal.Unexpected)
        return StakePlan(StakeMove.Withdraw, lamports, BigInteger.valueOf(lamports), done.fee, 0, done.left, null, address, done.compiled)
    }

    suspend fun send(plan: StakePlan, privateKey: ByteArray): SendResult = Sender(rpc).send(plan.compiled, privateKey)

    private fun mine(state: AccountState, owner: String) =
        state.program == Programs.STAKE && state.data.size >= STAKE_SIZE && state.key(STAKER) == owner && state.key(WITHDRAWER) == owner

    private suspend fun check(owner: String, body: List<Instruction>, watch: List<String>, busy: Set<Long>): Checked {
        val rate = Transfers(rpc).feeRate(owner)
        fun compiled(units: Int) = Transaction.compile(owner, listOf(Instructions.computeLimit(units), Instructions.computePrice(rate.price)) + body)
        val trial = simulator.run(compiled(MAX_UNITS), owner, watch)
        if (trial.failure != null) refuse(reason(trial, busy))
        val units = trial.units * 6 / 5 + 2_000
        val ready = compiled(units)
        val outcome = simulator.run(ready, owner, watch)
        if (outcome.failure != null) refuse(reason(outcome, busy))
        if (outcome.dangers.isNotEmpty()) refuse(StakeRefusal.Unexpected)
        return Checked(outcome, rate.fee(units), ready)
    }

    private fun reason(outcome: Outcome, busy: Set<Long>): StakeRefusal {
        val text = outcome.failure.orEmpty()
        return when {
            outcome.code in busy -> StakeRefusal.Busy
            busy === STAKE_BUSY && outcome.code == LOCKED -> StakeRefusal.Locked
            "insufficient lamports" in text || "InsufficientFundsFor" in text -> StakeRefusal.NeedsSol
            else -> StakeRefusal.Rejected(text)
        }
    }

    private suspend fun minimumBalance(space: Int): Long = rpc.call("getMinimumBalanceForRentExemption", number(space)).long ?: throw IOException("Unreadable answer")

    private suspend fun <T> quietly(read: suspend () -> T?): T? = try {
        read()
    } catch (_: IOException) {
        null
    }

    private fun refuse(refusal: StakeRefusal): Nothing = throw StakeRefused(refusal)

    private companion object {
        const val STAKE_SIZE = 200
        const val STAKER = 12
        const val WITHDRAWER = 44
        const val LOCKUP = 76
        const val VOTER = 124
        const val DELEGATED = 156
        const val ACTIVATION = 164
        const val DEACTIVATION = 172
        const val NEVER = -1L
        const val LOCKED = 1L
        const val SEATS = 32
        const val MAX_UNITS = 300_000
        const val SAMPLES = 10
        const val FEW = 3
        const val MAX_FEE = 10
        const val SMALLEST = 20_000
        const val SLOWEST = 0.85
        const val NAME = 40
        val STAKE_BUSY = setOf(16L)
        val POOL_BUSY = setOf(16L, 17L)
        val SYMBOLS = Regex("[^\\p{L}\\p{N} .,&|'()/+:_-]")
        val SPACES = Regex(" +")
    }
}
