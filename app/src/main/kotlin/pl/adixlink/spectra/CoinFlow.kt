package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.CoinNetwork
import pl.adixlink.spectra.core.CoinTarget
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.LitecoinCoin
import pl.adixlink.spectra.core.LitecoinFees
import pl.adixlink.spectra.core.LitecoinPlan
import pl.adixlink.spectra.core.LitecoinRefusal
import pl.adixlink.spectra.core.LitecoinRefused
import pl.adixlink.spectra.core.LitecoinTx
import java.io.IOException
import java.math.BigInteger

enum class CoinPace(val label: String, val note: String) {
    Slow("Slow", "Within an hour"),
    Normal("Normal", "Within 30 minutes"),
    Fast("Fast", "In the next block"),
}

internal const val MAX_COIN_FEE = 1_000_000L

internal fun LitecoinPlan.pays(script: ByteArray, amount: Long?, own: ByteArray): Boolean {
    val pay = outputs.firstOrNull() ?: return false
    if (!pay.script.contentEquals(script) || amount != null && pay.value != amount || pay.value != this.amount) return false
    if (outputs.size > 2 || outputs.size == 2 && (!outputs[1].script.contentEquals(own) || outputs[1].value != change)) return false
    return spent == outputs.sumOf { it.value } + fee
}

suspend fun CoinNetwork.carryOut(plan: LitecoinPlan, privateKey: ByteArray, noted: (String) -> Unit): SendStage = try {
    val signed = withContext(Dispatchers.Default) { sign(plan, privateKey) }
    if (signed == null) {
        SendStage.NotSent("Spectra stopped this because the signed transaction didn’t match what you reviewed. Nothing left your wallet.")
    } else {
        noted(signed.txid)
        broadcast(signed)
        SendStage.Sent
    }
} catch (failure: HttpFailure) {
    if (failure.status in 400..499) SendStage.NotSent("The ${chain.name} network rejected it. Nothing left your wallet.") else SendStage.Unclear
} catch (_: IOException) {
    SendStage.Unclear
}

class CoinFlow(val network: CoinNetwork, val holding: Holding, private val scope: CoroutineScope, book: NickBook? = null) {
    private var fees by mutableStateOf<LitecoinFees?>(null)
    private var coins by mutableStateOf<List<LitecoinCoin>?>(null)
    private val own: ByteArray = network.change
    private val offline = "Can’t reach ${network.chain.name} right now. Try again in a moment."

    var pace by mutableStateOf(CoinPace.Normal)
        private set
    var to by mutableStateOf("")
        private set
    val input = AmountInput(holding.decimals, { holding.price }) { available }
    var problem by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var plan by mutableStateOf<LitecoinPlan?>(null)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    var txid by mutableStateOf<String?>(null)
        private set

    val name = NameLookup(book, network.chain, scope) { (network.read(it) as? CoinTarget.Valid)?.address }
    val target: CoinTarget get() = network.read(name.found?.address ?: to)
    val recipient: String? get() = (target as? CoinTarget.Valid)?.address
    val called: String? get() = name.found?.title ?: recipient?.let(Address::short)
    val amount: BigInteger get() = input.amount
    val loaded: Boolean get() = coins != null && fees != null
    val flat: Boolean get() = fees?.let { it.slow == it.fast } == true
    val waiting: Long get() = coins.orEmpty().filter { !it.confirmed }.sumOf { it.value }

    val available: BigInteger
        get() {
            val ready = coins.orEmpty().filter { it.confirmed }.sortedByDescending { it.value }.take(LitecoinTx.MAX_INPUTS)
            val rate = rate(pace) ?: return BigInteger.ZERO
            if (ready.isEmpty()) return BigInteger.ZERO
            val size = (target as? CoinTarget.Valid)?.script?.size ?: own.size
            return BigInteger.valueOf((ready.sumOf { it.value } - LitecoinTx.fee(ready.size, listOf(size), rate)).coerceAtLeast(0))
        }

