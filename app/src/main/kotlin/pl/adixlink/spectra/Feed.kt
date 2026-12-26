package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.BitcoinEntry
import pl.adixlink.spectra.core.BitcoinWallet
import pl.adixlink.spectra.core.Candle
import pl.adixlink.spectra.core.Candles
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Chart
import pl.adixlink.spectra.core.ChartPart
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.Entry
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.EthereumEntry
import pl.adixlink.spectra.core.EthereumHistory
import pl.adixlink.spectra.core.EntryKind
import pl.adixlink.spectra.core.History
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.Lend
import pl.adixlink.spectra.core.LendRate
import pl.adixlink.spectra.core.LitecoinBalance
import pl.adixlink.spectra.core.LitecoinClient
import pl.adixlink.spectra.core.LitecoinEntry
import pl.adixlink.spectra.core.Pool
import pl.adixlink.spectra.core.PricePoint
import pl.adixlink.spectra.core.Prices
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.core.Range
import pl.adixlink.spectra.core.SolanaRpc
import pl.adixlink.spectra.core.TokenInfo
import pl.adixlink.spectra.core.WalletReader
import pl.adixlink.spectra.ui.Glassy
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

class Feed(private val rpc: SolanaRpc, private val prices: Prices, val address: String, parent: CoroutineScope, val litecoinAddress: String? = null, private val litecoinClient: LitecoinClient? = null, val ethereumAddress: String? = null, private val ethereumClient: EthereumClient? = null, private val ethereumHistory: EthereumHistory? = null, val bitcoinWallet: BitcoinWallet? = null, private val lend: Lend? = null, private val dollarMint: String = Dollars.mint(false)) {
    private class Saved<T>(val at: Long, val list: List<T>)

    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val reader = WalletReader(rpc)
    private val known = mutableMapOf<String, Entry?>()
    private val infos = mutableStateMapOf<String, TokenInfo>()
    private val met = mutableStateMapOf<String, Holding>()
    private val points = mutableStateMapOf<Pair<String, Range>, Saved<PricePoint>>()
    private val candles = mutableStateMapOf<Pair<String, Range>, Saved<Candle>>()
    private var found by mutableStateOf<List<Holding>?>(null)
    private var watching: Job? = null
    private var history: History? = null
    private val unlisted = mutableSetOf<String>()
    private var pricedAt = 0L
    private var litecoinPricedAt = 0L
    private var litecoinBalance by mutableStateOf<LitecoinBalance?>(null)
    private var bitcoinPricedAt = 0L
    @Volatile private var bitcoinDue = true
    private var solanaDue = true
    private var litecoinDue = true
    private var bitcoinBalance by mutableStateOf<LitecoinBalance?>(null)
    private var bitcoinInfo by mutableStateOf<TokenInfo?>(null)
    private var litecoinInfo by mutableStateOf<TokenInfo?>(null)
    private var ethereumBalances by mutableStateOf<Map<EthereumAsset, BigInteger>?>(null)
    private var ethereumPrices by mutableStateOf<Map<EthereumAsset, Pair<Double, Double?>>>(emptyMap())
    private var ethereumPricedAt = 0L
    private var ethereumDue = HISTORY_TRIES
    private var ratedAt = 0L
    private var earnedAt = 0L

    var offline by mutableStateOf(false)
        private set
    var entries by mutableStateOf<List<Entry>?>(null)
        private set
    var historyFailed by mutableStateOf(false)
        private set
    var olderAvailable by mutableStateOf(false)
        private set
    var loadingOlder by mutableStateOf(false)
        private set
    var chartFailed by mutableStateOf(false)
        private set
    var litecoinEntries by mutableStateOf<List<LitecoinEntry>?>(null)
        private set
    var litecoinOffline by mutableStateOf(false)
        private set
    var bitcoinEntries by mutableStateOf<List<BitcoinEntry>?>(null)
        private set
    var bitcoinOffline by mutableStateOf(false)
        private set
    var ethereumEntries by mutableStateOf<List<EthereumEntry>?>(null)
        private set
    var ethereumOffline by mutableStateOf(false)
        private set
    val ethereumTracked: Boolean = ethereumHistory != null
    var rate by mutableStateOf<LendRate?>(null)
        private set
    var earned by mutableStateOf<BigInteger?>(null)
        private set

