package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.RiskLevel
import pl.adixlink.spectra.core.SendResult
import pl.adixlink.spectra.core.SwapPlan
import pl.adixlink.spectra.core.SwapQuote
import pl.adixlink.spectra.core.SwapRefusal
import pl.adixlink.spectra.core.SwapRefused
import pl.adixlink.spectra.core.Swaps
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

class AskedSlippage(val bps: Int?)

class SwapFlow(
    private val swaps: Swaps,
    private val owner: String,
    from: Holding,
    to: Holding,
    private val scope: CoroutineScope,
    private val judged: RiskLevel? = null,
    private val slippage: () -> Int? = { null },
    asked: AskedSlippage? = null,
    private val current: (String) -> Holding?,
) {
    var from by mutableStateOf(from)
        private set
    var to by mutableStateOf(to)
        private set
    var typed by mutableStateOf("")
        private set
    var dollars by mutableStateOf(false)
        private set
    var spend by mutableStateOf("")
        private set
    var quote by mutableStateOf<SwapQuote?>(null)
        private set
    var asks by mutableStateOf(asked)
    private var refusal by mutableStateOf<String?>(null)
    private var trouble by mutableStateOf<String?>(null)
    val problem: String? get() = refusal ?: trouble
    var checking by mutableStateOf(false)
        private set
    var plan by mutableStateOf<SwapPlan?>(null)
        private set
    var outdated by mutableStateOf(false)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    var signature by mutableStateOf<String?>(null)
        private set
    private var quotedAt = 0L
    private val judgedId = to.id

    val risk: RiskLevel? get() = judged.takeIf { to.id == judgedId }
    val calm: Boolean
        get() {
            val quote = plan?.quote ?: return false
            val paid = quote.paidValue ?: return false
            val back = quote.arrivesValue ?: return false
            return problem == null && to.trusted && risk != RiskLevel.High && back > paid * 0.97
        }
    val buying: Boolean get() = risk != null && from.mint == null
    val amount: BigInteger get() = Format.parse(typed.ifEmpty { "0" }, from.decimals)
    val available: BigInteger
        get() = current(from.id)?.spendable(owner) ?: BigInteger.ZERO

    fun type(text: String) {
        val clean = text.replace(',', '.').filter { it.isDigit() || it == '.' }
        val whole = clean.substringBefore('.').trimStart('0').take(13)
        val rest = clean.substringAfter('.', "").filter { it.isDigit() }.take(from.decimals)
        val next = if ('.' in clean && from.decimals > 0) "${whole.ifEmpty { "0" }}.$rest" else whole.ifEmpty { if (clean.isEmpty()) "" else "0" }
        if (next == typed) return
        typed = next
        forget()
    }

    fun useMax() {
        type(Format.typed(available, from.decimals))
        matchSpend()
    }

    val part: Float get() = if (available.signum() == 0) 0f else (amount.toDouble() / available.toDouble()).coerceIn(0.0, 1.0).toFloat()

    fun share(part: Float) {
        if (part >= 0.98f) return useMax()
        type(Format.share(available, from.decimals, part))
        matchSpend()
    }

    fun press(key: Char) {
        if (dollars) spendOn(next(spend, key, 2)) else type(next(typed, key, from.decimals))
    }

    fun erase() {
        if (dollars) spendOn(spend.dropLast(1)) else type(typed.dropLast(1))
    }

    fun toggleDollars() {
        if (dollars) {
            dollars = false
            spend = ""
            return
        }
        if (price() == null) return
        dollars = true
        matchSpend()
    }

    fun retune() = forget()

    private fun price(): BigDecimal? = from.price?.takeIf { it > 0 }?.let(BigDecimal::valueOf)

    private fun matchSpend() {
        if (!dollars) return
        val price = price() ?: return
        spend = if (amount.signum() == 0) "" else BigDecimal(amount, from.decimals).multiply(price).setScale(2, RoundingMode.DOWN).stripTrailingZeros().toPlainString()
    }

    private fun spendOn(text: String) {
        val price = price() ?: return
        spend = text
        val tokens = (text.toBigDecimalOrNull() ?: BigDecimal.ZERO).divide(price, from.decimals, RoundingMode.DOWN)
        val next = if (tokens.signum() == 0) "" else tokens.stripTrailingZeros().toPlainString()
        if (next == typed) return
        typed = next
        forget()
    }

    private fun next(text: String, key: Char, decimals: Int): String {
        val after = text.substringAfter('.', "").length
        return when {
            key == '.' -> if ('.' in text || decimals == 0) text else text.ifEmpty { "0" } + "."
            text == "0" -> key.toString()
            '.' in text && after >= decimals || text.length >= 20 -> text
            else -> text + key
        }
    }

    fun pay(coin: Holding) {
        if (coin.id == to.id) to = from
        from = coin
        typed = ""
        dollars = false
        spend = ""
        forget()
    }

    fun get(coin: Holding) {
        if (coin.id == from.id) {
            from = to
            typed = ""
            dollars = false
            spend = ""
        }
        to = coin
        forget()
    }

    fun update(coin: Holding) {
        if (coin.id == to.id) to = coin
    }

    private fun forget() {
        quote = null
        refusal = null
        trouble = null
    }

    suspend fun keepQuoting() {
        if (amount.signum() <= 0) return
        delay(TYPING)
        while (true) {
            try {
                refresh()
                trouble = null
            } catch (failure: IOException) {
                if (quote == null) trouble = explain(failure)
            } catch (refused: SwapRefused) {
                quote = null
                trouble = explain(refused.refusal)
            }
            delay(REFRESH)
        }
    }

    private suspend fun refresh(): SwapQuote {
        val (source, target, wanted) = Triple(from, to, amount)
        val fresh = swaps.quote(owner, source, target, wanted, slippage() ?: LENT_SLIPPAGE.takeIf { source.mint == Dollars.LENT || target.mint == Dollars.LENT })
        if (source.id == from.id && target.id == to.id && wanted == amount) {
            quote = fresh
            quotedAt = System.currentTimeMillis()
        }
        return fresh
    }

    fun check(ready: () -> Unit) {
        if (checking || amount.signum() <= 0 || amount > available) return
        checking = true
        refusal = null
        scope.launch {
            try {
                val known = quote?.takeIf { System.currentTimeMillis() - quotedAt < FRESH && it.amount == amount && it.from.id == from.id && it.to === to }
                plan = swaps.plan(owner, known ?: refresh())
                outdated = false
                ready()
            } catch (failure: IOException) {
                refusal = explain(failure)
            } catch (refused: SwapRefused) {
                refusal = explain(refused.refusal)
            } finally {
                checking = false
            }
        }
    }

    suspend fun age() {
        delay(LIFETIME)
        outdated = true
    }

    fun expire() {
        outdated = true
    }

    fun start(): Boolean {
        if (plan == null || stage != null || checking || outdated) return false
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
        const val FRESH = 8_000L
        const val LIFETIME = 45_000L
    }
}

