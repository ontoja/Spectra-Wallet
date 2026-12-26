package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import pl.adixlink.spectra.ui.Glassy
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.FeeRate
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.PlanResult
import pl.adixlink.spectra.core.Refusal
import pl.adixlink.spectra.core.SendResult
import pl.adixlink.spectra.core.Speed
import pl.adixlink.spectra.core.TransferPlan
import pl.adixlink.spectra.core.Transfers
import java.io.IOException
import java.math.BigInteger

sealed interface SendStage {
    data object Sending : SendStage
    data object Sent : SendStage
    class NotSent(val reason: String) : SendStage
    data object Unclear : SendStage
}

class SendFlow(private val transfers: Transfers, val from: String, val holding: Holding, private val lamports: Long, private val scope: CoroutineScope, speed: Speed = Speed.Normal, push: Boolean = false, book: NickBook? = null) {
    private var rates by mutableStateOf<Map<Speed, FeeRate>?>(null)
    private var tips by mutableStateOf<Map<Boolean, Long>>(emptyMap())
    private var judged: String? = null

    val pushes: Boolean = transfers.pushes
    var speed by mutableStateOf(speed)
        private set
    var push by mutableStateOf(push && transfers.pushes)
        private set

    var to by mutableStateOf("")
        private set
    val input = AmountInput(holding.decimals, { holding.price }) { available }
    var problem by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var plan by mutableStateOf<TransferPlan?>(null)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    var signature by mutableStateOf<String?>(null)
        private set

    val name = NameLookup(book, Chain.Solana, scope, Address::read)
    val recipient: String? get() = name.found?.address ?: Address.read(to)
    val called: String? get() = name.found?.title ?: recipient?.let(Address::short)
    val amount: BigInteger get() = input.amount
    val tip: Long? get() = if (push) tips[speed == Speed.Turbo] else 0
    val available: BigInteger
        get() = if (holding.mint != null) holding.amount else (holding.amount - BigInteger.valueOf((fee(speed) ?: FeeRate.SIGNATURE_FEE) + (tip ?: 0))).max(BigInteger.ZERO)

    init {
        scope.launch {
            try {
                rates = transfers.feeRates(from)
                if (input.max) input.useMax()
            } catch (_: IOException) {
            }
        }
        learnTip()
    }

    fun fee(level: Speed): Long? = rates?.get(level)?.let { if (holding.mint == null) it.transferFee(push) else it.fee(FeeRate.TOKEN_ESTIMATE) }

    fun tune(next: Speed, pushing: Boolean) {
        speed = next
        push = pushing && pushes
        problem = null
        if (input.max) input.useMax()
        learnTip()
    }

    private fun learnTip() {
        val urgent = speed == Speed.Turbo
        if (!push || urgent in tips) return
        scope.launch {
            try {
                tips = tips + (urgent to transfers.tip(speed))
                if (input.max) input.useMax()
            } catch (_: IOException) {
            }
        }
    }

    fun address(text: String, before: NameLookup? = null) {
        to = text.filterNot { it.isWhitespace() }.take(200)
        problem = null
        name.type(to, before)
    }

    fun judge(ready: () -> Unit) {
        val target = recipient ?: return
        if (checking) return
        if (judged == target) return ready()
        checking = true
        problem = null
        scope.launch {
            try {
                val refusal = transfers.judge(from, target)
                if (refusal == null) {
                    judged = target
                    ready()
                } else problem = explain(refusal)
            } catch (_: IOException) {
                problem = "Can’t reach Solana right now. Try again in a moment."
            } finally {
                checking = false
            }
        }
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

    fun check(ready: () -> Unit, refused: () -> Unit = {}): Boolean {
        val target = recipient ?: return false
        val wanted = amount
        if (checking || wanted.signum() <= 0 || wanted > available) return false
        checking = true
        problem = null
        val level = speed
        val urgent = level == Speed.Turbo
        val pushing = push
        val everything = input.max
        scope.launch {
            try {
                val fees = (rates ?: transfers.feeRates(from).also { rates = it }).getValue(level)
                val extra = if (pushing) tips[urgent] ?: transfers.tip(level).also { tips = tips + (urgent to it) } else 0
                val result = transfers.plan(from, target, holding, wanted, lamports, fees, tip = extra)
                if (recipient != target || !input.still(wanted, everything)) return@launch
                when (result) {
                    is PlanResult.Ready -> {
                        plan = result.plan
                        ready()
                    }
                    is PlanResult.Refused -> {
                        problem = explain(result.refusal)
                        refused()
                    }
                }
            } catch (_: IOException) {
                problem = "Can’t reach Solana right now. Try again in a moment."
                refused()
            } finally {
                checking = false
            }
        }
        return true
    }

    fun start(): Boolean {
        if (plan == null || stage != null || checking) return false
        if (plan?.to != recipient) return false
        stage = SendStage.Sending
        return true
    }

    suspend fun submit(privateKey: ByteArray) {
        val ready = plan ?: return
        stage = try {
            when (val result = transfers.send(ready, privateKey) { signature = it }) {
                SendResult.Confirmed -> SendStage.Sent
                SendResult.Expired -> SendStage.NotSent("Solana didn’t pick it up in time. Nothing left your wallet.")
                is SendResult.Unknown -> SendStage.Unclear
                is SendResult.Rejected -> SendStage.NotSent(if (result.feePaid) "${result.reason} Only the network fee was taken." else "Solana rejected it: ${result.reason} Nothing left your wallet.")
            }
        } catch (_: IOException) {
            SendStage.NotSent("Can’t reach Solana right now. Nothing left your wallet.")
        }
    }

    private fun explain(refusal: Refusal): String = when (refusal) {
        Refusal.OwnAddress -> "This is your own address."
        Refusal.NotAWallet -> "This address belongs to a token or an app, not to a wallet. Ask for a wallet address."
        Refusal.NobodyHasTheKey -> "Nobody has the key to this address, so the money would be lost. Check the address."
        Refusal.TooManyAccounts -> "This balance is spread over too many accounts. Send a smaller amount."
        is Refusal.TooSmall -> "This address is new. Send at least ${sol(refusal.minimum)} to open it."
        is Refusal.NeedsSol -> "You need ${sol(refusal.missing)} more to pay the network fee."
        is Refusal.LeavesTooLittle -> if (holding.mint == null) "Solana doesn’t let you keep less than ${sol(refusal.minimum)}. Send a bit less, or tap ${if (Glassy.on) "Max" else "100%"}." else "Add a little SOL to pay the network fee."
        is Refusal.Rejected -> "Solana would reject this: ${refusal.reason}"
    }

    private fun sol(lamports: Long) = "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"
}
