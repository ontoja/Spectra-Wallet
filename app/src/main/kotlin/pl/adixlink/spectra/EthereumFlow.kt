package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.EthereumFees
import pl.adixlink.spectra.core.EthereumOutcome
import pl.adixlink.spectra.core.EthereumPlan
import pl.adixlink.spectra.core.EthereumRefusal
import pl.adixlink.spectra.core.EthereumRefused
import pl.adixlink.spectra.core.EthereumTarget
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import java.io.IOException
import java.math.BigInteger

enum class EthereumPace(val label: String, val note: String) {
    Slow("Slow", "Within a few minutes"),
    Normal("Normal", "Within a minute"),
    Fast("Fast", "In the next block or two"),
}

fun EthereumFees.tip(pace: EthereumPace): BigInteger = when (pace) {
    EthereumPace.Slow -> slow
    EthereumPace.Normal -> normal
    EthereumPace.Fast -> fast
}

fun eth(wei: BigInteger): String = "${Format.close(wei, Holding.ETH_DECIMALS)} ETH"

fun EthereumTarget.complaint(otherwise: String): String = when (this) {
    EthereumTarget.Mistyped -> "This Ethereum address has a typo. Copy it again from the start."
    EthereumTarget.Request -> "Spectra can’t read this kind of Ethereum code. Ask for a plain address on the Ethereum network."
    EthereumTarget.Invalid, is EthereumTarget.Valid -> otherwise
}

fun EthereumRefusal.explain(): String = when (this) {
    EthereumRefusal.OwnAddress -> "This is your own address."
    EthereumRefusal.NobodyHasTheKey -> "Nobody has the key to this address, so the money would be lost. Check the address."
    is EthereumRefusal.CoinContract -> "This is the $name contract, not a wallet. Coins sent here would be lost."
    EthereumRefusal.NotEnough -> "You don’t have enough for this amount."
    is EthereumRefusal.NeedsEth -> "You need ${eth(missing)} more to pay the network fee."
    EthereumRefusal.FeeTooHigh -> "The network fee looks too high right now. Try again later."
    EthereumRefusal.Waiting -> "Another transaction from this wallet is still waiting on Ethereum. Try again when it’s done."
    is EthereumRefusal.TooMuch -> "Lido takes up to ${eth(most).removeSuffix(" ETH")} stETH in one request. Unstake the rest separately."
    EthereumRefusal.TooSmall -> "That’s too little. Try a larger amount."
    EthereumRefusal.Closed -> "Lido isn’t taking this right now. Try again later."
    EthereumRefusal.Unexpected -> "Spectra stopped this. The simulation showed something other than what you asked for."
    is EthereumRefusal.Rejected -> "Ethereum would reject this: $reason"
}

suspend fun EthereumClient.carryOut(plan: EthereumPlan, privateKey: ByteArray, signed: (String) -> Unit): SendStage {
    val send = try {
        val (hash, send) = submit(plan, privateKey)
        signed(hash)
        send
    } catch (refused: EthereumRefused) {
        return SendStage.NotSent("${refused.refusal.explain()} Nothing left your wallet.")
    } catch (_: IOException) {
        return SendStage.NotSent("Can’t reach Ethereum right now. Nothing left your wallet.")
    }
    return when (val outcome = send()) {
        EthereumOutcome.Confirmed -> SendStage.Sent
        EthereumOutcome.Waiting -> SendStage.Unclear
        is EthereumOutcome.Failed -> SendStage.NotSent(if (outcome.feePaid) "${outcome.reason} Only the network fee was taken." else "${outcome.reason} Nothing left your wallet.")
    }
}

class EthereumFlow(private val client: EthereumClient, val from: String, val holding: Holding, private val ether: () -> BigInteger?, private val scope: CoroutineScope, book: NickBook? = null) {
    private var fees by mutableStateOf<EthereumFees?>(null)
    val asset: EthereumAsset = EthereumAsset.of(holding.mint)