internal const val LENT_SLIPPAGE = 100
private val RESERVE: BigInteger = BigInteger.valueOf(10_000_000)

internal fun Holding.spendable(owner: String): BigInteger {
    val token = mint ?: return (amount - RESERVE).max(BigInteger.ZERO)
    val account = Address.tokenAccount(owner, token, program)
    return accounts.firstOrNull { it.address == account }?.amount ?: BigInteger.ZERO
}

internal suspend fun Swaps.deliver(plan: SwapPlan, privateKey: ByteArray, onSigned: (String) -> Unit): SendStage = try {
    when (val result = send(plan, privateKey, onSigned)) {
        SendResult.Confirmed -> SendStage.Sent
        SendResult.Expired -> SendStage.NotSent("The price moved or the network was busy. Nothing left your wallet.")
        is SendResult.Unknown -> SendStage.Unclear
        is SendResult.Rejected -> SendStage.NotSent(if (result.feePaid) "${result.reason} Only the network fee was taken." else "${result.reason} Nothing left your wallet.")
    }
} catch (_: IOException) {
    SendStage.NotSent("Can’t reach Solana right now. Nothing left your wallet.")
}

internal fun explain(failure: IOException) =
    if ((failure as? HttpFailure)?.status == 429) "Too many price checks. Wait a few seconds." else "Can’t reach Jupiter or Solana right now. Try again in a moment."

internal fun explain(refusal: SwapRefusal): String = when (refusal) {
    SwapRefusal.NoRoute -> "Jupiter found no way to swap this. Try another amount or token."
    SwapRefusal.TooComplex -> "This route doesn’t fit in one transaction. Try a smaller amount."
    SwapRefusal.PriceMoved -> "The price moved while Spectra was checking. Try again."
    SwapRefusal.NeedsSol -> "You need a little more SOL for the fees."
    is SwapRefusal.Rejected -> "Solana would reject this: ${refusal.reason}"
    is SwapRefusal.DoesMore -> "Spectra stopped this swap. " + when (refusal.detail) {
        "OtherToken" -> "It would also take another token from your wallet."
        "SpendingApproval" -> "It would let someone else spend your tokens."
        "AccountGivenAway", "WalletTakenOver" -> "It would give control of your wallet to someone else."
        "BringsLess" -> "You would get less than promised."
        "TakesMore", "CostsMore" -> "It would take more than you entered."
        else -> "It contains something that isn’t a swap."
    }
}