    val holdings: List<Holding>?
        get() = found?.map { it.with(if (Glassy.on && it.mint == Dollars.LENT) lentInfo() else infos[it.mint ?: Holding.SOL_MINT]) }
            ?.sortedWith(compareBy<Holding> { it.mint != null }.thenBy { it.value == null }.thenByDescending { it.value ?: 0.0 }.thenBy { it.name })

    private fun lentInfo(): TokenInfo {
        val known = infos[Dollars.LENT]
        val price = rate?.let { Dollars.value(it.dollars(BigInteger.TEN.pow(Dollars.DECIMALS))) } ?: known?.price
        return TokenInfo("Earning cash", "jlUSDC", price, known?.change, verified = true)
    }

    val dollars: Holding
        get() = holdings?.firstOrNull { it.mint == dollarMint }
            ?: Holding(dollarMint, Programs.TOKEN, Dollars.DECIMALS, BigInteger.ZERO, info = infos[dollarMint] ?: TokenInfo("USD Coin", "USDC", 1.0, null, verified = true))

    val lent: Holding get() = holdings?.firstOrNull { it.mint == Dollars.LENT } ?: Holding(Dollars.LENT, Programs.TOKEN, Dollars.DECIMALS, BigInteger.ZERO, info = lentInfo())

    fun isCash(mint: String?): Boolean = mint != null && (mint == dollarMint || mint == Dollars.LENT)

    fun inDollars(mint: String?, units: BigInteger, time: Long? = null): BigInteger {
        if (mint != Dollars.LENT) return units
        val known = rate
        return when {
            known != null && time != null -> known.dollarsAt(units, System.currentTimeMillis() / 1000 - time)
            known != null -> known.dollars(units)
            else -> BigDecimal(units).multiply(BigDecimal.valueOf(infos[Dollars.LENT]?.price ?: 1.0)).toBigInteger()
        }
    }

    fun inShares(money: BigInteger): BigInteger =
        rate?.shares(money) ?: BigDecimal(money).divide(BigDecimal.valueOf(infos[Dollars.LENT]?.price?.takeIf { it > 0 } ?: 1.0), 0, RoundingMode.UP).toBigInteger()

    val idle: BigInteger get() = dollars.amount

    val earning: BigInteger get() = inDollars(Dollars.LENT, lent.amount)

    val cash: BigInteger? get() = if (found == null) null else idle + earning

    val bitcoin: Holding? get() = bitcoinBalance?.let { Holding.btc(BigInteger.valueOf(it.total), bitcoinInfo) }

    fun bitcoinAddress(fresh: Boolean): String? = bitcoinWallet?.let { wallet -> bitcoinBalance.let { wallet.receiving(fresh) } }

    val litecoin: Holding? get() = litecoinBalance?.let { Holding.ltc(BigInteger.valueOf(it.total), litecoinInfo) }

    fun pending(chain: Chain): Long = when (chain) {
        Chain.Bitcoin -> bitcoinBalance?.pending ?: 0
        Chain.Litecoin -> litecoinBalance?.pending ?: 0
        else -> 0
    }

    fun sentTo(chain: Chain): List<String> = when (chain) {
        Chain.Bitcoin -> bitcoinEntries.orEmpty().filter { it.change < 0 }.mapNotNull { it.other }
        Chain.Litecoin -> litecoinEntries.orEmpty().filter { it.change < 0 }.mapNotNull { it.other }
        else -> emptyList()
    }.distinct()

    val ethereum: List<Holding>
        get() {
            val client = ethereumClient ?: return emptyList()
            return ethereumBalances.orEmpty().filter { (asset, units) -> asset == EthereumAsset.Eth || units >= BigInteger.TEN.pow(asset.decimals / 3) }
                .map { (asset, units) -> Holding.eth(asset, units, client.test, ethereumPrices[asset]?.first, ethereumPrices[asset]?.second) }
        }

