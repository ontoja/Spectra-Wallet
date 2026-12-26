package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.SwapPlan
import pl.adixlink.spectra.core.SwapRefusal
import pl.adixlink.spectra.core.SwapRefused
import pl.adixlink.spectra.core.Swaps
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger

enum class CashMove { Sell, Start, Stop, TakeOut }

class CashFlow(private val swaps: Swaps, private val feed: Feed, val move: CashMove, sold: Holding? = null, private val slippage: () -> Int? = { null }) {
    private val id = when (move) {
        CashMove.Sell -> requireNotNull(sold).id
        CashMove.Start -> feed.dollars.id
        CashMove.Stop, CashMove.TakeOut -> Dollars.LENT
    }
    private var last = sold ?: if (move == CashMove.Start) feed.dollars else feed.lent
    val coin: Holding get() = feed.holding(id)?.also { last = it } ?: last
    private val targets: List<Holding>
        get() = when (move) {
            CashMove.Sell -> if (feed.earning.signum() > 0) listOf(feed.lent, feed.dollars) else listOf(feed.dollars)
            CashMove.Start -> listOf(feed.lent)
            CashMove.Stop, CashMove.TakeOut -> listOf(feed.dollars)
        }

    val available: BigInteger get() = feed.holding(id)?.spendable(feed.address) ?: BigInteger.ZERO
    val room: BigInteger get() = if (move == CashMove.TakeOut) feed.inDollars(id, available) else available
    val input = AmountInput(
        if (move == CashMove.TakeOut) Dollars.DECIMALS else coin.decimals,
        { if (move == CashMove.TakeOut) 1.0 else coin.price },
        { room },
    )
    val chosen: Boolean get() = move == CashMove.Sell || move == CashMove.TakeOut
    val over: Boolean get() = chosen && input.amount > room
    val units: BigInteger
        get() = when {
            stage != null -> plan?.quote?.amount ?: BigInteger.ZERO
            move == CashMove.Sell -> input.amount
            move == CashMove.TakeOut -> if (input.amount >= room) available else feed.inShares(input.amount).min(available)
            else -> available
        }

    var plan by mutableStateOf<SwapPlan?>(null)
        private set
    private var plannedAt = 0L
    var problem by mutableStateOf<String?>(null)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    var signature by mutableStateOf<String?>(null)
        private set

    val current: SwapPlan? get() = plan?.takeIf { stage != null || it.quote.amount == units }
    val gets: BigInteger? get() = current?.let { feed.inDollars(it.quote.to.mint, it.arrives) }
    val least: BigInteger? get() = current?.let { feed.inDollars(it.quote.to.mint, it.quote.minimum) }
    val fee: Double? get() = current?.let { ready -> feed.holding(Holding.SOL)?.price?.let { BigDecimal(ready.fee + ready.tip + ready.setupCost).movePointLeft(Holding.SOL_DECIMALS).toDouble() * it } }
    val ready: Boolean get() = stage == null && !over && units.signum() > 0 && current != null
    val loss: Double?
        get() {
            val got = gets?.let(Dollars::value) ?: return null
            val given = if (feed.isCash(coin.mint)) Dollars.value(feed.inDollars(coin.mint, units)) else coin.price?.let { BigDecimal(units, coin.decimals).toDouble() * it }
            if (given == null || given <= 0) return null
            return ((1 - got / given) * 100).takeIf { it >= HIGH_LOSS && given - got >= 0.01 }
        }

    suspend fun keepChecking() {
        problem = null
        if (stage != null || units.signum() <= 0 || over) return
        delay(TYPING)
        while (stage == null) {
            val wait = try {
                check(units)
                problem = null
                REFRESH
            } catch (failure: IOException) {
                if (System.currentTimeMillis() - plannedAt > LIFETIME) plan = null
                if (current == null) problem = explain(failure)
                RETRY
            } catch (refused: SwapRefused) {
                if (stage == null) plan = null
                problem = refusal(refused.refusal)
                REFRESH
            }
            delay(wait)
        }
    }

    private suspend fun check(wanted: BigInteger) {
        val goals = targets
        goals.forEachIndexed { i, goal ->
            try {
                val fresh = swaps.plan(feed.address, swaps.quote(feed.address, coin, goal, wanted, limit(goal)))
                if (stage == null && wanted == units) {
                    plan = fresh
                    plannedAt = System.currentTimeMillis()
                }
                return
            } catch (refused: SwapRefused) {
                val other = refused.refusal
                if (i == goals.lastIndex || other !is SwapRefusal.Rejected && other !in listOf(SwapRefusal.NoRoute, SwapRefusal.TooComplex, SwapRefusal.PriceMoved)) throw refused
            }
        }
    }

    private fun limit(goal: Holding): Int? = if (move != CashMove.Sell) STEADY else slippage() ?: LENT_SLIPPAGE.takeIf { goal.mint == Dollars.LENT }

    private fun refusal(refusal: SwapRefusal): String = when {
        move == CashMove.Sell || refusal !is SwapRefusal.Rejected && refusal != SwapRefusal.NoRoute && refusal != SwapRefusal.TooComplex -> explain(refusal)
        move == CashMove.Start -> "Jupiter Lend isn’t taking new money right now. Try again later."
        move == CashMove.Stop -> "Jupiter Lend can’t pay everything out right now. Try again later."
        else -> "Jupiter Lend can’t pay this out right now. Try a smaller amount or come back later."
    }

    fun start(): Boolean {
        if (!ready || System.currentTimeMillis() - plannedAt > LIFETIME) return false
        stage = SendStage.Sending
        return true
    }

    suspend fun submit(privateKey: ByteArray) {
        val ready = plan ?: return
        stage = swaps.deliver(ready, privateKey) { signature = it }
    }

    private companion object {
        const val TYPING = 600L
        const val REFRESH = 20_000L
        const val RETRY = 5_000L
        const val LIFETIME = 45_000L
        const val HIGH_LOSS = 3.0
        const val STEADY = 10
    }
}
