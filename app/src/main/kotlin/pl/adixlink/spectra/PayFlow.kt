package pl.adixlink.spectra

import android.graphics.ImageDecoder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.CoinNetwork
import pl.adixlink.spectra.core.CoinTarget
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.EthereumFees
import pl.adixlink.spectra.core.EthereumPlan
import pl.adixlink.spectra.core.EthereumRefusal
import pl.adixlink.spectra.core.EthereumRefused
import pl.adixlink.spectra.core.FeeRate
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.LitecoinCoin
import pl.adixlink.spectra.core.LitecoinPlan
import pl.adixlink.spectra.core.LitecoinRefusal
import pl.adixlink.spectra.core.LitecoinRefused
import pl.adixlink.spectra.core.LitecoinTx
import pl.adixlink.spectra.core.PayCoin
import pl.adixlink.spectra.core.PayOption
import pl.adixlink.spectra.core.PayRefusal
import pl.adixlink.spectra.core.PayRefused
import pl.adixlink.spectra.core.PayRequest
import pl.adixlink.spectra.core.PayTransfer
import pl.adixlink.spectra.core.Payments
import pl.adixlink.spectra.core.PlanResult
import pl.adixlink.spectra.core.Prices
import pl.adixlink.spectra.core.Refusal
import pl.adixlink.spectra.core.Secret
import pl.adixlink.spectra.core.SendResult
import pl.adixlink.spectra.core.TransferPlan
import pl.adixlink.spectra.core.Transfers
import pl.adixlink.spectra.core.WalletReader

class PayTrouble(val text: String, val again: Boolean)

fun PayRefusal.explain(): String = when (this) {
    PayRefusal.NotAPayment -> "This link isn’t a payment."
    PayRefusal.UnknownPage -> "Spectra does not know this payment page."
    is PayRefusal.OtherNetwork -> if (test) "This is a test payment. Open it in Spectra Test." else "This is a real payment. Open it in Spectra."
    PayRefusal.NeedsUpdate -> "This payment needs a newer Spectra."
    PayRefusal.NotFound -> "This payment doesn’t exist. Ask the store for a new one."
    PayRefusal.AlreadyPaid -> "This payment is already paid."
    PayRefusal.Ended -> "This payment has ended. Ask the store for a new one."
    PayRefusal.NoCoin -> "This store doesn’t take a coin Spectra can send."
    PayRefusal.Suspicious -> "Spectra can’t trust this payment page’s answer. Nothing was paid."
}

sealed interface PayPlan {
    val amount: BigInteger
    val fee: BigInteger

    class Solana(val transfer: TransferPlan) : PayPlan {
        override val amount: BigInteger get() = transfer.amount
        override val fee: BigInteger get() = BigInteger.valueOf(transfer.fee)
    }

    class Coin(val network: CoinNetwork, val spend: LitecoinPlan) : PayPlan {
        override val amount: BigInteger get() = BigInteger.valueOf(spend.amount)
        override val fee: BigInteger get() = BigInteger.valueOf(spend.fee)
    }

    class Ether(val send: EthereumPlan) : PayPlan {
        override val amount: BigInteger get() = send.amount
        override val fee: BigInteger get() = send.fee
    }
}

sealed interface Funds {
    data object Lost : Funds
    class Solana(val holdings: List<Holding>, val rate: FeeRate) : Funds
    class Coin(val coins: List<LitecoinCoin>, val rate: Long, val at: Long) : Funds {
        val ready: List<LitecoinCoin> = coins.filter { it.confirmed }.sortedByDescending { it.value }.take(LitecoinTx.MAX_INPUTS)
    }

    class Ether(val amount: BigInteger, val fees: EthereumFees) : Funds
}

class PaySources(val networks: Map<Chain, CoinNetwork>, val ethereum: EthereumClient, val ethereumAddress: String?)