    fun ether(asset: EthereumAsset): BigInteger? = ethereumBalances?.get(asset)

    val etherPrice: Double? get() = ethereumPrices[EthereumAsset.Eth]?.first

    val assets: List<Holding>?
        get() = if (found == null) null else listed

    val listed: List<Holding>
        get() = (holdings.orEmpty() + listOfNotNull(bitcoin, litecoin) + ethereum)
            .sortedWith(compareBy<Holding> { it.mint != null }.thenBy { it.value == null }.thenByDescending { it.value ?: 0.0 }.thenBy { ORDER.indexOf(it.chain) }.thenBy { it.name })

    val waiting: List<Holding>
        get() = listOfNotNull(
            Holding.sol(BigInteger.ZERO).takeIf { found == null },
            Holding.btc(BigInteger.ZERO).takeIf { bitcoinWallet != null && bitcoinBalance == null },
            ethereumClient?.takeIf { ethereumAddress != null && ethereumBalances == null }?.let { Holding.eth(EthereumAsset.Eth, BigInteger.ZERO, it.test) },
            Holding.ltc(BigInteger.ZERO).takeIf { litecoinClient != null && litecoinAddress != null && litecoinBalance == null },
        )

    fun unreachable(chain: Chain): Boolean = when (chain) {
        Chain.Solana -> offline
        Chain.Ethereum -> ethereumOffline
        Chain.Bitcoin -> bitcoinOffline
        Chain.Litecoin -> litecoinOffline
    }

    val total: Double? get() = assets?.takeIf { list -> list.any { it.value != null } }?.sumOf { it.value ?: 0.0 }

    fun holding(id: String): Holding? = if (id == Holding.BTC) bitcoin else if (id == Holding.LTC) litecoin else ethereum.firstOrNull { it.id == id } ?: holdings?.firstOrNull { it.id == id }

    val jitosol: Holding?
        get() = holdings?.let { list ->
            list.firstOrNull { it.id == Pool.JITOSOL } ?: Holding(Pool.JITOSOL, Programs.TOKEN, Holding.SOL_DECIMALS, BigInteger.ZERO, info = infos[Pool.JITOSOL] ?: TokenInfo("Jito Staked SOL", "JitoSOL", null, null, verified = true))
        }

    fun asset(id: String): Holding? = holding(id) ?: met[id]?.let { it.with(infos[id] ?: it.info) } ?: jitosol?.takeIf { it.id == id }

    fun meet(coin: Holding) {
        if (coin.solana && coin.mint != null) met[coin.id] = Holding(coin.mint, coin.program, coin.decimals, BigInteger.ZERO, info = coin.info)
    }

    fun symbol(mint: String?): String = if (mint == null) Holding.SOL else infos[mint]?.symbol ?: Address.short(mint)

    fun described(mint: String?): Holding = if (mint == null) Holding.sol(BigInteger.ZERO) else Holding(mint, Programs.TOKEN, 0, BigInteger.ZERO, info = infos[mint])

    val recipients: List<String> get() = entries.orEmpty().filter { it.kind == EntryKind.Sent }.mapNotNull { it.other }.distinct()

    fun sentTo(to: String): Boolean = entries.orEmpty().any { it.kind == EntryKind.Sent && it.other == to }

    fun watch() {
        if (watching?.isActive == true || !scope.isActive) return
        watching = scope.launch {
            while (true) {
                coroutineScope {
                    launch { refresh() }
                    launch { refreshBitcoin() }
                    launch { refreshLitecoin() }
                    launch { refreshEthereum() }
                    launch { refreshRate() }
                }
                delay(REFRESH)
            }
        }
    }

    fun pause() {
        watching?.cancel()
    }

    fun close() = scope.cancel()

    fun refreshNow() {
        pause()
        watch()
    }

    fun loadOlder() {
        val source = history ?: return
        if (loadingOlder) return
        loadingOlder = true
        scope.launch {
            try {
                entries = (entries.orEmpty() + source.next()).distinctBy { it.signature }
                olderAvailable = !source.finished
                historyFailed = false
                describe(entries.orEmpty().flatMap { it.mints }.filterNotNull())
            } catch (_: IOException) {
                historyFailed = true
            } finally {
                loadingOlder = false
            }
        }
    }

