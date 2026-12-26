package pl.adixlink.spectra.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

enum class Speed(internal val times: Long, internal val least: Long, internal val most: Long) {
    Normal(1, 10_000, 5_000_000),
    Fast(5, 200_000, 10_000_000),
    Turbo(25, 2_000_000, 50_000_000),
}

class FeeRate(private val microLamports: Long) {
    val price: Long get() = microLamports

    fun fee(units: Int): Long = SIGNATURE_FEE + (microLamports * units + 999_999) / 1_000_000

    val transferFee: Long get() = fee(SOL_UNITS)

    fun transferFee(tipped: Boolean): Long = fee(units(tipped))

    companion object {
        const val SIGNATURE_FEE = 5_000L
        const val SOL_UNITS = 500
        const val TOKEN_ESTIMATE = 40_000
        private const val TIP_UNITS = 150

        fun units(tipped: Boolean): Int = if (tipped) SOL_UNITS + TIP_UNITS else SOL_UNITS
    }
}

class TransferPlan(
    val from: String,
    val to: String,
    val holding: Holding,
    val amount: BigInteger,
    val arrives: BigInteger,
    val fee: Long,
    val tip: Long,
    val accountCost: Long,
    val newRecipient: Boolean,
    val solLeft: Long,
    internal val instructions: List<Instruction>,
)

sealed interface Refusal {
    data object OwnAddress : Refusal
    data object NotAWallet : Refusal
    data object NobodyHasTheKey : Refusal
    data object TooManyAccounts : Refusal
    data class TooSmall(val minimum: Long) : Refusal
    data class NeedsSol(val missing: Long) : Refusal
    data class LeavesTooLittle(val minimum: Long) : Refusal
    data class Rejected(val reason: String) : Refusal
}

sealed interface PlanResult {
    class Ready(val plan: TransferPlan) : PlanResult
    class Refused(val refusal: Refusal) : PlanResult
}

class Transfers(private val rpc: SolanaRpc, private val jito: Jito? = null) {
    private class Account(val owner: String, val lamports: Long)
    private class Simulation(val error: String?, val units: Int, val target: JsonElement?)

    val pushes: Boolean get() = jito != null

    suspend fun feeRates(from: String): Map<Speed, FeeRate> {
        val recent = rpc.call("getRecentPrioritizationFees", JsonArray(listOf(text(from)))).list.mapNotNull { it["prioritizationFee"].long }.sorted()
        val usual = if (recent.isEmpty()) 0 else recent[recent.size * 3 / 4]
        return Speed.entries.associateWith { FeeRate((usual.coerceAtMost(it.most) * it.times).coerceIn(it.least, it.most)) }
    }

    suspend fun feeRate(from: String, speed: Speed = Speed.Normal): FeeRate = feeRates(from).getValue(speed)

    suspend fun tip(speed: Speed): Long = jito?.tip(urgent = speed == Speed.Turbo) ?: 0

    suspend fun judge(from: String, to: String): Refusal? = judge(from, to, if (to == from) null else account(to))

    private fun judge(from: String, to: String, recipient: Account?): Refusal? = when {
        to == from -> Refusal.OwnAddress
        recipient == null && !Address.hasPrivateKey(to) -> Refusal.NobodyHasTheKey
        recipient != null && recipient.owner != Programs.SYSTEM -> Refusal.NotAWallet
        else -> null
    }

    suspend fun plan(from: String, to: String, holding: Holding, amount: BigInteger, lamports: Long, rate: FeeRate, reference: String? = null, tip: Long = 0): PlanResult {
        require(amount.signum() > 0 && amount <= holding.amount && tip >= 0)
        if (to == from) return refuse(Refusal.OwnAddress)
        val recipient = account(to)
        judge(from, to, recipient)?.let { return refuse(it) }
        val push = if (jito == null) 0 else tip
        return if (holding.mint == null) planSol(from, to, holding, amount, lamports, rate, reference, recipient, push) else planToken(from, to, holding, holding.mint, amount, lamports, rate, reference, recipient, push)
    }

    private fun tips(from: String, tip: Long) = if (tip > 0) listOf(Instructions.transfer(from, Jito.TIP_ACCOUNTS.random(), tip)) else emptyList()

    private suspend fun planSol(from: String, to: String, holding: Holding, amount: BigInteger, lamports: Long, rate: FeeRate, reference: String?, recipient: Account?, tip: Long): PlanResult {
        val minimum = minimumBalance(0)
        val sent = amount.longValueExact()
        val units = FeeRate.units(tip > 0)
        val fee = rate.fee(units)
        if ((recipient?.lamports ?: 0) + sent < minimum) return refuse(Refusal.TooSmall(minimum))
        val left = lamports - sent - fee - tip
        checkRest(left, minimum)?.let { return refuse(it) }
        val instructions = budget(units, rate) + Instructions.transfer(from, to, sent).noting(reference) + tips(from, tip)
        val result = simulate(from, instructions, to)
        if (result.error != null) return refuse(Refusal.Rejected(result.error))
        val arrives = (result.target["lamports"].long ?: 0) - (recipient?.lamports ?: 0)
        return PlanResult.Ready(TransferPlan(from, to, holding, amount, BigInteger.valueOf(arrives), fee, tip, 0, recipient == null, left, instructions))
    }