    init {
        load()
    }

    fun rate(level: CoinPace): Long? = fees?.let {
        when (level) {
            CoinPace.Slow -> it.slow
            CoinPace.Normal -> it.normal
            CoinPace.Fast -> it.fast
        }
    }

    fun fee(level: CoinPace): Long? {
        val rate = rate(level) ?: return null
        val inputs = plan?.inputs?.size ?: 1
        val outputs = plan?.outputs?.map { it.script.size } ?: listOf(own.size, own.size)
        return LitecoinTx.fee(inputs, outputs, rate)
    }

    private fun load() {
        scope.launch {
            try {
                coroutineScope {
                    val rates = async { network.fees() }
                    val found = async { network.coins() }
                    fees = rates.await()
                    coins = found.await()
                }
                if (input.max) input.useMax()
            } catch (_: IOException) {
                problem = offline
            }
        }
    }

    fun address(text: String, before: NameLookup? = null) {
        to = text.filterNot { it.isWhitespace() }.take(200)
        problem = null
        name.type(to, before)
    }

    fun judge(ready: () -> Unit) {
        problem = when (val found = target) {
            is CoinTarget.Valid -> if (network.owns(found.address)) "This is your own address." else null
            is CoinTarget.Wrong -> if (to.isEmpty() || name.step != null) null else found.complaint
        }
        if (problem == null && recipient != null) ready()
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

    fun choose(level: CoinPace, refused: () -> Unit = {}) {
        if (checking || stage != null) return
        pace = level
        if (input.max) input.useMax()
        if (plan != null) check({}, refused)
    }

    fun check(ready: () -> Unit, refused: () -> Unit = {}): Boolean {
        val script = (target as? CoinTarget.Valid)?.script ?: return false
        val wanted = amount
        if (checking || wanted.signum() <= 0 || wanted.bitLength() > 62) return false
        checking = true
        problem = null
        val level = pace
        val everything = input.max
        scope.launch {
            try {
                val rates = fees ?: network.fees().also { fees = it }
                val found = network.coins().also { coins = it }
                val rate = rate(level) ?: rates.normal
                val made = LitecoinTx.plan(found, script, wanted.toLong(), rate, own, everything, network.dust)
                if (!made.pays(script, if (everything) null else wanted.toLong(), own)) throw IOException("Plan does not match")
                if ((target as? CoinTarget.Valid)?.script?.contentEquals(script) != true || !input.still(wanted, everything)) return@launch
                if (made.fee > MAX_COIN_FEE) {
                    problem = "The network fee looks too high right now. Try again later."
                    refused()
                } else {
                    plan = made
                    if (everything) input.set(BigInteger.valueOf(made.amount))
                    ready()
                }
            } catch (refusal: LitecoinRefused) {
                problem = explain(refusal.refusal)
                refused()
            } catch (_: IOException) {
                problem = offline
                refused()
            } finally {
                checking = false
            }
        }
        return true
    }

    fun start(): Boolean {
        if (plan == null || stage != null || checking) return false
        if ((target as? CoinTarget.Valid)?.script?.contentEquals(plan?.outputs?.first()?.script) != true) return false
        stage = SendStage.Sending
        return true
    }

    suspend fun submit(privateKey: ByteArray) {
        val ready = plan ?: return
        stage = network.carryOut(ready, privateKey) { txid = it }
    }

    fun explorer(): String? = txid?.let(network::explorer)

    private fun explain(refusal: LitecoinRefusal): String = when (refusal) {
        LitecoinRefusal.NotEnough -> "You don’t have enough ${network.symbol} for this amount and the network fee."
        LitecoinRefusal.TooSmall -> "${network.chain.name} doesn’t carry amounts this small. Send at least ${Format.exact(BigInteger.valueOf(network.dust), holding.decimals)} ${network.symbol}."
        LitecoinRefusal.Pending -> "Part of your ${network.symbol} is still confirming. Wait ${network.patience}, or send less."
    }
}