    fun chart(id: String?, range: Range): Chart? {
        val parts = charted(id)
        if (parts.isEmpty()) return null
        val lines = parts.map { ChartPart(if (id == null) it.units else 1.0, it.price ?: 0.0, line(it.id to range) ?: return null) }
        val rest = if (id == null) (total ?: 0.0) - parts.sumOf { it.value ?: 0.0 } else 0.0
        return Chart.build(lines, rest, range, System.currentTimeMillis())
    }

    fun candles(id: String, range: Range): Candles? = candles[id to range]?.let { Candles.build(it.list, range, System.currentTimeMillis()) }

    private fun line(key: Pair<String, Range>): List<PricePoint>? {
        val exact = candles[key]
        val rough = points[key]
        return if (exact != null && exact.at >= (rough?.at ?: 0)) Candles.points(exact.list, key.second) else rough?.list
    }

    suspend fun loadChart(id: String?, range: Range) {
        chartFailed = false
        for (holding in charted(id)) {
            val key = holding.id to range
            val age = if (range == Range.Hour) HOUR_AGE else CHART_AGE
            fun fresh(at: Long?) = at != null && System.currentTimeMillis() - at < age
            if (fresh(candles[key]?.at) || id == null && fresh(points[key]?.at)) continue
            if ((id != null || holding.mint == null) && loadCandles(holding, key) || fresh(points[key]?.at)) continue
            val missing = line(key) == null
            try {
                points[key] = Saved(System.currentTimeMillis(), prices.history(holding.mint, range, holding.chain))
            } catch (failure: HttpFailure) {
                if (failure.status == 404) points[key] = Saved(System.currentTimeMillis(), emptyList()) else chartFailed = missing
            } catch (_: IOException) {
                chartFailed = missing
            }
        }
    }

    private suspend fun loadCandles(holding: Holding, key: Pair<String, Range>): Boolean = try {
        val found = prices.candles(holding.mint, key.second, holding.price, holding.chain)
        if (found.isNotEmpty()) candles[key] = Saved(System.currentTimeMillis(), found)
        found.isNotEmpty()
    } catch (_: IOException) {
        false
    }

    private fun charted(id: String?): List<Holding> {
        if (id != null) return listOfNotNull(asset(id)?.takeIf { it.price != null })
        return assets.orEmpty().filter { (it.value ?: 0.0) > 0 }.sortedByDescending { it.value }.take(CHARTED)
    }

    private suspend fun refresh() {
        try {
            val before = found
            val now = reader.holdings(address)
            if (before == null || amounts(before) != amounts(now)) solanaDue = true
            found = now
            offline = false
            describe(listOf(Holding.SOL_MINT, Pool.JITOSOL) + met.keys + now.mapNotNull { it.mint })
            if (entries == null || historyFailed || solanaDue) loadNewest(now)
        } catch (_: IOException) {
            offline = true
        }
    }

    private suspend fun refreshBitcoin() {
        val wallet = bitcoinWallet ?: return
        try {
            withContext(Dispatchers.Default) { if (wallet.refresh()) bitcoinDue = true }
            bitcoinBalance = wallet.balance
            bitcoinOffline = false
            if (bitcoinDue) {
                bitcoinEntries = withContext(Dispatchers.Default) { wallet.history() }
                bitcoinDue = false
            }
        } catch (_: IOException) {
            bitcoinOffline = true
            bitcoinDue = true
        }
        if (System.currentTimeMillis() - bitcoinPricedAt < PRICE_AGE) return
        try {
            bitcoinInfo = prices.bitcoin()
            bitcoinPricedAt = System.currentTimeMillis()
        } catch (_: IOException) {
        }
    }

