package pl.adixlink.spectra

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solana.mobilewalletadapter.walletlib.authorization.AuthIssuerConfig
import com.solana.mobilewalletadapter.walletlib.authorization.AuthRepository
import com.solana.mobilewalletadapter.walletlib.authorization.AuthRepositoryImpl
import com.solana.mobilewalletadapter.walletlib.authorization.IdentityRecord
import java.io.IOException
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pl.adixlink.spectra.Wire.text
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.AttemptLimiter
import pl.adixlink.spectra.core.Base58
import pl.adixlink.spectra.core.BitcoinAccount
import pl.adixlink.spectra.core.BitcoinAddress
import pl.adixlink.spectra.core.BitcoinClient
import pl.adixlink.spectra.core.BitcoinEntry
import pl.adixlink.spectra.core.BitcoinKnown
import pl.adixlink.spectra.core.BitcoinNetwork
import pl.adixlink.spectra.core.BitcoinTarget
import pl.adixlink.spectra.core.BitcoinWallet
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.CoinTarget
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.EthereumHistory
import pl.adixlink.spectra.core.EthereumTarget
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.Jito
import pl.adixlink.spectra.core.Lend
import pl.adixlink.spectra.core.LidoStats
import pl.adixlink.spectra.core.LinkCode
import pl.adixlink.spectra.core.LinkScan
import pl.adixlink.spectra.core.LitecoinAddress
import pl.adixlink.spectra.core.LitecoinClient
import pl.adixlink.spectra.core.LitecoinNetwork
import pl.adixlink.spectra.core.LitecoinTarget
import pl.adixlink.spectra.core.LoginLink
import pl.adixlink.spectra.core.LoginRefused
import pl.adixlink.spectra.core.Logins
import pl.adixlink.spectra.core.Mnemonic
import pl.adixlink.spectra.core.Names
import pl.adixlink.spectra.core.PayRefusal
import pl.adixlink.spectra.core.PayRefused
import pl.adixlink.spectra.core.Payments
import pl.adixlink.spectra.core.Pool
import pl.adixlink.spectra.core.Prices
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.core.RiskLevel
import pl.adixlink.spectra.core.RiskReader
import pl.adixlink.spectra.core.Secret
import pl.adixlink.spectra.core.Sites
import pl.adixlink.spectra.core.SolanaRpc
import pl.adixlink.spectra.core.Speed
import pl.adixlink.spectra.core.StakeAccount
import pl.adixlink.spectra.core.StakeMove
import pl.adixlink.spectra.core.Stakes
import pl.adixlink.spectra.core.Swaps
import pl.adixlink.spectra.core.TokenInfo
import pl.adixlink.spectra.core.Transfers
import pl.adixlink.spectra.core.UrlHttp
import pl.adixlink.spectra.core.Validator
import pl.adixlink.spectra.core.Vault
import pl.adixlink.spectra.core.VaultChange
import pl.adixlink.spectra.core.WalletReader
import pl.adixlink.spectra.core.WithdrawalRequest
import pl.adixlink.spectra.ui.Festive
import pl.adixlink.spectra.ui.Glassy

enum class Guarded { ShowPhrase, ChangePin, DuressOn, DuressOff, Pay, Login }
enum class PinUse { New, Change, Duress }
enum class CashMenu { Add, Send }

sealed interface Screen {
    data object Welcome : Screen
    data object Intro : Screen
    data object Ready : Screen
    data object CameraNoise : Screen
    data object NewPhrase : Screen
    data object CheckPhrase : Screen
    data object Import : Screen
    data class ChoosePin(val use: PinUse) : Screen
    data object OfferFingerprint : Screen
    data object Unlock : Screen
    data object Wallet : Screen
    data class Asset(val id: String) : Screen
    data object Receive : Screen
    data class ReceiveOn(val chain: Chain) : Screen
    data object PickAsset : Screen
    data object Send : Screen
    data object SendAmount : Screen
    data object ReviewSend : Screen
    data object SendResult : Screen
    data object CoinSend : Screen
    data object CoinAmount : Screen
    data object CoinReview : Screen
    data object CoinResult : Screen
    data object SpeedUp : Screen
    data object SpeedUpResult : Screen
    data object EthereumSend : Screen
    data object EthereumAmount : Screen
    data object EthereumReview : Screen
    data object EthereumResult : Screen
    data object EtherStakeAmount : Screen
    data object EtherStakeReview : Screen
    data object EtherStakeResult : Screen
    data object Swap : Screen
    data class PickToken(val paying: Boolean) : Screen
    data class Token(val mint: String) : Screen
    data object ReviewSwap : Screen
    data object SwapResult : Screen
    data object Cash : Screen
    data object CashPick : Screen
    data object CashAmount : Screen
    data object CashResult : Screen
    data object CashEarn : Screen
    data object Scan : Screen
    data object Pay : Screen
    data object PayResult : Screen
    data object Login : Screen
    data object StakeAmount : Screen
    data object PickValidator : Screen
    data class Stake(val address: String) : Screen
    data object ReviewStake : Screen
    data object StakeResult : Screen
    data object Security : Screen
    data object Activity : Screen
    data object Search : Screen
    data object Apps : Screen
    data object Explore : Screen
    data object Browser : Screen
    data class ConfirmPin(val next: Guarded) : Screen
    data object ExtraWord : Screen
    data object ShowPhrase : Screen
    data class Nick(val first: Boolean) : Screen
    data object Computers : Screen
    data class OneComputer(val id: String) : Screen
    data object Pair : Screen
}

class Session(val secret: Secret, val address: String = secret.address(), val litecoin: String? = null, val ethereum: String? = null, val bitcoin: BitcoinAccount? = null) {
    fun on(chain: Chain): String? = when (chain) {
        Chain.Solana -> address
        Chain.Bitcoin -> bitcoin?.first
        Chain.Litecoin -> litecoin
        Chain.Ethereum -> ethereum
    }
}

private val SEND_SCREENS = setOf(Screen.PickAsset, Screen.Send, Screen.SendAmount, Screen.ReviewSend, Screen.Scan, Screen.CoinSend, Screen.CoinAmount, Screen.CoinReview, Screen.EthereumSend, Screen.EthereumAmount, Screen.EthereumReview)

class ConnectedApp(val name: String, val host: String?, val inBrowser: Boolean, internal val record: IdentityRecord?, internal val origin: String?)

internal fun solana(test: Boolean, http: Http): SolanaRpc {
    val open = if (test) "https://api.devnet.solana.com" else "https://api.mainnet-beta.solana.com"
    val server = BuildConfig.API
    return if (server.isEmpty()) SolanaRpc(open, http) else SolanaRpc("$server/solana/" + if (test) "devnet" else "mainnet", http, open)
}

val SLIPPAGES = listOf(50, 100, 300)

enum class LockAfter(val label: String, val millis: Long) {
    Now("Right away", 0),
    Minute("1 minute", 60_000),
    FiveMinutes("5 minutes", 300_000),
}