    var pace by mutableStateOf(EthereumPace.Normal)
        private set
    var to by mutableStateOf("")
        private set
    val input = AmountInput(holding.decimals, { holding.price }) { available }
    var problem by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var plan by mutableStateOf<EthereumPlan?>(null)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    var hash by mutableStateOf<String?>(null)
        private set

    val name = NameLookup(book, Chain.Ethereum, scope) { (client.read(it) as? EthereumTarget.Valid)?.address }
    val target: EthereumTarget get() = client.read(name.found?.address ?: to)
    val recipient: String? get() = (target as? EthereumTarget.Valid)?.address
    val called: String? get() = name.found?.title ?: recipient?.let(Address::short)
    val amount: BigInteger get() = input.amount
    val loaded: Boolean get() = fees != null
    val broke: Boolean get() = asset != EthereumAsset.Eth && ether()?.signum() == 0

    val available: BigInteger
        get() {
            if (asset != EthereumAsset.Eth) return holding.amount
            val now = fees ?: return holding.amount
            return (holding.amount - now.most(now.tip(pace)) * BigInteger.valueOf(EthereumClient.PLAIN)).max(BigInteger.ZERO)
        }

    init {
        scope.launch {
            try {
                fees = client.fees()
                if (input.max) input.useMax()
            } catch (_: IOException) {
                problem = OFFLINE
            }
        }
    }

    fun read(text: String): String = (client.read(text) as? EthereumTarget.Valid)?.address ?: text

    fun fee(level: EthereumPace): BigInteger? = fees?.let { (it.base + it.tip(level)) * BigInteger.valueOf(plan?.used ?: if (asset == EthereumAsset.Eth) EthereumClient.PLAIN else TOKEN_GAS) }

    fun address(text: String, before: NameLookup? = null) {
        to = text.filterNot { it.isWhitespace() }.take(200)
        problem = null
        name.type(to, before)
    }

    fun judge(ready: () -> Unit) {
        val found = recipient
        problem = if (found == null) target.complaint("This isn’t an Ethereum address.").takeIf { to.isNotEmpty() && name.step == null } else client.judge(from, found)?.explain()
        if (problem == null && found != null) ready()
    }

    fun press(key: Char) {
        input.press(key)
        problem = null
    }

    fun erase() {
        input.erase()
        problem = null
    }

    fun useMax() {
        input.useMax()
        problem = null
    }

    fun share(part: Float) {
        input.share(part)
        problem = null
    }

    fun toggle() = input.toggle()

    fun choose(level: EthereumPace, refused: () -> Unit = {}) {
        if (checking || stage != null) return
        pace = level
        if (input.max) input.useMax()
        if (plan != null) check({}, refused)
    }

    fun check(ready: () -> Unit, refused: () -> Unit = {}): Boolean {
        val target = recipient ?: return false
        val wanted = amount
        if (checking || wanted.signum() <= 0) return false
        checking = true
        problem = null
        val level = pace
        val everything = input.max
        scope.launch {
            try {
                val now = client.fees().also { fees = it }
                val made = client.send(from, target, asset, wanted, everything, now, now.tip(level))
                if (recipient != target || !input.still(wanted, everything)) return@launch
                plan = made
                if (everything) input.set(made.amount)
                ready()
            } catch (refusal: EthereumRefused) {
                problem = refusal.refusal.explain()
                refused()
            } catch (_: IOException) {
                problem = OFFLINE
                refused()
            } finally {
                checking = false
            }
        }
        return true
    }

    fun start(): Boolean {
        if (plan == null || stage != null || checking) return false
        if (plan?.recipient != recipient) return false
        stage = SendStage.Sending
        return true
    }

    suspend fun submit(privateKey: ByteArray) {
        val ready = plan ?: return
        stage = client.carryOut(ready, privateKey) { hash = it }
    }

    fun explorer(): String? = hash?.let(client::explorer)

    private companion object {
        const val OFFLINE = "Can’t reach Ethereum right now. Try again in a moment."
        const val TOKEN_GAS = 62_000L
    }
}
