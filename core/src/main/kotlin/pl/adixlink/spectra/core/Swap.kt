package pl.adixlink.spectra.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class SwapQuote(
    val from: Holding,
    val to: Holding,
    val amount: BigInteger,
    val arrives: BigInteger,
    val minimum: BigInteger,
    val impact: Double,
    internal val instructions: List<Instruction>,
    internal val tables: List<String>,
    internal val price: Long,
) {
    val paidValue: Double? get() = from.price?.let { it * units(amount, from) }
    val arrivesValue: Double? get() = to.price?.let { it * units(arrives, to) }

    private fun units(raw: BigInteger, coin: Holding) = raw.toBigDecimal(coin.decimals).toDouble()
}

class SwapPlan(
    val quote: SwapQuote,
    val arrives: BigInteger,
    val fee: Long,
    val tip: Long,
    val setupCost: Long,
    val solLeft: Long,
    internal val compiled: Compiled,
)

sealed interface SwapRefusal {
    data object NoRoute : SwapRefusal
    data object TooComplex : SwapRefusal
    data object PriceMoved : SwapRefusal
    data object NeedsSol : SwapRefusal
    data class DoesMore(val detail: String) : SwapRefusal
    data class Rejected(val reason: String) : SwapRefusal
}

class SwapRefused(val refusal: SwapRefusal) : Exception(refusal.toString())

class Swaps(private val rpc: SolanaRpc, private val http: Http) {
    private val simulator = Simulator(rpc)
    private val jito = Jito(http)

    suspend fun quote(owner: String, from: Holding, to: Holding, amount: BigInteger, slippage: Int? = null): SwapQuote {
        val input = from.mint ?: Holding.SOL_MINT
        val output = to.mint ?: Holding.SOL_MINT
        require(input != output && amount.signum() > 0)
        require(slippage == null || slippage in 1..MAX_SLIPPAGE)
        val answer = try {
            http.get("https://api.jup.ag/swap/v2/build?inputMint=$input&outputMint=$output&amount=$amount&taker=$owner&slippageBps=${slippage ?: "rtse"}&maxBytes=$ROUTE_SIZE&maxAccounts=$ROUTE_ACCOUNTS&forJitoBundle=true")
        } catch (failure: HttpFailure) {
            if (failure.status == 400) refuse(SwapRefusal.NoRoute)
            throw failure
        }
        if (answer["inputMint"].text != input || answer["outputMint"].text != output || answer["inAmount"].text != amount.toString()) throw IOException("Unreadable answer")
        val arrives = answer["outAmount"].text?.toBigIntegerOrNull() ?: throw IOException("Unreadable answer")
        val minimum = answer["otherAmountThreshold"].text?.toBigIntegerOrNull() ?: throw IOException("Unreadable answer")
        if (minimum.signum() <= 0 || minimum > arrives) refuse(SwapRefusal.NoRoute)
        val swap = instruction(answer["swapInstruction"], owner, setOf(Programs.JUPITER)) ?: throw IOException("Unreadable answer")
        val around = setOf(Programs.SYSTEM, Programs.TOKEN, Programs.TOKEN_2022, Programs.ASSOCIATED_TOKEN)
        val setup = (answer["setupInstructions"].list + answer["otherInstructions"].list).mapNotNull { instruction(it, owner, around) }
        val cleanup = instruction(answer["cleanupInstruction"], owner, around)
        val price = answer["computeBudgetInstructions"].list.map { Base64.getDecoder().decode(it["data"].text.orEmpty()) }
            .firstOrNull { it.size == 9 && it[0].toInt() == 3 }?.let { ByteBuffer.wrap(it, 1, 8).order(ByteOrder.LITTLE_ENDIAN).long } ?: 0
        return SwapQuote(
            from, to, amount, arrives, minimum,
            impact = (answer["priceImpactPct"].double ?: 0.0) * 100,
            instructions = setup + swap + listOfNotNull(cleanup),
            tables = (answer["addressesByLookupTableAddress"] as? JsonObject)?.keys.orEmpty().toList(),
            price = price.coerceIn(MIN_PRICE, MAX_PRICE),
        )
    }