    private suspend fun planToken(from: String, to: String, holding: Holding, mint: String, amount: BigInteger, lamports: Long, rate: FeeRate, reference: String?, recipient: Account?, tip: Long): PlanResult {
        val target = Address.tokenAccount(to, mint, holding.program)
        val existing = account(target)
        val cost = if (existing == null) minimumBalance(holding.accounts.maxOf { it.space }) else 0
        val minimum = minimumBalance(0)
        checkRest(lamports - cost - tip - rate.fee(TOKEN_UNITS), minimum)?.let { return refuse(it) }
        val moves = buildList {
            if (existing == null) add(Instructions.createTokenAccount(from, target, to, mint, holding.program))
            var rest = amount
            for (account in holding.accounts) {
                if (rest.signum() == 0) break
                val part = account.amount.min(rest)
                if (part.signum() == 0) continue
                add(Instructions.transferToken(account.address, mint, target, from, part.toLong(), holding.decimals, holding.program).noting(reference))
                rest -= part
            }
            addAll(tips(from, tip))
        }
        if (Transaction.unsigned(Transaction.message(from, budget(TOKEN_UNITS, rate) + moves, Programs.SYSTEM)).size > Transaction.MAX_SIZE) return refuse(Refusal.TooManyAccounts)
        val before = if (existing == null) BigInteger.ZERO else rpc.value("getTokenAccountBalance", text(target), options())["amount"].text?.toBigIntegerOrNull() ?: BigInteger.ZERO
        val result = simulate(from, budget(TOKEN_UNITS, rate) + moves, target)
        if (result.error != null) return refuse(Refusal.Rejected(result.error))
        val units = result.units * 6 / 5 + 1_000
        val fee = rate.fee(units)
        val arrives = tokenAmount(result.target) - before
        return PlanResult.Ready(TransferPlan(from, to, holding, amount, arrives, fee, tip, cost, recipient == null && existing == null, lamports - cost - fee - tip, budget(units, rate) + moves))
    }

    suspend fun takesOnly(plan: TransferPlan): Boolean {
        val outcome = Simulator(rpc).run(Transaction.compile(plan.from, plan.instructions), plan.from)
        val sol = BigInteger.valueOf(plan.fee + plan.tip + plan.accountCost) + if (plan.holding.mint == null) plan.amount else BigInteger.ZERO
        val tokens = if (plan.holding.mint == null) emptyMap() else mapOf(plan.holding.mint to -plan.amount)
        return outcome.failure == null && outcome.dangers.isEmpty() && outcome.staked == 0L && BigInteger.valueOf(-outcome.sol) == sol && outcome.tokens == tokens && plan.arrives == plan.amount
    }

    suspend fun send(plan: TransferPlan, privateKey: ByteArray, onSigned: (String) -> Unit = {}): SendResult = Sender(rpc, jito?.rpc?.takeIf { plan.tip > 0 }).send(Transaction.compile(plan.from, plan.instructions), privateKey, onSigned)

    suspend fun look(signature: String): SendResult? = Sender(rpc).look(signature)

    private suspend fun simulate(payer: String, instructions: List<Instruction>, target: String): Simulation {
        val transaction = Transaction.unsigned(Transaction.message(payer, instructions, Programs.SYSTEM))
        val value = rpc.value("simulateTransaction", text(Base64.getEncoder().encodeToString(transaction)), options {
            put("encoding", "base64")
            put("sigVerify", false)
            put("replaceRecentBlockhash", true)
            putJsonObject("accounts") {
                put("encoding", "base64")
                putJsonArray("addresses") { add(text(target)) }
            }
        })
        return Simulation(
            error = if (value["err"] != null) explain(value as? JsonObject) else null,
            units = value["unitsConsumed"].long?.toInt() ?: TOKEN_UNITS,
            target = value["accounts"].list.firstOrNull(),
        )
    }

    private suspend fun account(address: String): Account? {
        val value = rpc.value("getAccountInfo", text(address), options {
            put("encoding", "base64")
            putJsonObject("dataSlice") {
                put("offset", 0)
                put("length", 0)
            }
        })
        return value["owner"].text?.let { Account(it, value["lamports"].long ?: 0) }
    }

    private suspend fun minimumBalance(space: Int): Long = rpc.call("getMinimumBalanceForRentExemption", number(space)).long ?: throw IOException("Unreadable answer")

    private fun checkRest(left: Long, minimum: Long): Refusal? = when {
        left < 0 -> Refusal.NeedsSol(-left)
        left in 1 until minimum -> Refusal.LeavesTooLittle(minimum)
        else -> null
    }

    private fun budget(units: Int, rate: FeeRate) = listOf(Instructions.computeLimit(units), Instructions.computePrice(rate.price))

    private fun tokenAmount(account: JsonElement?): BigInteger {
        val data = account["data"].list.firstOrNull().text?.let { Base64.getDecoder().decode(it) } ?: throw IOException("Unreadable answer")
        val raw = ByteBuffer.wrap(data, 64, 8).order(ByteOrder.LITTLE_ENDIAN).long
        return BigInteger(java.lang.Long.toUnsignedString(raw))
    }

    private fun refuse(refusal: Refusal) = PlanResult.Refused(refusal)

    private companion object {
        const val TOKEN_UNITS = 200_000
    }
}