class AppModel @JvmOverloads constructor(
    application: Application,
    http: Http = UrlHttp(),
    val testNetwork: Boolean = BuildConfig.TEST_NETWORK,
    payHosts: Set<String> = BuildConfig.PAY_HOSTS.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
    historyServer: String = BuildConfig.API,
    nameServers: String = if (http is UrlHttp) BuildConfig.NAMES else "",
    private val relay: Relay? = if (http is UrlHttp) SocketRelay.of(BuildConfig.RELAY, BuildConfig.TEST_NETWORK) else null,
    private val grains: () -> GrainSource? = { if (application.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA)) CameraGrain(application) else null },
) : AndroidViewModel(application) {
    private class Waiting(val link: String, val at: Long, val fromBrowser: Boolean, val login: Boolean = false)

    private val deviceKey = KeystoreKey("spectra.pin")
    private val vault = Vault(FileStore(application, "vault"), deviceKey)
    private val limiter = AttemptLimiter(PreferenceAttempts(application), DeviceClock(application))
    private val fingerprint = Fingerprint(application)
    private val settings = application.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private var stack by mutableStateOf(listOf(firstScreen()))
    val screen: Screen get() = stack.last()
    val depth: Int get() = stack.size
    val canGoBack: Boolean get() = stack.size > 1 && !busy
    val atRoot: Boolean get() = stack.size == 1

    private val rpc = solana(testNetwork, http)
    private val prices = Prices(http)
    private val payments = Payments(http, testNetwork, payHosts)
    private val logins = Logins(http, testNetwork, payHosts)
    private val names = Names(http, testNetwork, Names.servers(nameServers, testNetwork)).takeIf { it.ready }
    private val transfers = Transfers(rpc, if (testNetwork) null else Jito(http))
    private val swaps = Swaps(rpc, http)
    private val lend = if (testNetwork) null else Lend(http)
    private val stakes = Stakes(rpc, if (testNetwork) null else Pool.JITO)
    private val risks = RiskReader(solana(test = false, http))
    private val litecoinClient = LitecoinClient(http, testNetwork)
    private val bitcoinClient = BitcoinClient(http, testNetwork)
    private val bitcoinKnown = mutableMapOf<String, BitcoinKnown>()
    private val ethereumClient = EthereumClient(http, testNetwork)
    private val ethereumHistory = if (historyServer.isEmpty()) null else EthereumHistory(http, "$historyServer/etherscan", testNetwork)
    private val lidoStats = if (testNetwork) null else LidoStats(http)
    val browser = BrowserModel(application, viewModelScope, http, testNetwork) { session }
    private var popularAt = 0L
    private var quietCoin: String? = null
    private val sentPayments = SentPayments(application)
    private val earlier = ArrayDeque<Pair<SwapFlow?, TokenLookup?>>()

    var session by mutableStateOf<Session?>(null)
        private set
    var feed by mutableStateOf<Feed?>(null)
        private set
    var sending by mutableStateOf<SendFlow?>(null)
        private set
    var coinSending by mutableStateOf<CoinFlow?>(null)
        private set
    var speeding by mutableStateOf<SpeedUpFlow?>(null)
        private set
    var freshBitcoin by mutableStateOf(settings.getBoolean("freshBitcoin", false))
        private set
    var ethereumSending by mutableStateOf<EthereumFlow?>(null)
        private set
    var etherEarning by mutableStateOf<EtherStakeFlow?>(null)
        private set
    var book by mutableStateOf<NickBook?>(null)
        private set
    var naming by mutableStateOf<NickFlow?>(null)
        private set
    val linkable: Boolean = relay != null
    val asking = Approvals(viewModelScope, http, testNetwork, inApp = true, ethereumClient, { asset -> feed?.ethereum?.firstOrNull { it.id == (asset.contract(testNetwork) ?: Holding.ETH) }?.price }) { session }
    var computers by mutableStateOf<Computers?>(null)
        private set
    private var pairCode: LinkCode? = null
    private var handed by mutableStateOf<Ask?>(null)
    val fromComputer: Boolean get() = handed != null
    val nameStopped: Boolean
        get() = when (screen) {
            Screen.Send -> sending?.name?.stopped != null
            Screen.CoinSend -> coinSending?.name?.stopped != null
            Screen.EthereumSend -> ethereumSending?.name?.stopped != null
            else -> false
        }
    var restored by mutableStateOf(false)
        private set
    var swapping by mutableStateOf<SwapFlow?>(null)
        private set
    var lookup by mutableStateOf<TokenLookup?>(null)
        private set
    var paying by mutableStateOf<PayFlow?>(null)
        private set
    var loggingIn by mutableStateOf<LoginFlow?>(null)
        private set
    var earning by mutableStateOf<StakeFlow?>(null)
        private set
    private var waiting by mutableStateOf<Waiting?>(null)
    val paymentWaiting: Boolean get() = waiting?.login == false
    val loginWaiting: Boolean get() = waiting?.login == true
    var unlockedAt by mutableLongStateOf(-JUST_UNLOCKED)
        private set
    var searchText by mutableStateOf("")
    var found by mutableStateOf<Pair<String, List<Holding>>>("" to emptyList())
        private set
    var searchOffline by mutableStateOf(false)
        private set
    var popular by mutableStateOf<List<Holding>>(emptyList())
        private set
    var apps by mutableStateOf<List<ConnectedApp>?>(null)
        private set
    var hidden by mutableStateOf(settings.getBoolean("hidden", false))
        private set
    var festive by mutableStateOf(settings.getBoolean("festive", false).also { Festive.on = it })
        private set
    var glassy by mutableStateOf(settings.getBoolean("glassy", true).also { Glassy.on = it })
        private set
    var candles by mutableStateOf(settings.getBoolean("candles", false))
        private set
    var speed by mutableStateOf(Speed.entries[settings.getInt("speed", 0).coerceIn(0, Speed.entries.lastIndex)])
        private set
    var pushing by mutableStateOf(!testNetwork && settings.getBoolean("push", false))
        private set
    var tuning by mutableStateOf(false)
        private set
    private var savedSlippage by mutableStateOf(settings.getInt("slippage", 0).takeIf { it in SLIPPAGES })
    val slippage: Int? get() = swapping?.asks.let { if (it != null) it.bps else savedSlippage }
    var cashing by mutableStateOf<CashFlow?>(null)
        private set
    var cashMenu by mutableStateOf<CashMenu?>(null)
        private set
    var swapTuning by mutableStateOf(false)
        private set
    var noising by mutableStateOf<NoiseFlow?>(null)
        private set
    private var noise by mutableStateOf<ByteArray?>(null)
    val noisy: Boolean get() = noise != null
    var draft by mutableStateOf<Secret?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var blockedUntil by mutableLongStateOf(SystemClock.elapsedRealtime() + limiter.waitMillis())
        private set
    var fingerprintOn by mutableStateOf(fingerprint.enabled)
        private set
    var lockAfter by mutableStateOf(LockAfter.entries[settings.getInt("lockAfter", 0)])
        private set

    val fingerprintAvailable: Boolean get() = fingerprint.available
    val keyLost: Boolean = vault.exists && !deviceKey.exists

    private var confirmedPin: String? = null
    private var newPassphrase: String? = null
    private var afterFingerprint: Screen = Screen.Wallet
    private var lockJob: Job? = null
    private var leftAt = 0L
    private var epoch = 0

    private fun firstScreen(): Screen = if (vault.exists && deviceKey.exists) Screen.Unlock else Screen.Welcome

    private fun go(next: Screen) {
        if (screen == next) return
        error = null
        stack = stack + next
    }

    private fun swap(next: Screen) {
        error = null
        stack = stack.dropLast(1) + next
    }

    private fun root(next: Screen) {
        error = null
        stack = if (next == Screen.Security) listOf(Screen.Wallet, next) else listOf(next)
    }

    fun back() {
        if (tuning) {
            tuning = false
            return
        }
        if (swapTuning) {
            swapTuning = false
            return
        }
        if (cashMenu != null) {
            cashMenu = null
            return
        }
        if (!canGoBack) return
        error = null
        if (screen is Screen.Token) earlier.removeLastOrNull()?.let { (flow, token) ->
            swapping = flow
            lookup = token
        }
        if (screen is Screen.ConfirmPin || screen is Screen.ChoosePin || screen == Screen.ExtraWord) forgetPins()
        if (screen == Screen.Pay || screen == Screen.PayResult) dropPayment()
        if (screen == Screen.Login) dropLogin()
        if (screen == Screen.SpeedUp || screen == Screen.SpeedUpResult) speeding = null
        if (screen == Screen.StakeResult) earning?.finish()
        if (screen == Screen.EtherStakeResult) etherEarning?.finish()
        if (screen == Screen.Browser) browser.close()
        stack = stack.dropLast(1)
        if (screen == Screen.Welcome) {
            dropDraft()
            dropNoise()
        }
    }

    fun clearError() {
        error = null
    }

    fun startNew() {
        restored = false
        dropNoise()
        val source = grains()
        if (source != null) {
            noising = NoiseFlow(source, getApplication<Application>().mainExecutor)
            return go(Screen.CameraNoise)
        }
        resizePhrase(12)
        go(Screen.NewPhrase)
    }

    fun finishNoise() {
        val flow = noising ?: return
        noise = flow.pool?.copyOf()
        flow.close()
        noising = null
        resizePhrase(12)
        swap(Screen.NewPhrase)
    }

    fun startImport() {
        restored = true
        go(Screen.Import)
    }

    fun openIntro() = go(Screen.Intro)

    fun openNick() {
        val names = book ?: return
        names.refresh()
        naming = NickFlow(names, viewModelScope)
        go(Screen.Nick(first = false))
    }

    fun nickDone() {
        val here = screen as? Screen.Nick ?: return
        if (here.first) root(Screen.Ready) else back()
    }

    fun takeNick() {
        val flow = naming ?: return
        flow.take { if (naming === flow) nickDone() }
    }

    fun dropNick() {
        val flow = naming ?: return
        flow.drop { if (naming === flow) nickDone() }
    }

    fun openWallet() {
        if (screen == Screen.Ready) root(Screen.Wallet)
    }

    fun resizePhrase(size: Int) {
        val passphrase = draft?.passphrase.orEmpty()
        dropDraft()
        draft = Secret(Mnemonic.newEntropy(size, noise), passphrase)
    }

    fun phraseWritten(passphrase: String) {
        draft = draft?.copy(passphrase = passphrase)
        go(Screen.CheckPhrase)
    }

    fun phraseChecked() = go(Screen.ChoosePin(PinUse.New))

    fun imported(entropy: ByteArray, passphrase: String) {
        dropDraft()
        draft = Secret(entropy, passphrase)
        go(Screen.ChoosePin(PinUse.New))
    }

    fun openComputers() = go(Screen.Computers)

    fun openComputer(computer: Computer) = go(Screen.OneComputer(computer.id))

    fun disconnect(computer: Computer) {
        computers?.disconnect(computer)
        if (screen == Screen.OneComputer(computer.id)) back()
    }

    fun pairAsked() {
        val code = pairCode ?: return
        computers?.pair(code)
    }

    fun pairDone() {
        pairCode = null
        stack = listOf(Screen.Wallet, Screen.Security, Screen.Computers)
    }

    private fun serve() {
        val desk = computers ?: return
        val ask = desk.asks.firstOrNull() ?: return
        if (handed != null || busy || asking.stage != Stage.Idle || screen in BUSY_SCREENS || screen is Screen.ChoosePin || screen is Screen.ConfirmPin || screen is Screen.Nick) return
        if (ask.kind !in OWN_ASKS) return desk.show(ask)
        if (ask.body["origin"] != null) return desk.answer(ask, Wire.error(Wire.INVALID_CODE, Wire.UNREADABLE))
        if (!atRoot && screen != Screen.Computers && screen !is Screen.OneComputer) return
        if (ask.kind != "pay" && feed?.assets == null) return
        if (!atRoot) root(Screen.Wallet)
        try {
            when (ask.kind) {
                "pay" -> handPayment(desk, ask)
                "send" -> handSend(desk, ask)
                "swap" -> handSwap(desk, ask)
                "cash" -> handCash(desk, ask)
                "stake" -> handStake(desk, ask)
                "release" -> handRelease(desk, ask)
            }
        } catch (refused: Refused) {
            desk.answer(ask, Wire.error(refused.code, refused.message))
        }
    }

    private fun refuse(reason: String, code: Int = Wire.INVALID_CODE): Nothing = throw Refused(code, reason)

    private fun units(ask: Ask): BigInteger? {
        val given = ask.body.text("amount")
        if (given == "max") return null
        return given?.takeIf { it.length <= 40 }?.toBigIntegerOrNull()?.takeIf { it.signum() > 0 } ?: refuse(Wire.UNREADABLE)
    }

    private fun owned(id: String?): Holding = id?.let { feed?.holding(it) }?.takeIf { it.amount.signum() > 0 } ?: refuse("You don’t have this coin.")

    private suspend fun <T : Any> loaded(ask: Ask, read: () -> T?): T? =
        snapshotFlow { (read() ?: Unit.takeIf { handed !== ask || atRoot }) }.filterNotNull().first().let { @Suppress("UNCHECKED_CAST") if (it === Unit) null else it as T }

    private fun handSwap(desk: Computers, ask: Ask) {
        if (testNetwork) refuse("Swaps only work on the real network.")
        val from = owned(ask.body.text("from")).takeIf { it.solana } ?: refuse("Only coins on Solana can be swapped.")
        val target = ask.body.text("to")?.takeIf { it != from.id && it != from.mint } ?: refuse(Wire.UNREADABLE)
        val amount = units(ask)
        val limit = ask.body.text("slippage")
        if (limit != null && limit != "auto" && limit.toIntOrNull() !in SLIPPAGES) refuse(Wire.UNREADABLE)
        handed = ask
        viewModelScope.launch {
            val known = if (target == Holding.SOL || target == Holding.SOL_MINT) feed?.holding(Holding.SOL) else feed?.holding(target)?.takeIf { it.solana && it.trusted }
            val found = if (known == null) TokenLookup(target).also { it.load(prices, risks) } else null
            if (handed !== ask) return@launch
            val coin = known ?: found?.coin
            val flow = coin?.let { swapFlow(from, it, found?.risk?.level, limit?.let { asked -> AskedSlippage(asked.toIntOrNull()) }) }
            if (flow == null || ask.over || !atRoot) {
                handed = null
                return@launch desk.answer(ask, if (flow == null) Wire.error(Wire.NOT_SENT_CODE, found?.problem ?: "Spectra couldn’t start this swap.") else Wire.error(Wire.REJECTED_CODE, Wire.REJECTED))
            }
            earlier.clear()
            if (amount == null) flow.useMax() else flow.type(Format.typed(amount, from.decimals))
            swapping = flow
            stack = listOf(Screen.Wallet, Screen.Swap)
            follow(desk, ask, { flow.stage }, { flow.signature }) { swapping === flow }
            alone(desk, ask, { swapping === flow }, { screen == Screen.ReviewSwap }, {
                flow.plan?.takeIf { flow.calm && it.quote.from.id == from.id && it.quote.to.id == coin.id && (amount == null || it.quote.amount == amount) }?.let { cost(it.quote.from, it.quote.amount, it.fee + it.tip + it.setupCost) }
            }, ::confirmSwap)
            reviewSwap()
        }
    }

    private fun handCash(desk: Computers, ask: Ask) {
        if (testNetwork) refuse("Cash only works on the real network.")
        if (!Glassy.on) refuse("Turn on the new look in Spectra’s settings to use Cash.")
        val move = ask.body.text("move")
        val amount = if (move == "sell" || move == "out") units(ask) else null
        when (move) {
            "sell" -> openSell(owned(ask.body.text("coin")).takeIf { it.solana && feed?.isCash(it.mint) == false } ?: refuse("Only coins on Solana can be turned into cash."))
            "start" -> if ((feed?.idle ?: BigInteger.ZERO) < CENT) refuse("You have no dollars waiting to earn.") else openCashFlow(CashMove.Start, null, Screen.CashEarn)
            "stop" -> if ((feed?.earning ?: BigInteger.ZERO) < CENT) refuse("None of your cash is earning.") else stopEarning()
            "out" -> if ((feed?.earning ?: BigInteger.ZERO) < CENT) refuse("None of your cash is earning.") else takeCashOut()
            else -> refuse(Wire.UNREADABLE)
        }
        val flow = cashing ?: refuse("Spectra couldn’t start this.", Wire.NOT_SENT_CODE)
        if (flow.chosen) if (amount == null) flow.input.useMax() else flow.input.set(amount)
        follow(desk, ask, { flow.stage }, { flow.signature }) { cashing === flow }
    }

    private fun handStake(desk: Computers, ask: Ask) {
        val amount = units(ask)
        val leaving = ask.body.text("way") == "leave"
        if (ask.body.text("chain") == "ethereum") {
            val flow = etherEarning ?: refuse("This wallet has no Ethereum.")
            if (flow.stage != SendStage.Sending) flow.finish()
            openEtherStake(leaving)
            if (screen != Screen.EtherStakeAmount) refuse("Spectra is still finishing the last one. Try again in a moment.", Wire.NOT_SENT_CODE)
            follow(desk, ask, { flow.stage }, { flow.hash }) { etherEarning === flow }
            viewModelScope.launch {
                loaded(ask) { true.takeIf { flow.ready } } ?: return@launch
                if (amount == null) flow.useMax() else flow.set(amount)
                reviewEtherStake()
            }
            return
        }
        val flow = earning ?: refuse("Spectra couldn’t start this.", Wire.NOT_SENT_CODE)
        val kind = if (ask.body.text("way") == "native") StakeKind.Native else StakeKind.Liquid
        if (leaving || kind == StakeKind.Liquid && !flow.liquid) refuse(Wire.UNREADABLE)
        if (flow.stage != SendStage.Sending) flow.finish()
        openStake(kind)
        if (screen != Screen.StakeAmount) refuse("Spectra is still finishing the last one. Try again in a moment.", Wire.NOT_SENT_CODE)
        follow(desk, ask, { flow.stage }, { null }) { earning === flow }
        viewModelScope.launch {
            loaded(ask) { true.takeIf { flow.ready } } ?: return@launch
            if (amount == null) flow.useMax() else flow.set(amount)
            reviewStake()
        }
    }

    private fun handRelease(desk: Computers, ask: Ask) {
        val id = ask.body.text("stake")?.takeIf { it.length in 1..90 } ?: refuse(Wire.UNREADABLE)
        if (ask.body.text("chain") == "ethereum") {
            val flow = etherEarning ?: refuse("This wallet has no Ethereum.")
            if (flow.stage != SendStage.Sending) flow.finish()
            go(Screen.Asset(Holding.ETH))
            follow(desk, ask, { flow.stage }, { flow.hash }) { etherEarning === flow }
            viewModelScope.launch {
                val request = loaded(ask) { flow.requests }?.firstOrNull { it.id.toString() == id && it.ready }
                if (request != null) withdrawEther(request) else gone(desk, ask)
            }
            return
        }
        val flow = earning ?: refuse("Spectra couldn’t start this.", Wire.NOT_SENT_CODE)
        if (flow.stage != SendStage.Sending) flow.finish()
        flow.forget()
        go(Screen.Stake(id))
        follow(desk, ask, { flow.stage }, { null }) { earning === flow }
        viewModelScope.launch {
            val account = loaded(ask) { flow.positions }?.firstOrNull { it.address == id }
            if (account != null) releaseStake(account) else gone(desk, ask)
        }
    }

    private fun gone(desk: Computers, ask: Ask) {
        if (handed !== ask) return
        desk.answer(ask, Wire.error(Wire.NOT_SENT_CODE, "Spectra can’t find this stake anymore."))
        root(Screen.Wallet)
    }

    private fun handPayment(desk: Computers, ask: Ask) {
        val link = try {
            payments.link(ask.body.text("link").orEmpty()).url
        } catch (refused: PayRefused) {
            return desk.answer(ask, Wire.error(Wire.INVALID_CODE, refused.refusal.explain()))
        }
        startPayment(link, fromBrowser = false)
        val flow = paying ?: return desk.answer(ask, Wire.error(Wire.NOT_SENT_CODE, "Spectra couldn’t open this payment."))
        follow(desk, ask, { (paying ?: flow).stage }, { null }) { paying != null }
        alone(desk, ask, { paying === flow }, { screen == Screen.Pay && flow.ready && feed?.assets != null }, {
            val coin = flow.coin
            val held = coin?.let { feed?.holding(it.mint ?: if (it.chain == Chain.Solana) Holding.SOL else it.symbol) }?.takeIf { it.chain == coin.chain && it.decimals == coin.decimals }
            flow.plan?.let { plan -> held?.let { cost(it, plan.amount, plan.fee) } }
        }) { pay(flow) }
    }

    private fun handSend(desk: Computers, ask: Ask) {
        val coin = owned(ask.body.text("coin"))
        val to = ask.body.text("to").orEmpty().take(200)
        val amount = units(ask)
        if (to.isBlank()) refuse(Wire.UNREADABLE)
        openSend(coin, to)
        val solana = sending
        val other = coinSending
        val ether = ethereumSending
        val input = solana?.input ?: other?.input ?: ether?.input ?: return desk.answer(ask, Wire.error(Wire.NOT_SENT_CODE, "Spectra couldn’t start this transfer."))
        val current = { solana != null && sending === solana || other != null && coinSending === other || ether != null && ethereumSending === ether }
        viewModelScope.launch {
            snapshotFlow { solana?.recipient ?: other?.recipient ?: ether?.recipient ?: "".takeUnless { current() } }.filterNotNull().first()
            if (!current()) return@launch
            if (screen == Screen.Send) continueSend() else if (screen == Screen.CoinSend) continueCoin() else if (screen == Screen.EthereumSend) continueEthereum()
            snapshotFlow { !current() || screen == Screen.SendAmount || screen == Screen.CoinAmount || screen == Screen.EthereumAmount }.first { it }
            if (!current()) return@launch
            snapshotFlow { !current() || (other?.loaded ?: true) && (ether?.loaded ?: true) }.first { it }
            if (!current()) return@launch
            if (amount == null) input.useMax() else input.set(amount)
            when (screen) {
                Screen.SendAmount -> reviewSend()
                Screen.CoinAmount -> reviewCoin()
                Screen.EthereumAmount -> reviewEthereum()
                else -> Unit
            }
        }
        follow(desk, ask, { solana?.stage ?: other?.stage ?: ether?.stage }, { solana?.signature ?: other?.txid ?: ether?.hash }, current)
        val target = to.filterNot { it.isWhitespace() }
        alone(desk, ask, current, { screen == Screen.ReviewSend || screen == Screen.CoinReview || screen == Screen.EthereumReview }, {
            val planned = solana?.plan?.amount ?: other?.plan?.amount?.toBigInteger() ?: ether?.plan?.amount
            val fee = solana?.plan?.let { (it.fee + it.tip + it.accountCost).toBigInteger() } ?: other?.plan?.fee?.toBigInteger() ?: ether?.plan?.fee
            if (planned == null || fee == null || amount != null && planned != amount || (solana?.to ?: other?.to ?: ether?.to) != target) null else cost(coin, planned, fee)
        }) {
            when (screen) {
                Screen.ReviewSend -> confirmSend()
                Screen.CoinReview -> confirmCoin()
                Screen.EthereumReview -> confirmEthereum()
                else -> Unit
            }
        }
    }

    private fun alone(desk: Computers, ask: Ask, current: () -> Boolean, ready: () -> Boolean, worth: () -> Double?, confirm: () -> Unit) {
        if (!desk.alone(ask)) return
        viewModelScope.launch {
            snapshotFlow { ready() || !current() || handed !== ask }.first { it }
            if (handed !== ask || !current() || !ready()) return@launch
            val usd = worth() ?: return@launch
            if (desk.spend(ask, usd)) confirm()
        }
    }

    private fun cost(coin: Holding, amount: BigInteger, fee: Long): Double? = cost(coin, amount, fee.toBigInteger())

    private fun cost(coin: Holding, amount: BigInteger, fee: BigInteger): Double? {
        val native = when (coin.chain) {
            Chain.Solana -> feed?.holding(Holding.SOL)
            Chain.Bitcoin -> feed?.bitcoin
            Chain.Litecoin -> feed?.litecoin
            Chain.Ethereum -> feed?.holding(Holding.ETH)
        }
        val price = coin.price?.takeIf { coin.trusted && it > 0 } ?: return null
        val paid = native?.price?.takeIf { it > 0 } ?: return null
        return amount.toBigDecimal(coin.decimals).toDouble() * price + fee.toBigDecimal(native.decimals).toDouble() * paid
    }

    private fun follow(desk: Computers, ask: Ask, stage: () -> SendStage?, hash: () -> String?, current: () -> Boolean) {
        handed = ask
        viewModelScope.launch {
            snapshotFlow { stage() != null || !current() || atRoot || screen == Screen.Unlock || ask.over }.first { it }
            if (ask.over && stage() == null && current() && screen != Screen.Unlock) {
                if (!atRoot) root(Screen.Wallet)
                if (handed === ask) handed = null
                return@launch
            }
            if (stage() != null) desk.claim(ask)
            val end = snapshotFlow { stage()?.takeIf { it != SendStage.Sending } to (stage() == null && (!current() || atRoot || screen == Screen.Unlock)) }.first { it.first != null || it.second }.first
            desk.answer(
                ask,
                when (end) {
                    SendStage.Sent, SendStage.Unclear -> buildJsonObject {
                        put("sent", end == SendStage.Sent)
                        hash()?.let { put("hash", it) }
                    }
                    is SendStage.NotSent -> Wire.error(Wire.NOT_SENT_CODE, end.reason)
                    else -> Wire.error(Wire.REJECTED_CODE, Wire.REJECTED)
                },
            )
            if (handed === ask) handed = null
        }
    }

    private fun deskData(): DeskData? = feed?.let { DeskData(it, earning, etherEarning, { other -> book?.title(other) }, testNetwork) }

    fun openTab(tab: Screen) {
        if (screen == tab && atRoot) return
        if (tab == Screen.Swap) {
            val sol = feed?.holding(Holding.SOL) ?: return
            if (swapping == null || swapping?.stage != null) swapping = swapFlow(sol, usdc()) ?: return
            earlier.clear()
            loadPopular()
        }
        if (tab == Screen.Explore) browser.refresh()
        root(tab)
    }

    fun openSettings() = go(Screen.Security)

    fun openSite(input: String) {
        val link = Sites.target(input) ?: return
        browser.open(link)
        if (screen == Screen.Browser) stack = stack.dropLast(1)
        go(Screen.Browser)
    }

    fun closeSite() = back()

    fun openApps() {
        go(Screen.Apps)
        loadApps()
    }

    private fun loadApps() {
        val address = session?.address ?: return
        viewModelScope.launch {
            val sites = browser.sites(address).map { ConnectedApp(Sites.host(it), Sites.host(it), true, null, it) }
            val phone = withContext(Dispatchers.IO) {
                authorizations { repository ->
                    repository.authorizedIdentities.filter { identity ->
                        repository.getAuthorizations(identity).any { record -> !record.isExpired && !record.isRevoked && record.authorizedAccounts.any { Base58.encode(it.publicKey) == address } }
                    }.map { identity ->
                        val shown = Dapp.of(identity.name, identity.uri, null, null)
                        ConnectedApp(shown.name, shown.host, false, identity, null)
                    }
                } ?: emptyList()
            }
            if (session?.address == address) apps = sites + phone
        }
    }

    fun disconnect(app: ConnectedApp) {
        val address = session?.address ?: return
        app.origin?.let { browser.forget(it, address) }
        val record = app.record ?: return loadApps()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { authorizations { it.revoke(record) } }
            loadApps()
        }
    }

    private fun <T> authorizations(work: (AuthRepository) -> T): T? {
        val repository = AuthRepositoryImpl(getApplication(), AuthIssuerConfig(ConnectModel.ISSUER))
        return try {
            repository.start()
            work(repository)
        } catch (_: RuntimeException) {
            null
        } finally {
            repository.stop()
        }
    }

    suspend fun search(query: String) {
        if (query.length < 2) return
        delay(300)
        while (true) {
            try {
                found = query to prices.search(query)
                searchOffline = false
                return
            } catch (_: IOException) {
                searchOffline = true
            }
            delay(4_000)
        }
    }

    fun openCoin(coin: Holding) {
        feed?.meet(coin)
        openAsset(coin.id)
    }

    fun openSearch() {
        searchText = ""
        found = "" to emptyList()
        searchOffline = false
        loadPopular()
        go(Screen.Search)
    }

    fun flipSwap() {
        val flow = swapping ?: return
        swapping = swapFlow(feed?.holding(flow.to.id) ?: flow.to, flow.from) ?: return
    }

    fun openAsset(id: String) = go(Screen.Asset(id))

    fun openReceive(chain: Chain? = null) = go(if (chain != null || session?.litecoin == null) Screen.ReceiveOn(chain ?: Chain.Solana) else Screen.Receive)

    fun address(chain: Chain): String? = if (chain == Chain.Bitcoin) feed?.bitcoinAddress(freshBitcoin) ?: session?.on(chain) else session?.on(chain)

    fun toggleFreshBitcoin() {
        freshBitcoin = !freshBitcoin
        settings.edit().putBoolean("freshBitcoin", freshBitcoin).apply()
    }

    fun toggleHidden() {
        hidden = !hidden
        settings.edit().putBoolean("hidden", hidden).apply()
    }

    fun toggleFestive() {
        festive = !festive
        Festive.on = festive
        settings.edit().putBoolean("festive", festive).apply()
    }

    fun chooseLook(glass: Boolean) {
        glassy = glass
        Glassy.on = glass
        settings.edit().putBoolean("glassy", glass).apply()
    }

    fun toggleCandles() {
        candles = !candles
        settings.edit().putBoolean("candles", candles).apply()
    }

    fun changeAsset() = go(Screen.PickAsset)

    val changingAsset: Boolean get() = screen == Screen.PickAsset && (Screen.SendAmount in stack || Screen.CoinAmount in stack || Screen.EthereumAmount in stack)

    fun openSend(chosen: Holding? = null, to: String = "") {
        if (chosen?.litecoin == true || chosen?.bitcoin == true) return openCoinSend(chosen.chain, to)
        if (chosen?.ethereum == true) return openEthereumSend(chosen, to)
        if (chosen == null && to.isEmpty()) feed?.assets.orEmpty().singleOrNull { it.amount.signum() > 0 }?.takeIf { !it.solana }?.let { return openSend(it) }
        val holdings = feed?.holdings?.filter { it.amount.signum() > 0 } ?: return
        if (chosen == null && to.isEmpty() && screen != Screen.PickAsset && (feed?.assets.orEmpty().count { it.amount.signum() > 0 }) > 1) return go(Screen.PickAsset)
        val holding = chosen ?: holdings.firstOrNull { it.mint == null } ?: holdings.firstOrNull() ?: return
        val from = session?.address ?: return
        val changing = screen == Screen.PickAsset && Screen.SendAmount in stack
        val address = if (changing) sending?.to.orEmpty() else to
        val before = if (changing) sending?.name else null
        coinSending = null
        ethereumSending = null
        sending = SendFlow(transfers, from, holding, holdings.firstOrNull { it.mint == null }?.amount?.toLong() ?: 0, viewModelScope, speed, pushing, book).also { it.address(address, before) }
        if (changing) return back()
        error = null
        stack = stack.takeWhile { it !in SEND_SCREENS } + Screen.Send
        continueSend()
    }

    private fun litecoinNetwork(): LitecoinNetwork? = session?.litecoin?.let { LitecoinNetwork(litecoinClient, it, testNetwork) }

    private fun bitcoinNetwork(): BitcoinNetwork? = feed?.bitcoinWallet?.let { BitcoinNetwork(bitcoinClient, it) { freshBitcoin } }

    private fun openCoinSend(chain: Chain, to: String = "") {
        val holding = (if (chain == Chain.Bitcoin) feed?.bitcoin else feed?.litecoin) ?: return
        val network = (if (chain == Chain.Bitcoin) bitcoinNetwork() else litecoinNetwork()) ?: return
        sending = null
        ethereumSending = null
        coinSending = CoinFlow(network, holding, viewModelScope, book).also { it.address(to) }
        error = null
        stack = stack.takeWhile { it !in SEND_SCREENS } + Screen.CoinSend
        if (to.isNotEmpty()) continueCoin()
    }

    fun continueCoin() {
        val flow = coinSending ?: return
        flow.judge { if (coinSending === flow && screen == Screen.CoinSend) go(Screen.CoinAmount) }
    }

    fun reviewCoin() {
        val flow = coinSending ?: return
        flow.check({ if (coinSending === flow && screen == Screen.CoinAmount) go(Screen.CoinReview) })
    }

    fun chooseCoinPace(pace: CoinPace) {
        val flow = coinSending ?: return
        flow.choose(pace) { if (coinSending === flow && screen == Screen.CoinReview) back() }
    }

    fun confirmCoin() {
        val flow = coinSending ?: return
        sign(Screen.CoinResult, flow::start, { flow.submit(it).also { flow.name.sent(flow.stage) } }, key = { if (flow.network.chain == Chain.Bitcoin) it.bitcoinKey(testNetwork) else it.litecoinKey(testNetwork) })
    }

    fun openSpeedUp(entry: BitcoinEntry) {
        val network = bitcoinNetwork()?.takeIf { entry.replaceable } ?: return
        speeding = SpeedUpFlow(network, entry.txid, viewModelScope)
        go(Screen.SpeedUp)
    }

    fun confirmSpeedUp() {
        val flow = speeding ?: return
        sign(Screen.SpeedUpResult, flow::start, flow::submit, key = { it.bitcoinKey(testNetwork) })
    }

    fun openEthereumSend(holding: Holding, to: String = "") {
        val from = session?.ethereum ?: return
        val changing = screen == Screen.PickAsset && Screen.EthereumAmount in stack
        val address = if (changing) ethereumSending?.to.orEmpty() else to
        val before = if (changing) ethereumSending?.name else null
        sending = null
        coinSending = null
        ethereumSending = EthereumFlow(ethereumClient, from, holding, { feed?.ether(EthereumAsset.Eth) }, viewModelScope, book).also { it.address(address, before) }
        if (changing) return back()
        error = null
        stack = stack.takeWhile { it !in SEND_SCREENS } + Screen.EthereumSend
        if (to.isNotEmpty()) continueEthereum()
    }

    fun continueEthereum() {
        val flow = ethereumSending ?: return
        flow.judge { if (ethereumSending === flow && screen == Screen.EthereumSend) go(Screen.EthereumAmount) }
    }

    fun reviewEthereum() {
        val flow = ethereumSending ?: return
        flow.check({ if (ethereumSending === flow && screen == Screen.EthereumAmount) go(Screen.EthereumReview) })
    }

    fun chooseEthereumPace(pace: EthereumPace) {
        val flow = ethereumSending ?: return
        flow.choose(pace) { if (ethereumSending === flow && screen == Screen.EthereumReview) back() }
    }

    fun confirmEthereum() {
        val flow = ethereumSending ?: return
        sign(Screen.EthereumResult, flow::start, { flow.submit(it).also { flow.name.sent(flow.stage) } }, key = Secret::ethereumKey)
    }

    fun openEtherStake(leaving: Boolean) {
        val flow = etherEarning ?: return
        if (!flow.open(leaving)) return
        go(Screen.EtherStakeAmount)
    }

    fun reviewEtherStake() {
        val flow = etherEarning ?: return
        flow.check { if (etherEarning === flow && screen == Screen.EtherStakeAmount) go(Screen.EtherStakeReview) }
    }

    fun withdrawEther(request: WithdrawalRequest) {
        val flow = etherEarning ?: return
        val from = screen
        flow.withdraw(request) { if (etherEarning === flow && screen == from) go(Screen.EtherStakeReview) }
    }

    fun confirmEtherStake() {
        val flow = etherEarning ?: return
        sign(Screen.EtherStakeResult, flow::start, flow::submit, flow::settle, listOf(Screen.Wallet, Screen.Asset(Holding.ETH)), Secret::ethereumKey)
    }

    fun sendToRecent(address: String) {
        sending?.address(address)
        continueSend()
    }

    fun openSpeed() {
        tuning = true
    }

    fun openSwapSettings() {
        swapTuning = true
    }

    fun closeSwapSettings() {
        swapTuning = false
    }

    fun chooseSlippage(bps: Int?) {
        savedSlippage = bps?.takeIf { it in SLIPPAGES }
        settings.edit().putInt("slippage", savedSlippage ?: 0).apply()
        val flow = swapping ?: return
        flow.asks = null
        flow.retune()
        if (screen != Screen.ReviewSwap) return
        flow.expire()
        reviewSwap()
    }

    fun closeSpeed() {
        tuning = false
    }

    fun continueSend() {
        val flow = sending ?: return
        flow.judge { if (sending === flow && screen == Screen.Send) go(Screen.SendAmount) }
    }

    fun reviewSend() {
        val flow = sending ?: return
        flow.check({ if (sending === flow && screen == Screen.SendAmount) go(Screen.ReviewSend) })
    }

    fun chooseSpeed(next: Speed) {
        speed = next
        settings.edit().putInt("speed", next.ordinal).apply()
        retune()
    }

    fun togglePush() {
        if (testNetwork) return
        pushing = !pushing
        settings.edit().putBoolean("push", pushing).apply()
        retune()
    }

    private fun retune() {
        val flow = sending ?: return
        flow.tune(speed, pushing)
        if (screen != Screen.ReviewSend) return
        val leave = {
            tuning = false
            if (sending === flow && screen == Screen.ReviewSend) back()
        }
        if (!flow.check({}, leave)) leave()
    }

    fun confirmSend() {
        val flow = sending ?: return
        sign(Screen.SendResult, flow::start, { flow.submit(it).also { flow.name.sent(flow.stage) } })
    }

    fun openScan() = go(Screen.Scan)

    val scanHint: String
        get() = when {
            Screen.EthereumSend in stack && ethereumSending != null -> "Any Ethereum address works."
            Screen.CoinSend in stack && coinSending != null -> "Any ${coinSending?.network?.chain?.name} address works."
            Screen.Computers in stack -> "The code shown by the Spectra extension."
            else -> "Payments, sign-ins and wallet addresses."
        }

    fun scanned(text: String, open: (() -> Unit) -> Unit = { it() }): String? {
        if (screen != Screen.Scan) return null
        if (relay != null) when (val code = LinkCode.read(text, testNetwork)) {
            is LinkScan.Valid -> {
                open {
                    pairCode = code.code
                    computers?.ready()
                    stack = listOf(Screen.Wallet, Screen.Security, Screen.Computers, Screen.Pair)
                }
                return null
            }
            is LinkScan.OtherNetwork -> return if (testNetwork) "This computer uses the real Spectra. Open that app and scan again." else "This computer is set to the test network."
            LinkScan.NeedsUpdate -> return "This computer has a newer extension. Update Spectra first."
            null -> Unit
        }
        val ether = ethereumClient.read(text)
        val etherStep = stack.indexOf(Screen.EthereumSend)
        if (etherStep >= 0 && ethereumSending != null) return if (ether is EthereumTarget.Valid) {
            open {
                ethereumSending?.address(ether.address)
                error = null
                stack = stack.take(etherStep + 1)
                continueEthereum()
            }
            null
        } else ether.complaint("This code isn’t an Ethereum address.")
        if (ether is EthereumTarget.Valid) {
            val coins = feed?.ethereum.orEmpty().filter { it.amount.signum() > 0 }
            val first = coins.firstOrNull() ?: return "That’s an Ethereum address, but you have no ETH to send yet."
            open {
                stack = stack.dropLast(1)
                openEthereumSend(first, ether.address)
            }
            return null
        }
        if (ether != EthereumTarget.Invalid) return ether.complaint("")
        val step = stack.indexOf(Screen.CoinSend)
        val flow = coinSending
        if (step >= 0 && flow != null) return when (val found = flow.network.read(text)) {
            is CoinTarget.Valid -> {
                open {
                    flow.address(found.address)
                    error = null
                    stack = stack.take(step + 1)
                    continueCoin()
                }
                null
            }
            is CoinTarget.Wrong -> found.complaint
        }
        if (Address.read(text) == null) {
            val litecoin = LitecoinAddress.read(text, testNetwork) as? LitecoinTarget.Valid
            val bitcoin = BitcoinAddress.read(text, testNetwork)
            if (bitcoin is BitcoinTarget.Valid && (litecoin == null || BitcoinAddress.named(text))) return scannedCoin(Chain.Bitcoin, bitcoin.address, open)
            if (litecoin != null) return scannedCoin(Chain.Litecoin, litecoin.address, open)
            if (bitcoin == BitcoinTarget.OtherNetwork) return if (testNetwork) "This address is on the real Bitcoin network. This version sends only test BTC." else "This address is on a Bitcoin test network."
        }
        try {
            logins.link(text)?.let {
                open { startLogin(it, fromBrowser = false) }
                return null
            }
        } catch (refused: LoginRefused) {
            return refused.refusal.explain()
        }
        val refusal = try {
            val link = payments.link(text).url
            open { startPayment(link, fromBrowser = false) }
            return null
        } catch (refused: PayRefused) {
            refused.refusal
        }
        val address = Address.read(text)
        return when {
            refusal != PayRefusal.NotAPayment -> refusal.explain()
            address == null -> "This code isn’t a payment or a Solana address."
            REQUEST.containsMatchIn(text) -> "This is a Solana Pay code. Spectra can’t pay these yet."
            else -> sendTo(address, open)
        }
    }

    private fun scannedCoin(chain: Chain, address: String, open: (() -> Unit) -> Unit): String? {
        val holding = if (chain == Chain.Bitcoin) feed?.bitcoin else feed?.litecoin
        if ((holding?.amount?.signum() ?: 0) <= 0) return "That’s a ${chain.name} address, but you have no ${if (chain == Chain.Bitcoin) Holding.BTC else Holding.LTC} to send yet."
        open {
            stack = stack.dropLast(1)
            openCoinSend(chain, address)
        }
        return null
    }

    private fun sendTo(address: String, open: (() -> Unit) -> Unit): String? {
        val step = stack.indexOf(Screen.Send)
        if (step >= 0 && sending != null) {
            open {
                sending?.address(address)
                error = null
                stack = stack.take(step + 1)
                continueSend()
            }
            return null
        }
        val holdings = feed?.holdings ?: return "Your wallet is still loading. Try again in a moment."
        if (holdings.none { it.amount.signum() > 0 }) return "That’s a Solana address, but you have nothing to send yet."
        open {
            stack = stack.dropLast(1)
            openSend(to = address)
        }
        return null
    }

    fun openPayment(link: String) {
        if (session != null && !busy) startPayment(link, fromBrowser = true)
        else if (vault.exists) waiting = Waiting(link, SystemClock.elapsedRealtime(), fromBrowser = true)
    }

    fun openLogin(text: String) {
        val link = try {
            logins.link(text)
        } catch (_: LoginRefused) {
            null
        } ?: return
        if (session != null && !busy) startLogin(link, fromBrowser = true)
        else if (vault.exists) waiting = Waiting(link.url, SystemClock.elapsedRealtime(), fromBrowser = true, login = true)
    }

    private fun startLogin(link: LoginLink, fromBrowser: Boolean) {
        val owner = session ?: return
        dropPayment()
        dropLogin()
        forgetPins()
        waiting = null
        error = null
        loggingIn = LoginFlow(logins, link, owner.address, owner::on, fromBrowser, viewModelScope)
        stack = listOf(Screen.Wallet, Screen.Login)
    }

    fun leaveLogin() {
        dropLogin()
        root(Screen.Wallet)
    }

    private fun dropLogin() {
        loggingIn?.close()
        loggingIn = null
    }

    fun confirmLogin(activity: Activity?) {
        val flow = loggingIn?.takeIf { it.ready } ?: return
        val secret = session?.secret ?: return
        if (SystemClock.elapsedRealtime() - unlockedAt < JUST_UNLOCKED) return login(flow)
        if (activity == null || !fingerprintOn || secret.duress) return go(Screen.ConfirmPin(Guarded.Login))
        fingerprint.open(activity, "Sign in to ${flow.link.host}") { result ->
            val same = if (result is FingerprintResult.Opened) isCurrent(result.secret).also { result.secret.wipe() } else false
            if (result == FingerprintResult.Changed) fingerprintOn = false
            if (loggingIn === flow && screen == Screen.Login && result != FingerprintResult.Cancelled) if (same) login(flow) else go(Screen.ConfirmPin(Guarded.Login))
        }
    }

    private fun login(flow: LoginFlow) {
        val secret = session?.takeIf { it.address == flow.address }?.secret?.copy() ?: return
        if (!flow.start()) return secret.wipe()
        viewModelScope.launch {
            val key = withContext(Dispatchers.Default) { secret.privateKey().also { secret.wipe() } }
            try {
                flow.submit(key)
            } finally {
                key.fill(0)
            }
        }
    }

    private fun startPayment(link: String, fromBrowser: Boolean) {
        val owner = session?.address ?: return
        dropPayment()
        dropLogin()
        forgetPins()
        waiting = null
        error = null
        val networks = listOfNotNull(bitcoinNetwork(), litecoinNetwork()).associateBy { it.chain }
        paying = PayFlow(payments, Transfers(rpc), WalletReader(rpc), prices, owner, PaySources(networks, ethereumClient, session?.ethereum), payMemory(owner), link, fromBrowser, viewModelScope)
        stack = listOf(Screen.Wallet, Screen.Pay)
    }

    private fun payMemory(owner: String): PayMemory {
        val quiet = session?.secret?.duress == true
        return PayMemory(
            coin = if (quiet) quietCoin else settings.getString("payCoin", null),
            sent = { link -> sentPayments.sent(owner, link) },
            begin = { link, coin -> sentPayments.keep(owner, link, if (coin.chain == Chain.Solana) SOLANA_KEPT else SENT_KEPT) },
            end = { link, coin, stage ->
                if (stage is SendStage.NotSent) sentPayments.drop(owner, link)
                if (stage == SendStage.Sent) sentPayments.keep(owner, link, SENT_KEPT)
                if (stage == SendStage.Sent || stage == SendStage.Unclear) if (quiet) quietCoin = coin.id else settings.edit().putString("payCoin", coin.id).apply()
            },
        )
    }

    fun retryPayment() {
        val old = paying ?: return
        startPayment(old.link, old.fromBrowser)
    }

    fun leavePayment() {
        dropPayment()
        root(Screen.Wallet)
    }

    private fun dropPayment() {
        paying?.close()
        paying = null
    }

    fun confirmPayment(activity: Activity?, held: Boolean, stay: () -> Unit = {}) {
        val flow = paying?.takeIf { it.ready } ?: return stay()
        val secret = session?.secret ?: return stay()
        if (held && SystemClock.elapsedRealtime() - unlockedAt < JUST_UNLOCKED + HOLDING) {
            pay(flow)
            if (flow.stage == null) stay()
            return
        }
        if (activity == null || !fingerprintOn || secret.duress) return go(Screen.ConfirmPin(Guarded.Pay))
        fingerprint.open(activity, "Pay ${flow.store}") { result ->
            val same = if (result is FingerprintResult.Opened) isCurrent(result.secret).also { result.secret.wipe() } else false
            if (result == FingerprintResult.Changed) fingerprintOn = false
            if (paying === flow && screen == Screen.Pay && result != FingerprintResult.Cancelled) if (same) pay(flow) else go(Screen.ConfirmPin(Guarded.Pay))
            if (screen == Screen.Pay && flow.stage == null) stay()
        }
    }

    private fun pay(flow: PayFlow) {
        sign(Screen.PayResult, flow::start, flow::submit, flow::follow, key = { flow.key(it, testNetwork) })
    }

    private fun sign(result: Screen, start: () -> Boolean, submit: suspend (ByteArray) -> Unit, follow: suspend () -> Unit = {}, home: List<Screen> = listOf(Screen.Wallet), key: (Secret) -> ByteArray = Secret::privateKey) {
        val secret = session?.secret?.copy() ?: return
        if (!start()) return secret.wipe()
        tuning = false
        stack = home + result
        viewModelScope.launch {
            val key = withContext(Dispatchers.Default) { key(secret).also { secret.wipe() } }
            try {
                submit(key)
            } finally {
                key.fill(0)
            }
            feed?.refreshNow()
            follow()
        }
    }

    private fun swapFlow(from: Holding, to: Holding, risk: RiskLevel? = null, asked: AskedSlippage? = null): SwapFlow? {
        val owner = session?.address ?: return null
        lateinit var flow: SwapFlow
        flow = SwapFlow(swaps, owner, from, to, viewModelScope, risk, { flow.asks.let { if (it != null) it.bps else savedSlippage } }, asked) { feed?.holding(it) }
        return flow
    }

    fun openSwap(coin: Holding? = null) {
        val sol = feed?.holding(Holding.SOL) ?: return
        earlier.clear()
        val from = coin?.takeIf { it.amount.signum() > 0 } ?: sol
        swapping = swapFlow(from, if (from.mint == null) coin?.takeIf { it.mint != null } ?: usdc() else sol)
        go(Screen.Swap)
        loadPopular()
    }

    fun buyMore(coin: Holding) {
        val sol = feed?.holding(Holding.SOL) ?: return
        earlier.clear()
        val from = if (coin.mint == null) feed?.holdings?.firstOrNull { it.mint == POPULAR.first() } ?: usdc() else sol
        swapping = swapFlow(from, coin) ?: return
        go(Screen.Swap)
        loadPopular()
    }

    private fun usdc() = popular.firstOrNull { it.mint == POPULAR.first() } ?: Holding(POPULAR.first(), Programs.TOKEN, 6, BigInteger.ZERO, info = TokenInfo("USD Coin", "USDC", null, null, verified = true))

    private fun loadPopular() {
        if (System.currentTimeMillis() - popularAt < 60_000) return
        viewModelScope.launch {
            try {
                val found = prices.listings(POPULAR)
                popular = POPULAR.mapNotNull { found[it]?.coin }
                popularAt = System.currentTimeMillis()
                swapping?.takeIf { it.to.mint == POPULAR.first() && it.to.price == null }?.update(usdc())
            } catch (_: IOException) {
            }
        }
    }

    fun openCash() = go(Screen.Cash)

    fun openCashMenu(menu: CashMenu) {
        cashMenu = menu
    }

    fun closeCashMenu() {
        cashMenu = null
    }

    fun pickCoinToSell() {
        cashMenu = null
        go(Screen.CashPick)
    }

    fun openSell(coin: Holding) = openCashFlow(CashMove.Sell, coin, Screen.CashAmount)

    fun openEarn() {
        val source = feed ?: return
        openCashFlow(if (source.idle >= CENT || source.earning < CENT) CashMove.Start else CashMove.Stop, null, Screen.CashEarn)
    }

    fun stopEarning() = openCashFlow(CashMove.Stop, null, Screen.CashEarn)

    fun takeCashOut() {
        cashMenu = null
        openCashFlow(CashMove.TakeOut, null, Screen.CashAmount)
    }

    private fun openCashFlow(move: CashMove, coin: Holding?, next: Screen) {
        val source = feed ?: return
        cashing = CashFlow(swaps, source, move, coin) { savedSlippage }
        go(next)
    }

    fun receiveCash() {
        cashMenu = null
        openReceive(Chain.Solana)
    }

    fun sendCash() {
        val source = feed ?: return
        when {
            source.earning < CENT -> sendIdleCash()
            source.idle < CENT -> takeCashOut()
            else -> cashMenu = CashMenu.Send
        }
    }

    fun sendIdleCash() {
        cashMenu = null
        val coin = feed?.dollars?.takeIf { it.amount.signum() > 0 } ?: return
        openSend(coin)
    }

    fun buyWithCash() {
        val source = feed ?: return
        openSwap(if (source.earning > source.idle) source.lent else source.dollars)
    }

    fun confirmCash() {
        val flow = cashing ?: return
        if (testNetwork) return
        sign(Screen.CashResult, flow::start, flow::submit, home = listOf(Screen.Wallet, Screen.Cash))
    }

    fun openPicker(paying: Boolean) = go(Screen.PickToken(paying))

    fun pickToken(coin: Holding, paying: Boolean) {
        val flow = swapping ?: return
        if (!paying && !coin.trusted) return openToken(coin.mint ?: return)
        if (paying) flow.pay(coin) else flow.get(coin)
        back()
    }

    fun openToken(mint: String) {
        if (mint == Holding.SOL_MINT) return
        earlier.addLast(swapping to lookup)
        lookup = TokenLookup(mint)
        go(Screen.Token(mint))
        loadToken()
    }

    fun loadToken() {
        val wanted = lookup ?: return
        viewModelScope.launch {
            wanted.load(prices, risks)
            val coin = wanted.coin ?: return@launch
            val sol = feed?.holding(Holding.SOL) ?: return@launch
            if (lookup === wanted && screen == Screen.Token(wanted.mint)) swapping = swapFlow(sol, coin, wanted.risk?.level)?.also { it.type("0.1") }
        }
    }

    fun otherAmount() = go(Screen.Swap)

    fun takeToken() {
        val flow = swapping?.takeIf { it.to.id == lookup?.mint } ?: return
        val before = earlier.lastOrNull()?.first
        flow.type("")
        if (Screen.Swap !in stack) return go(Screen.Swap)
        if (before != null) {
            if (before.from.id != flow.from.id && before.from.id != flow.to.id) flow.pay(before.from)
            if (before.from.id == flow.from.id) {
                flow.type(before.typed)
                if (before.dollars) flow.toggleDollars()
            }
        }
        earlier.clear()
        error = null
        stack = stack.take(stack.indexOf(Screen.Swap) + 1)
    }

    fun reviewSwap() {
        val flow = swapping ?: return
        if (testNetwork) return
        val from = screen
        flow.check { if (swapping === flow && screen == from && from != Screen.ReviewSwap) go(Screen.ReviewSwap) }
    }

    fun confirmSwap() {
        val flow = swapping ?: return
        sign(Screen.SwapResult, flow::start, flow::submit)
    }

    fun openValidators() = go(Screen.PickValidator)

    fun pickValidator(validator: Validator) {
        earning?.choose(validator)
        back()
    }

    fun openStake(kind: StakeKind) {
        val flow = earning ?: return
        if (flow.open(kind)) go(Screen.StakeAmount)
    }

    fun openStakeAccount(account: StakeAccount) {
        earning?.forget()
        go(Screen.Stake(account.address))
    }

    fun reviewStake() {
        val flow = earning ?: return
        flow.check { if (earning === flow && screen == Screen.StakeAmount) go(Screen.ReviewStake) }
    }

    fun releaseStake(account: StakeAccount) {
        val flow = earning ?: return
        flow.release(account) { if (earning === flow && screen == Screen.Stake(account.address)) go(Screen.ReviewStake) }
    }

    fun confirmStake() {
        val flow = earning ?: return
        val coin = if (flow.plan?.move == StakeMove.Deposit) Pool.JITOSOL else Holding.SOL
        sign(Screen.StakeResult, flow::start, flow::submit, flow::settle, listOf(Screen.Wallet, Screen.Asset(coin)))
    }

    fun ask(next: Guarded) = go(Screen.ConfirmPin(next))

    fun unlock(pin: String) = withPin({ vault.open(pin)?.let(::session) }) { enter(it) }

    private fun session(secret: Secret) = Session(secret, litecoin = secret.litecoin(testNetwork), ethereum = secret.ethereum(), bitcoin = secret.bitcoin(testNetwork))

    fun confirm(pin: String, next: Guarded) = withPin({ vault.open(pin)?.takeIf(::isCurrent)?.also { it.wipe() } }) {
        confirmedPin = pin
        when (next) {
            Guarded.ShowPhrase -> {
                forgetPins()
                swap(Screen.ShowPhrase)
            }
            Guarded.ChangePin -> swap(Screen.ChoosePin(PinUse.Change))
            Guarded.DuressOn -> swap(if (session?.secret?.passphrase.isNullOrEmpty()) Screen.ExtraWord else Screen.ChoosePin(PinUse.Duress))
            Guarded.DuressOff -> change(pin, resetFingerprint = true) { vault.disableDuress(pin) }
            Guarded.Pay -> {
                back()
                paying?.let(::pay)
            }
            Guarded.Login -> {
                back()
                loggingIn?.let(::login)
            }
        }
    }

    fun extraWordChosen(passphrase: String) {
        newPassphrase = passphrase
        swap(Screen.ChoosePin(PinUse.Duress))
    }

    fun pinChosen(use: PinUse, pin: String) {
        val current = confirmedPin
        when (use) {
            PinUse.New -> createVault(pin)
            PinUse.Change -> if (current != null) change(pin, resetFingerprint = false) { vault.changePin(current, pin) }
            PinUse.Duress -> {
                val passphrase = newPassphrase ?: session?.secret?.passphrase.orEmpty()
                if (current != null) change(current, resetFingerprint = true) { vault.enableDuress(current, pin, passphrase) }
            }
        }
    }

    fun unlockWithFingerprint(activity: Activity) {
        if (busy || !fingerprint.enabled) return
        fingerprint.open(activity) { result ->
            when (result) {
                is FingerprintResult.Opened -> background({ session(result.secret) }) { enter(it) }
                FingerprintResult.Cancelled, FingerprintResult.PinInstead -> Unit
                FingerprintResult.Changed -> {
                    fingerprintOn = false
                    error = "Fingerprints on this phone changed. Use your PIN, then turn fingerprint on again."
                }
            }
        }
    }

    fun turnFingerprintOn(activity: Activity, leave: Boolean) {
        val secret = session?.secret ?: return
        val visible = if (secret.duress) secret.copy(passphrase = "", duress = false) else secret.copy()
        fingerprint.enable(activity, visible) { done ->
            visible.wipe()
            fingerprintOn = fingerprint.enabled
            if (done && leave && session != null) root(afterFingerprint)
        }
    }

    fun turnFingerprintOff() {
        fingerprint.disable()
        fingerprintOn = false
    }

    fun skipFingerprint() = root(afterFingerprint)

    fun chooseLockAfter(value: LockAfter) {
        lockAfter = value
        settings.edit().putInt("lockAfter", value.ordinal).apply()
    }

    fun lock() {
        tuning = false
        epoch++
        lockJob?.cancel()
        if (session == null) return
        session?.secret?.wipe()
        session = null
        feed?.close()
        feed = null
        earning?.close()
        earning = null
        etherEarning?.close()
        etherEarning = null
        sending = null
        coinSending = null
        speeding = null
        ethereumSending = null
        naming = null
        computers?.close()
        computers = null
        pairCode = null
        val asked = handed?.kind == "pay"
        handed = null
        book?.close()
        book = null
        swapping = null
        cashing = null
        cashMenu = null
        lookup = null
        apps = null
        browser.close()
        paying?.takeIf { it.stage == null && it.trouble == null }?.let { if (waiting == null && !asked) waiting = Waiting(it.link, SystemClock.elapsedRealtime(), it.fromBrowser) }
        loggingIn?.takeIf { it.ready }?.let { if (waiting == null) waiting = Waiting(it.link.url, SystemClock.elapsedRealtime(), it.fromBrowser, login = true) }
        dropLogin()
        dropPayment()
        earlier.clear()
        forgetPins()
        root(Screen.Unlock)
    }

    fun left() {
        if (session == null) return
        feed?.pause()
        computers?.stop()
        leftAt = SystemClock.elapsedRealtime()
        if (lockAfter == LockAfter.Now) return lock()
        lockJob = viewModelScope.launch {
            delay(lockAfter.millis)
            lock()
        }
    }

    fun returned() {
        lockJob?.cancel()
        if (session != null && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt >= lockAfter.millis) lock()
        leftAt = 0
        feed?.watch()
        computers?.start()
    }

    init {
        if (relay != null) viewModelScope.launch {
            snapshotFlow { listOf(screen, busy, handed, asking.stage, computers?.asks, feed?.assets == null) }.collect { serve() }
        }
        if (relay != null) viewModelScope.launch {
            snapshotFlow { Triple(earning, etherEarning, computers?.online?.isNotEmpty() == true) }.collectLatest { (stakes, lido, there) ->
                if (there) coroutineScope {
                    stakes?.let { launch { it.visit() } }
                    lido?.let { launch { it.visit() } }
                }
            }
        }
    }

    override fun onCleared() {
        session?.secret?.wipe()
        dropDraft()
        dropNoise()
    }

    private suspend fun solanaKey(owner: Session): ByteArray? {
        if (session?.address != owner.address) return null
        val secret = session?.secret?.copy() ?: return null
        return withContext(Dispatchers.Default) { secret.privateKey().also { secret.wipe() } }
    }

    private fun open(opened: Session) {
        if (session?.secret !== opened.secret) session?.secret?.wipe()
        session = opened
        if (feed?.address == opened.address) return
        book?.close()
        book = names?.let { found ->
            NickBook(getApplication(), found, opened.address, Chain.entries.mapNotNull { chain -> opened.on(chain)?.let { chain to it } }.toMap(), viewModelScope) { solanaKey(opened) }
        }
        feed?.close()
        feed = Feed(rpc, prices, opened.address, viewModelScope, opened.litecoin, litecoinClient, opened.ethereum, ethereumClient, ethereumHistory, opened.bitcoin?.let { BitcoinWallet(it, bitcoinClient, bitcoinKnown.getOrPut(it.first) { BitcoinKnown() }) }, lend, Dollars.mint(testNetwork)).also { it.watch() }
        computers?.close()
        computers = relay?.let { Computers(getApplication(), it, opened, viewModelScope, testNetwork, asking, { book?.nick }, { deskData()?.wallet(::address, savedSlippage, cash = Glassy.on && !testNetwork) }, { deskData()?.activity() }) { solanaKey(opened) } }
        earning?.close()
        earning = StakeFlow(stakes, opened.address, viewModelScope) { feed?.holding(it) }
        etherEarning?.close()
        etherEarning = opened.ethereum?.let { owner -> EtherStakeFlow(ethereumClient, lidoStats, owner, viewModelScope) { feed?.ether(it) } }
    }

    private fun enter(opened: Session) {
        open(opened)
        unlockedAt = SystemClock.elapsedRealtime()
        root(Screen.Wallet)
        val payment = waiting?.takeIf { unlockedAt - it.at < WAITS }
        waiting = null
        if (payment?.login == true) logins.link(payment.link)?.let { startLogin(it, payment.fromBrowser) }
        else if (payment != null) startPayment(payment.link, payment.fromBrowser)
    }

    private fun isCurrent(opened: Secret): Boolean {
        val current = session?.secret ?: return false
        return opened.entropy.contentEquals(current.entropy) && opened.passphrase == current.passphrase && opened.duress == current.duress
    }

    private fun createVault(pin: String) {
        val secret = draft?.copy() ?: return
        background({
            deviceKey.create()
            fingerprint.disable()
            vault.create(secret, pin)
            session(secret)
        }) {
            dropDraft()
            dropNoise()
            open(it)
            fingerprintOn = false
            naming = book?.let { names -> NickFlow(names, viewModelScope) }
            afterFingerprint = if (naming != null) Screen.Nick(first = true) else Screen.Ready
            root(if (fingerprint.available) Screen.OfferFingerprint else afterFingerprint)
        }
    }

    private fun change(pinAfter: String, resetFingerprint: Boolean, work: () -> VaultChange) {
        val hadFingerprint = fingerprint.enabled
        background({
            if (resetFingerprint) fingerprint.disable()
            val result = work()
            result to if (result == VaultChange.Done) vault.open(pinAfter)?.let(::session) else null
        }) { (result, opened) ->
            fingerprintOn = fingerprint.enabled
            if (opened == null) {
                error = if (result == VaultChange.PinTaken) "This PIN already opens your other wallet. Choose a different one." else "Nothing was changed. Try again."
                return@background
            }
            open(opened)
            forgetPins()
            afterFingerprint = Screen.Security
            root(if (resetFingerprint && hadFingerprint) Screen.OfferFingerprint else Screen.Security)
        }
    }

    private fun <T : Any> withPin(work: () -> T?, done: (T) -> Unit) {
        if (busy || limiter.waitMillis() > 0) return
        background({
            limiter.begin()
            work().also { if (it != null) limiter.succeed() }
        }) { result ->
            blockedUntil = SystemClock.elapsedRealtime() + limiter.waitMillis()
            if (result == null) error = "Wrong PIN" else done(result)
        }
    }

    private fun <T> background(work: () -> T, done: (T) -> Unit) {
        busy = true
        error = null
        val started = epoch
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                try {
                    Result.success(work())
                } catch (failure: GeneralSecurityException) {
                    Result.failure(failure)
                } catch (failure: ProviderException) {
                    Result.failure(failure)
                } catch (failure: IOException) {
                    Result.failure(failure)
                } catch (failure: IllegalStateException) {
                    Result.failure(failure)
                }
            }
            busy = false
            if (started != epoch) return@launch
            result.fold(done) { failure ->
                error = if (failure is IOException) "This phone couldn’t save the change. Free up some space and try again." else "This phone’s secure storage didn’t respond. Restart the phone and try again."
            }
        }
    }

    private fun forgetPins() {
        confirmedPin = null
        newPassphrase = null
    }

    private fun dropNoise() {
        noising?.close()
        noising = null
        noise?.fill(0)
        noise = null
    }

    private fun dropDraft() {
        draft?.wipe()
        draft = null
    }

    companion object {
        private val CENT: BigInteger = BigInteger.valueOf(10_000)
        private val OWN_ASKS = setOf("send", "pay", "swap", "cash", "stake", "release")
        private val BUSY_SCREENS = setOf(Screen.Unlock, Screen.Welcome, Screen.Intro, Screen.Ready, Screen.NewPhrase, Screen.CheckPhrase, Screen.Import, Screen.OfferFingerprint, Screen.CameraNoise, Screen.ExtraWord, Screen.ShowPhrase, Screen.Scan, Screen.Pair, Screen.Browser)
        private const val SENT_KEPT = 30 * 60_000L
        private const val SOLANA_KEPT = 3 * 60_000L
        const val JUST_UNLOCKED = 60_000L
        private const val HOLDING = 5_000L
        private const val WAITS = 900_000L
        private val REQUEST = Regex("[?&](amount|spl-token|reference|memo)=")
        private val POPULAR = listOf(
            "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
            "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
            "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn",
            "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
            "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
        )
    }
}