    suspend fun plan(owner: String, quote: SwapQuote): SwapPlan {
        val tip = jito.tip(urgent = !quote.from.trusted || !quote.to.trusted)
        val tables = if (quote.tables.isEmpty()) emptyMap() else simulator.tables(quote.tables)
        val body = quote.instructions + Instructions.tip(owner, Jito.TIP_ACCOUNTS.random(), tip, Jito.GUARD)
        fun compiled(units: Int) = Transaction.compile(owner, listOf(Instructions.computeLimit(units), Instructions.computePrice(quote.price)) + body, tables)
        val rate = FeeRate(quote.price)
        val trial = compiled(MAX_UNITS)
        if (trial.size > Transaction.MAX_SIZE || trial.accounts > Transaction.MAX_ACCOUNTS) refuse(SwapRefusal.TooComplex)
        val outcome = simulator.run(trial, owner)
        if (outcome.failure != null) refuse(reason(outcome))
        val (arrives, setup) = check(quote, outcome, rate.fee(MAX_UNITS) + tip)
        val units = (outcome.units * 13 / 10 + 5_000).coerceAtMost(MAX_UNITS)
        val fee = rate.fee(units)
        return SwapPlan(quote, arrives, fee, tip, setup, outcome.solBefore + outcome.sol + rate.fee(MAX_UNITS) - fee, compiled(units))
    }

    suspend fun send(plan: SwapPlan, privateKey: ByteArray, onSigned: (String) -> Unit = {}): SendResult = Sender(rpc, jito.rpc).send(plan.compiled, privateKey, onSigned)

    private fun check(quote: SwapQuote, outcome: Outcome, costs: Long): Pair<BigInteger, Long> {
        if (outcome.dangers.isNotEmpty()) refuse(SwapRefusal.DoesMore(outcome.dangers.first().name))
        if (outcome.staked < 0) refuse(SwapRefusal.DoesMore("OtherToken"))
        val sol = BigInteger.valueOf(outcome.sol + costs) + (outcome.tokens[Holding.SOL_MINT] ?: BigInteger.ZERO)
        val ends = setOf(quote.from.mint, quote.to.mint, Holding.SOL_MINT)
        if (outcome.tokens.any { (mint, change) -> mint !in ends && change.signum() < 0 }) refuse(SwapRefusal.DoesMore("OtherToken"))
        val paid = if (quote.from.mint == null) quote.amount else -(outcome.tokens[quote.from.mint] ?: BigInteger.ZERO)
        if (paid > quote.amount) refuse(SwapRefusal.DoesMore("TakesMore"))
        val deposits = BigInteger.valueOf(outcome.deposits)
        val (arrives, setup) = when {
            quote.to.mint == null -> sol + deposits to deposits
            quote.from.mint == null -> (outcome.tokens[quote.to.mint] ?: BigInteger.ZERO) to -sol - quote.amount
            else -> (outcome.tokens[quote.to.mint] ?: BigInteger.ZERO) to -sol
        }
        if (arrives < quote.minimum) refuse(SwapRefusal.DoesMore("BringsLess"))
        if (setup > MAX_SETUP) refuse(SwapRefusal.DoesMore("CostsMore"))
        return arrives to setup.max(BigInteger.ZERO).toLong()
    }

    private fun reason(outcome: Outcome): SwapRefusal {
        val text = outcome.failure.orEmpty()
        return when {
            outcome.code == SLIPPAGE -> SwapRefusal.PriceMoved
            "insufficient lamports" in text || "InsufficientFundsFor" in text -> SwapRefusal.NeedsSol
            else -> SwapRefusal.Rejected(text)
        }
    }

    private fun instruction(json: JsonElement?, owner: String, programs: Set<String>): Instruction? {
        if (json !is JsonObject) return null
        val program = json["programId"].text
        if (program == null || program !in programs) refuse(SwapRefusal.DoesMore("Program"))
        val accounts = json["accounts"].list.map {
            val address = it["pubkey"].text?.takeIf { key -> Base58.decode(key)?.size == Address.LENGTH } ?: throw IOException("Unreadable answer")
            if (it["isSigner"].bool && address != owner) refuse(SwapRefusal.DoesMore("Signer"))
            AccountUse(address, it["isSigner"].bool, it["isWritable"].bool)
        }
        return Instruction(program, accounts, Base64.getDecoder().decode(json["data"].text.orEmpty()))
    }

    private fun refuse(refusal: SwapRefusal): Nothing = throw SwapRefused(refusal)

    private companion object {
        const val MAX_SLIPPAGE = 5_000
        const val ROUTE_SIZE = 1_080
        const val ROUTE_ACCOUNTS = 52
        const val MAX_UNITS = 1_400_000
        const val MIN_PRICE = 1_000L
        const val MAX_PRICE = 1_000_000L
        const val SLIPPAGE = 6001L
        val MAX_SETUP: BigInteger = BigInteger.valueOf(20_000_000)
    }
}
