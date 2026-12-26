package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.EthereumFees
import pl.adixlink.spectra.core.EthereumPlan
import pl.adixlink.spectra.core.EthereumRefused
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.LidoStats
import pl.adixlink.spectra.core.WithdrawalRequest
import java.io.IOException
import java.math.BigInteger

class EtherStakeFlow(private val client: EthereumClient, private val stats: LidoStats?, private val owner: String, parent: CoroutineScope, private val current: (EthereumAsset) -> BigInteger?) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private var fees by mutableStateOf<EthereumFees?>(null)
    private var statsAt = 0L

    var leaving by mutableStateOf(false)
        private set
    var input by mutableStateOf(entry())
        private set
    var requests by mutableStateOf<List<WithdrawalRequest>?>(null)
        private set
    var waits by mutableStateOf<Map<BigInteger, Long>>(emptyMap())
        private set
    var yearly by mutableStateOf<Double?>(null)
        private set
    var wait by mutableStateOf<Long?>(null)
        private set
    var offline by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf<BigInteger?>(null)
        private set
    var plan by mutableStateOf<EthereumPlan?>(null)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    var hash by mutableStateOf<String?>(null)
        private set

    val liquid: BigInteger? get() = current(EthereumAsset.Steth)?.let { if (it < DUST) BigInteger.ZERO else it }
    val free: BigInteger? get() = current(EthereumAsset.Eth)
    val amount: BigInteger get() = input.amount
    val ready: Boolean get() = fees != null && liquid != null

    val available: BigInteger get() = available(leaving)

    fun available(leaving: Boolean): BigInteger {
        if (leaving) return (liquid ?: BigInteger.ZERO).min(EthereumClient.MOST_EXIT)
        val now = fees ?: return BigInteger.ZERO
        return ((free ?: BigInteger.ZERO) - now.most(now.normal) * BigInteger.valueOf(EthereumClient.STAKE_GAS + EthereumClient.EXIT_GAS)).max(BigInteger.ZERO)
    }

    private fun entry() = AmountInput(Holding.ETH_DECIMALS, { null }) { available }

    fun open(exit: Boolean): Boolean {
        if (stage == SendStage.Sending) return false
        if (exit != leaving) input = entry()
        leaving = exit
        problem = null
        return true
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

    fun set(wei: BigInteger) {
        input.set(wei)
        problem = null
    }

    suspend fun keepFresh() {
        while (true) {
            load()
            delay(if (offline) RETRY else REFRESH)
        }
    }

    suspend fun visit() {
        while (true) {
            load()
            delay(if (offline) RETRY else VISIT)
        }
    }

    private suspend fun load() {
        try {
            fees = client.fees()
            requests = client.requests(owner)
            offline = false
        } catch (_: IOException) {
            offline = true
        }
        val source = stats ?: return
        if (System.currentTimeMillis() - statsAt < STATS_AGE) return
        try {
            yearly = source.yearly() ?: yearly
            wait = source.wait() ?: wait
            val open = requests.orEmpty().filter { !it.ready }.map { it.id }
            if (open.isNotEmpty()) waits = source.waits(open)
            statsAt = System.currentTimeMillis()
        } catch (_: IOException) {
        }
    }

    fun check(ready: () -> Unit) {
        val exit = leaving
        val wanted = if (input.max && exit) available else amount
        if (wanted.signum() <= 0 || wanted > available) return
        prepare(NEW, ready) { now -> if (exit) client.unstake(owner, wanted, now, now.normal) else client.stake(owner, wanted, now, now.normal) }
    }

    fun withdraw(request: WithdrawalRequest, ready: () -> Unit) {
        if (request.ready) prepare(request.id, ready) { now -> client.withdraw(owner, request, now, now.normal) }
    }

    private fun prepare(mark: BigInteger, ready: () -> Unit, work: suspend (EthereumFees) -> EthereumPlan) {
        if (checking != null || stage == SendStage.Sending) return
        checking = mark
        problem = null
        scope.launch {
            try {
                plan = work(client.fees().also { fees = it })
                stage = null
                hash = null
                ready()
            } catch (_: IOException) {
                problem = "Can’t reach Ethereum right now. Try again in a moment."
            } catch (refused: EthereumRefused) {
                problem = refused.refusal.explain()
            } finally {
                checking = null
            }
        }
    }

    fun start(): Boolean {
        if (plan == null || stage != null || checking != null) return false
        stage = SendStage.Sending
        return true
    }

    suspend fun submit(privateKey: ByteArray) {
        val ready = plan ?: return
        stage = client.carryOut(ready, privateKey) { hash = it }
    }

    suspend fun settle() {
        statsAt = 0
        load()
    }

    fun finish() {
        if (stage == SendStage.Sending) return
        if (stage == SendStage.Sent) input = entry()
        plan = null
        stage = null
        hash = null
    }

    fun explorer(): String? = hash?.let(client::explorer)

    fun close() = scope.cancel()

    companion object {
        val NEW: BigInteger = BigInteger.ONE.negate()
        private val DUST: BigInteger = BigInteger.TEN.pow(6)
        private const val REFRESH = 30_000L
        private const val RETRY = 8_000L
        private const val VISIT = 300_000L
        private const val STATS_AGE = 300_000L
    }
}