class PayMemory(val coin: String?, val sent: (String) -> Boolean, val begin: (link: String, coin: PayCoin) -> Unit, val end: (link: String, coin: PayCoin, stage: SendStage) -> Unit)

class PayFlow(
    private val payments: Payments,
    private val transfers: Transfers,
    private val reader: WalletReader,
    private val prices: Prices,
    private val from: String,
    private val sources: PaySources,
    private val memory: PayMemory,
    link: String,
    val fromBrowser: Boolean,
    parent: CoroutineScope,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private var work: Job? = null
    private var loads = emptyMap<Chain, Deferred<Unit>>()
    private var funds by mutableStateOf<Map<Chain, Funds>>(emptyMap())
    private var worth by mutableStateOf<Map<String, Double>>(emptyMap())
    private var signature: String? = null

    var link = link
        private set
    var request by mutableStateOf<PayRequest?>(null)
        private set
    var coin by mutableStateOf<PayCoin?>(null)
        private set
    var plan by mutableStateOf<PayPlan?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var trouble by mutableStateOf<PayTrouble?>(null)
        private set
    var logo by mutableStateOf<ImageBitmap?>(null)
        private set
    var endsAt by mutableLongStateOf(Long.MAX_VALUE)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    var noticed by mutableStateOf(false)
        private set
    var settled by mutableStateOf(false)
        private set

    val store: String get() = request?.store ?: "the store"
    val nearby: Boolean get() = payments.nearby(link)
    val options: List<PayOption> get() = request?.options.orEmpty()
    val tiles: List<PayOption> get() = if (options.all { it.coin.chain in funds }) options.sortedBy { !enough(it) } else options
    val ready: Boolean get() = plan != null && !checking && stage == null && trouble == null

    init {
        load()
    }

    fun load() = attempt {
        request = null
        coin = null
        loads.values.forEach { it.cancel() }
        funds = emptyMap()
        val opened = payments.link(link)
        loads = mapOf(Chain.Solana to scope.async { fund(Chain.Solana) })
        val found = payments.open(opened)
        show(found)
        found.requireOpen()
        if (memory.sent(found.link.url)) {
            trouble = PayTrouble("You already sent this payment. The store will see it soon.", again = false)
            return@attempt
        }
        loads = loads + (found.options.map { it.coin } + listOfNotNull(found.transfer?.coin)).map { it.chain }.distinct().filter { it != Chain.Solana }.associateWith { scope.async { fund(it) } }
        describe(found)
        propose(found)
    }

    private suspend fun fund(chain: Chain) {
        val found = try {
            when (chain) {
                Chain.Solana -> coroutineScope {
                    val owned = async { reader.holdings(from) }
                    val fees = async { transfers.feeRate(from) }
                    Funds.Solana(owned.await(), fees.await())
                }
                Chain.Ethereum -> coroutineScope {
                    val address = sources.ethereumAddress ?: throw IOException("No address")
                    val owned = async { sources.ethereum.ether(address) }
                    val fees = async { sources.ethereum.fees() }
                    Funds.Ether(owned.await(), fees.await())
                }
                else -> coroutineScope {
                    val network = sources.networks[chain] ?: throw IOException("No network")
                    val owned = async { network.coins() }
                    val fees = async { network.fees() }
                    Funds.Coin(owned.await(), fees.await().fast, SystemClock.elapsedRealtime())
                }
            }
        } catch (_: IOException) {
            Funds.Lost
        }
        funds = funds + (chain to found)
    }

    fun pick(chosen: PayCoin) {
        val current = request ?: return
        if (chosen === coin && (plan != null || checking) || !current.canChoose) return
        attempt {
            coin = chosen
            prepare(payments.choose(current, chosen))
        }
    }

    fun close() = scope.cancel()

    fun usd(coin: PayCoin, amount: BigInteger): String? = worth[coin.id]?.let { Format.usd(BigDecimal(amount, coin.decimals).toDouble() * it) }

    fun usdFee(coin: PayCoin, fee: BigInteger): String? = if (coin.chain == Chain.Solana) null else usd(coin, fee)

    fun owned(coin: PayCoin): BigInteger = when (val now = funds[coin.chain]) {
        is Funds.Solana -> holding(coin)?.amount
        is Funds.Coin -> BigInteger.valueOf(now.ready.sumOf { it.value })
        is Funds.Ether -> now.amount
        else -> null
    } ?: BigInteger.ZERO

    fun enough(option: PayOption): Boolean = funds[option.coin.chain].let { it != null && it != Funds.Lost } && missing(option.coin, option.needed).signum() == 0

    fun shortage(option: PayOption): String? = when (val now = funds[option.coin.chain]) {
        null -> "Checking"
        Funds.Lost -> "Not available"
        else -> if (enough(option)) null else if (now is Funds.Coin && now.coins.sumOf { it.value } >= option.needed.toLong()) "Still confirming" else "Not enough"
    }

    fun end() {
        if (stage != null) return
        work?.cancel()
        checking = false
        trouble = PayTrouble(PayRefusal.Ended.explain(), again = false)
    }

    private fun attempt(step: suspend () -> Unit) {
        work?.cancel()
        trouble = null
        problem = null
        plan = null
        checking = true
        work = scope.launch {
            try {
                step()
            } catch (refused: PayRefused) {
                trouble = PayTrouble(refused.refusal.explain(), again = false)
            } catch (failure: IOException) {
                trouble = PayTrouble(
                    when {
                        (failure as? HttpFailure)?.status == 429 -> "The payment page is busy. Wait a moment and try again."
                        request == null -> "Can’t open this payment right now. Check your connection."
                        else -> "Can’t check this payment right now. Try again in a moment."
                    },
                    again = true,
                )
            }
            checking = false
        }
    }

    private fun show(found: PayRequest) {
        request = found
        link = found.link.url
        endsAt = SystemClock.elapsedRealtime() + found.millisLeft
    }

    private fun describe(found: PayRequest) {
        if (worth.isEmpty()) {
            scope.launch {
                try {
                    val infos = prices.tokens(payments.listings)
                    worth = worth + found.options.mapNotNull { option -> infos[option.coin.listing]?.price?.let { option.coin.id to it } }
                } catch (_: IOException) {
                }
            }
            found.options.map { it.coin }.filter { it.chain != Chain.Solana }.forEach { coin ->
                scope.launch {
                    try {
                        val price = when (coin.chain) {
                            Chain.Bitcoin -> prices.bitcoin().price
                            Chain.Litecoin -> prices.litecoin().price
                            else -> prices.ether().first
                        }
                        if (price != null) worth = worth + (coin.id to price)
                    } catch (_: IOException) {
                    }
                }
            }
        }
        if (logo == null) scope.launch {
            logo = try {
                payments.logo(found)?.let { bytes -> withContext(Dispatchers.Default) { picture(bytes) } }
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun picture(bytes: ByteArray): ImageBitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        val scale = LOGO_SIZE.toFloat() / maxOf(info.size.width, info.size.height, LOGO_SIZE)
        decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.asImageBitmap()

    private suspend fun propose(found: PayRequest) {
        if (!found.canChoose) {
            val chosen = found.transfer ?: throw PayRefused(PayRefusal.NoCoin)
            loads[chosen.coin.chain]?.await()
            prepare(found)
            return
        }
        if (found.options.isEmpty()) throw PayRefused(PayRefusal.NoCoin)
        for (option in found.options.sortedBy { it.coin.id != memory.coin }) {
            withTimeoutOrNull(PATIENCE) { loads[option.coin.chain]?.await() }
            if (enough(option) && prepare(payments.choose(found, option.coin))) return
        }
        if (coin != null) return
        loads.values.forEach { it.await() }
        val late = found.options.firstOrNull(::enough)
        if (late != null) {
            prepare(payments.choose(found, late.coin))
            return
        }
        if (found.options.all { funds[it.coin.chain] == Funds.Lost }) throw IOException("No balances")
        problem = if (found.options.any { shortage(it) == "Still confirming" }) "Your coins are still confirming. Try again in a few minutes." else "You don’t have enough of any coin this store takes."
    }

    private suspend fun prepare(chosen: PayRequest): Boolean {
        val transfer = chosen.requireOpen().transfer ?: throw PayRefused(PayRefusal.Suspicious)
        val chain = transfer.coin.chain
        plan = null
        show(chosen)
        coin = transfer.coin
        try {
            if (funds[chain].let { it == null || it == Funds.Lost || it is Funds.Coin && SystemClock.elapsedRealtime() - it.at > STALE }) fund(chain)
            val missing = missing(transfer.coin, transfer.amount)
            plan = when (val now = funds[chain]) {
                is Funds.Solana -> planSolana(transfer, now, missing)
                is Funds.Coin -> planCoin(transfer, now)
                is Funds.Ether -> planEther(transfer)
                else -> throw IOException("No balance")
            }
        } catch (failure: IOException) {
            if (!chosen.canChoose) throw failure
            problem = "Can’t reach ${chain.name} right now. Tap ${transfer.coin.symbol} to try again, or pay with another coin."
        }
        if (plan != null) problem = null
        return plan != null
    }

    private suspend fun planSolana(transfer: PayTransfer, now: Funds.Solana, missing: BigInteger): PayPlan? {
        val holding = holding(transfer.coin)
        val reference = transfer.reference ?: throw PayRefused(PayRefusal.Suspicious)
        if (holding == null || missing.signum() > 0) {
            problem = "You need ${tokens(missing, transfer.coin)} more."
            return null
        }
        when (val result = transfers.plan(from, transfer.to, holding, transfer.amount, now.holdings.first().amount.toLong(), now.rate, reference)) {
            is PlanResult.Refused -> problem = explain(result.refusal, transfer.coin)
            is PlanResult.Ready -> if (transfers.takesOnly(result.plan)) return PayPlan.Solana(result.plan) else problem = "The check showed a different amount than expected, so Spectra stopped. Try again."
        }
        return null
    }

    private fun planCoin(transfer: PayTransfer, now: Funds.Coin): PayPlan? {
        val network = sources.networks[transfer.coin.chain] ?: throw IOException("No network")
        val target = network.read(transfer.to) as? CoinTarget.Valid ?: throw PayRefused(PayRefusal.Suspicious)
        val amount = transfer.amount.toLong()
        val change = network.change
        if (network.owns(target.address)) {
            problem = OWN
            return null
        }
        try {
            val made = LitecoinTx.plan(now.coins, target.script, amount, now.rate, change, false, network.dust)
            if (!made.pays(target.script, amount, change)) throw IOException("Plan does not match")
            if (made.fee <= MAX_COIN_FEE) return PayPlan.Coin(network, made)
            problem = "The network fee looks too high right now. Pay with another coin."
        } catch (refused: LitecoinRefused) {
            problem = when (refused.refusal) {
                LitecoinRefusal.NotEnough -> "You don’t have enough ${network.symbol} for this and the network fee."
                LitecoinRefusal.TooSmall -> "This payment is too small for ${transfer.coin.name}. Pay with another coin."
                LitecoinRefusal.Pending -> "Part of your ${network.symbol} is still confirming. Wait ${network.patience}, or pay with another coin."
            }
        }
        return null
    }

    private suspend fun planEther(transfer: PayTransfer): PayPlan? {
        val address = sources.ethereumAddress ?: throw IOException("No address")
        try {
            val fees = sources.ethereum.fees()
            val made = sources.ethereum.send(address, transfer.to, EthereumAsset.Eth, transfer.amount, false, fees, fees.tip(EthereumPace.Fast))
            if (made.amount == transfer.amount && made.recipient == transfer.to) return PayPlan.Ether(made)
            throw PayRefused(PayRefusal.Suspicious)
        } catch (refused: EthereumRefused) {
            problem = when (refused.refusal) {
                EthereumRefusal.OwnAddress -> OWN
                EthereumRefusal.NotEnough, is EthereumRefusal.NeedsEth -> "You don’t have enough ETH for this and the network fee."
                else -> refused.refusal.explain()
            }
        }
        return null
    }

    private fun holding(coin: PayCoin) = (funds[Chain.Solana] as? Funds.Solana)?.holdings?.firstOrNull { it.mint == coin.mint && it.decimals == coin.decimals }

    private fun missing(coin: PayCoin, needed: BigInteger): BigInteger = when (val now = funds[coin.chain]) {
        is Funds.Solana -> {
            val fee = if (coin.mint == null) BigInteger.valueOf(now.rate.transferFee) else BigInteger.ZERO
            (needed + fee - (holding(coin)?.amount ?: BigInteger.ZERO)).max(BigInteger.ZERO)
        }
        is Funds.Coin -> {
            var total = 0L
            var fee = LitecoinTx.fee(1, listOf(SCRIPT), now.rate)
            now.ready.forEachIndexed { index, coin ->
                if (index == 0 || BigInteger.valueOf(total) < needed + BigInteger.valueOf(fee)) {
                    total += coin.value
                    fee = LitecoinTx.fee(index + 1, listOf(SCRIPT), now.rate)
                }
            }
            (needed + BigInteger.valueOf(fee) - BigInteger.valueOf(total)).max(BigInteger.ZERO)
        }
        is Funds.Ether -> (needed + now.fees.most(now.fees.tip(EthereumPace.Fast)) * BigInteger.valueOf(EthereumClient.PLAIN) - now.amount).max(BigInteger.ZERO)
        else -> needed
    }

    private fun tokens(amount: BigInteger, coin: PayCoin) = "${Format.amount(amount, coin.decimals)} ${coin.symbol}"

    fun start(): Boolean {
        if (!ready || SystemClock.elapsedRealtime() >= endsAt) return false
        stage = SendStage.Sending
        return true
    }

    fun key(secret: Secret, test: Boolean): ByteArray = when (coin?.chain) {
        Chain.Bitcoin -> secret.bitcoinKey(test)
        Chain.Litecoin -> secret.litecoinKey(test)
        Chain.Ethereum -> secret.ethereumKey()
        else -> secret.privateKey()
    }

    suspend fun submit(privateKey: ByteArray) {
        val approved = plan ?: return
        val asked = request ?: return
        val now = try {
            payments.open(asked.link)
        } catch (refused: PayRefused) {
            stage = SendStage.NotSent(refused.refusal.explain())
            return
        } catch (_: IOException) {
            stage = SendStage.NotSent("Can’t reach the payment page right now. Nothing left your wallet.")
            return
        }
        val used = coin ?: return
        val going = now.canPay && now.transfer == asked.transfer
        if (going) memory.begin(asked.link.url, used)
        stage = when {
            !now.canPay -> SendStage.NotSent((if (now.paid) PayRefusal.AlreadyPaid else PayRefusal.Ended).explain())
            now.transfer != asked.transfer -> SendStage.NotSent("The store changed this payment, so Spectra stopped. Nothing left your wallet.")
            else -> when (approved) {
                is PayPlan.Solana -> send(approved.transfer, privateKey)
                is PayPlan.Coin -> approved.network.carryOut(approved.spend, privateKey) { signature = it }
                is PayPlan.Ether -> sources.ethereum.carryOut(approved.send, privateKey) { signature = it }
            }
        }
        if (going) stage?.let { memory.end(asked.link.url, used, it) }
    }

    private suspend fun send(approved: TransferPlan, privateKey: ByteArray): SendStage = try {
        when (val result = transfers.send(approved, privateKey)) {
            SendResult.Confirmed -> SendStage.Sent
            SendResult.Expired -> SendStage.NotSent("Solana didn’t pick it up in time. Nothing left your wallet.")
            is SendResult.Unknown -> SendStage.Unclear.also { signature = result.signature }
            is SendResult.Rejected -> rejected(result)
        }
    } catch (_: IOException) {
        SendStage.NotSent("Can’t reach Solana right now. Nothing left your wallet.")
    }

    fun explorer(): Pair<String, String>? {
        val hash = signature ?: return null
        return when (val used = plan) {
            is PayPlan.Coin -> used.network.site to used.network.explorer(hash)
            is PayPlan.Ether -> "Etherscan" to sources.ethereum.explorer(hash)
            else -> null
        }
    }

    suspend fun follow() {
        if (stage != SendStage.Sent && stage != SendStage.Unclear) return
        if (coin?.chain == Chain.Solana) followSolana() else scope.launch { watch() }.join()
    }

    private suspend fun watch() {
        val asked = request ?: return
        val end = SystemClock.elapsedRealtime() + WATCHED
        while (!settled && SystemClock.elapsedRealtime() < end) {
            delay(WATCH_PAUSE)
            val now = try {
                payments.open(asked.link)
            } catch (_: IOException) {
                continue
            } catch (_: PayRefused) {
                continue
            }
            if (!now.paid) continue
            noticed = true
            settled = now.settled
            if (stage == SendStage.Unclear) stage = SendStage.Sent
        }
    }

    private suspend fun followSolana() {
        if (stage != SendStage.Unclear) return
        val signature = signature ?: return
        val asked = request ?: return
        repeat(FOLLOWED) {
            delay(FOLLOW_PAUSE)
            val seen = try {
                transfers.look(signature)
            } catch (_: IOException) {
                null
            }
            val noticed = try {
                seen == null && payments.open(asked.link).let { it.paid && signature in it.signatures }
            } catch (_: IOException) {
                false
            } catch (_: PayRefused) {
                false
            }
            if (seen is SendResult.Rejected) stage = rejected(seen) else if (seen == SendResult.Confirmed || noticed) stage = SendStage.Sent else return@repeat
            return
        }
    }

    private fun rejected(result: SendResult.Rejected) =
        SendStage.NotSent(if (result.feePaid) "${result.reason} Only the network fee was taken." else "Solana rejected it: ${result.reason} Nothing left your wallet.")

    private fun explain(refusal: Refusal, coin: PayCoin): String = when (refusal) {
        Refusal.OwnAddress -> OWN
        Refusal.NotAWallet, Refusal.NobodyHasTheKey -> "The store’s address can’t take this payment."
        Refusal.TooManyAccounts -> "Your ${coin.symbol} is spread over too many accounts for one payment."
        is Refusal.TooSmall -> "The store’s wallet is new and can’t take less than ${sol(refusal.minimum)}. Pay with another coin."
        is Refusal.NeedsSol -> "You need ${sol(refusal.missing)} more to pay the network fee."
        is Refusal.LeavesTooLittle -> if (coin.mint == null) "Solana doesn’t let you keep less than ${sol(refusal.minimum)} after paying." else "Add a little SOL to pay the network fee."
        is Refusal.Rejected -> "Solana would reject this: ${refusal.reason}"
    }

    private fun sol(lamports: Long) = "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"

    private companion object {
        const val LOGO_SIZE = 256
        const val FOLLOWED = 80
        const val WATCH_PAUSE = 5_000L
        const val WATCHED = 90 * 60_000L
        const val PATIENCE = 6_000L
        const val STALE = 30_000L
        const val SCRIPT = 34
        const val OWN = "This store is paid to your own wallet. Use another one."
        const val FOLLOW_PAUSE = 4_000L
    }
}