    private suspend fun refreshLitecoin() {
        val client = litecoinClient ?: return
        val mine = litecoinAddress ?: return
        try {
            val before = litecoinBalance
            val now = client.balance(mine)
            if (before == null || before.confirmed != now.confirmed || before.pending != now.pending) litecoinDue = true
            litecoinBalance = now
            litecoinOffline = false
            if (litecoinDue) {
                litecoinEntries = client.history(mine)
                litecoinDue = false
            }
        } catch (_: IOException) {
            litecoinOffline = true
        }
        if (System.currentTimeMillis() - litecoinPricedAt < PRICE_AGE) return
        try {
            litecoinInfo = prices.litecoin()
            litecoinPricedAt = System.currentTimeMillis()
        } catch (_: IOException) {
        }
    }

    private suspend fun refreshEthereum() {
        val client = ethereumClient ?: return
        val mine = ethereumAddress ?: return
        try {
            val before = ethereumBalances
            val now = client.balances(mine)
            ethereumBalances = now
            ethereumOffline = false
            if (before != now) ethereumDue = HISTORY_TRIES
        } catch (_: IOException) {
            ethereumOffline = true
        }
        if (ethereumHistory != null && ethereumDue > 0) try {
            ethereumEntries = ethereumHistory.entries(mine)
            ethereumDue--
        } catch (_: IOException) {
            if (ethereumEntries == null) ethereumOffline = true
        }
        if (System.currentTimeMillis() - ethereumPricedAt < PRICE_AGE) return
        try {
            ethereumPrices = ethereumPrices + (EthereumAsset.Eth to prices.ether())
            if (ethereum.size > 1) ethereumPrices = ethereumPrices + prices.ethereumTokens()
            ethereumPricedAt = System.currentTimeMillis()
        } catch (_: IOException) {
        }
    }

    private suspend fun refreshRate() {
        val source = lend?.takeIf { Glassy.on } ?: return
        val now = System.currentTimeMillis()
        if (now - ratedAt >= PRICE_AGE) try {
            rate = source.rate()
            ratedAt = now
        } catch (_: IOException) {
        }
        if (lent.amount.signum() > 0 && now - earnedAt >= PRICE_AGE) try {
            earned = source.earned(address)
            earnedAt = now
        } catch (_: IOException) {
        }
    }

    private fun amounts(list: List<Holding>): Map<String, BigInteger> = list.associate { it.id to it.amount }

    private suspend fun loadNewest(holdings: List<Holding>) {
        try {
            val accounts = holdings.filter { it.mint != null }.sortedByDescending { infos[it.mint]?.verified == true }.flatMap { it.accounts }.map { it.address }.take(TOKEN_ACCOUNTS)
            val source = History(rpc, address, accounts, known)
            val newest = source.next()
            val old = entries.orEmpty()
            val signatures = old.map { it.signature }.toSet()
            if (newest.any { it.signature in signatures }) {
                entries = (newest.filter { it.signature !in signatures } + old).sortedByDescending { it.time ?: Long.MAX_VALUE }
            } else {
                entries = newest
                history = source
                olderAvailable = !source.finished
            }
            historyFailed = false
            solanaDue = false
            describe(newest.flatMap { it.mints }.filterNotNull())
        } catch (_: IOException) {
            historyFailed = true
        }
    }

    private suspend fun describe(mints: List<String>) {
        val stale = System.currentTimeMillis() - pricedAt > PRICE_AGE
        val wanted = mints.distinct().filter { it !in unlisted && (stale || it !in infos) }
        if (wanted.isEmpty()) return
        try {
            val answer = prices.tokens(wanted)
            infos.putAll(answer)
            unlisted += wanted.filter { it !in answer }
            if (stale && Holding.SOL_MINT in wanted) pricedAt = System.currentTimeMillis()
        } catch (_: IOException) {
        }
    }

    private companion object {
        val ORDER = listOf(Chain.Solana, Chain.Bitcoin, Chain.Ethereum, Chain.Litecoin)
        const val REFRESH = 15_000L
        const val PRICE_AGE = 60_000L
        const val CHART_AGE = 300_000L
        const val HOUR_AGE = 50_000L
        const val CHARTED = 5
        const val TOKEN_ACCOUNTS = 6
        const val HISTORY_TRIES = 3
    }
}
