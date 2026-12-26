package pl.adixlink.spectra.core

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.put
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URLEncoder
import java.time.Instant

enum class Chain { Solana, Bitcoin, Litecoin, Ethereum }

class TokenInfo(val name: String, val symbol: String, val price: Double?, val change: Double?, val verified: Boolean, val liquidity: Double = 0.0, val icon: String? = null, val cap: Double? = null, val volume: Double? = null)

class Listing(val coin: Holding, val topHolders: Double?, val launches: Long?, val created: Long?, val flagged: Boolean = false)

class TokenAccount(val address: String, val amount: BigInteger, val space: Int)

class Holding(
    val mint: String?,
    val program: String,
    val decimals: Int,
    val amount: BigInteger,
    val accounts: List<TokenAccount> = emptyList(),
    val info: TokenInfo? = null,
    val chain: Chain = Chain.Solana,
) {
    val bitcoin: Boolean get() = chain == Chain.Bitcoin
    val litecoin: Boolean get() = chain == Chain.Litecoin
    val ethereum: Boolean get() = chain == Chain.Ethereum
    val solana: Boolean get() = chain == Chain.Solana
    val id: String get() = mint ?: chain.coin
    val name: String get() = if (mint == null) chain.name else info?.name ?: "Unknown token"
    val symbol: String get() = if (mint == null) chain.coin else info?.symbol ?: Address.short(mint)
    val units: Double get() = BigDecimal(amount, decimals).toDouble()
    val price: Double? get() = info?.price
    val trusted: Boolean get() = mint == null || info?.verified == true
    val value: Double? get() = price?.let { it * units }?.takeIf { trusted || it <= (info?.liquidity ?: 0.0) }

    fun with(info: TokenInfo?) = Holding(mint, program, decimals, amount, accounts, info, chain)

    companion object {
        const val SOL = "SOL"
        const val SOL_DECIMALS = 9
        const val SOL_MINT = "So11111111111111111111111111111111111111112"
        const val BTC = "BTC"
        const val BTC_DECIMALS = 8
        const val LTC = "LTC"
        const val LTC_DECIMALS = 8
        const val ETH = "ETH"
        const val ETH_DECIMALS = 18

        private val Chain.coin: String
            get() = when (this) {
                Chain.Solana -> SOL
                Chain.Bitcoin -> BTC
                Chain.Litecoin -> LTC
                Chain.Ethereum -> ETH
            }

        fun eth(asset: EthereumAsset, units: BigInteger, test: Boolean, price: Double? = null, change: Double? = null) =
            Holding(asset.contract(test), "", asset.decimals, units, info = TokenInfo(asset.title, asset.symbol, price, change, verified = true), chain = Chain.Ethereum)

        fun btc(satoshis: BigInteger, info: TokenInfo? = null) = Holding(null, "", BTC_DECIMALS, satoshis, info = info, chain = Chain.Bitcoin)

        fun ltc(litoshis: BigInteger, info: TokenInfo? = null) = Holding(null, "", LTC_DECIMALS, litoshis, info = info, chain = Chain.Litecoin)

        fun sol(lamports: BigInteger, info: TokenInfo? = null) = Holding(null, Programs.SYSTEM, SOL_DECIMALS, lamports, info = info)
    }
}

class WalletReader(private val rpc: SolanaRpc) {
    suspend fun holdings(address: String): List<Holding> = coroutineScope {
        val lamports = async { rpc.value("getBalance", text(address), options()).long ?: 0 }
        val tokens = listOf(Programs.TOKEN, Programs.TOKEN_2022).map { program -> async { tokens(address, program) } }
        listOf(Holding.sol(BigInteger.valueOf(lamports.await()))) + tokens.flatMap { it.await() }
    }

    private suspend fun tokens(owner: String, program: String): List<Holding> {
        val filter = kotlinx.serialization.json.buildJsonObject { put("programId", program) }
        return rpc.value("getTokenAccountsByOwner", text(owner), filter, options { put("encoding", "jsonParsed") }).list
            .mapNotNull { entry ->
                val info = entry["account"]["data"]["parsed"]["info"]
                val amount = info["tokenAmount"]["amount"].text?.toBigIntegerOrNull() ?: return@mapNotNull null
                val decimals = info["tokenAmount"]["decimals"].long?.toInt() ?: return@mapNotNull null
                val mint = info["mint"].text ?: return@mapNotNull null
                val address = entry["pubkey"].text ?: return@mapNotNull null
                Triple(mint, decimals, TokenAccount(address, amount, entry["account"]["space"].long?.toInt() ?: 165))
            }
            .groupBy { it.first }
            .map { (mint, found) ->
                val accounts = found.map { it.third }.sortedByDescending { it.amount }
                Holding(mint, program, found.first().second, accounts.sumOf { it.amount }, accounts)
            }
            .filterNot { it.amount.signum() == 0 || (it.decimals == 0 && it.amount == BigInteger.ONE) }
    }
}

class Prices(private val http: Http) {
    private val pools = mutableMapOf<String, String>()

    suspend fun tokens(mints: List<String>): Map<String, TokenInfo> = listings(mints).mapNotNull { (mint, listing) -> listing.coin.info?.let { mint to it } }.toMap()

    suspend fun listings(mints: List<String>): Map<String, Listing> = mints.chunked(100).flatMap { part ->
        http.get("$TOKENS${part.joinToString(",")}").list.mapNotNull { listing(it) }.filter { it.first in part }
    }.toMap()

    suspend fun search(query: String): List<Holding> = http.get(TOKENS + URLEncoder.encode(query, "UTF-8")).list.mapNotNull { listing(it)?.second?.coin }
        .filter { it.mint != Holding.SOL_MINT && it.price != null && (it.trusted || (it.info?.liquidity ?: 0.0) >= WORTH_SHOWING) }
        .distinctBy { it.id }.sortedBy { !it.trusted }.take(MATCHES)

    private fun listing(token: JsonElement): Pair<String, Listing>? {
        val mint = token["id"].text?.takeIf { Address.read(it) == it } ?: return null
        val info = TokenInfo(
            name = clean(token["name"].text, 32) ?: "Unknown token",
            symbol = clean(token["symbol"].text, 12) ?: Address.short(mint),
            price = token["usdPrice"].double,
            change = token["stats24h"]["priceChange"].double,
            verified = token["isVerified"].bool,
            liquidity = token["liquidity"].double ?: 0.0,
            icon = token["icon"].text?.takeIf { it.startsWith("https://") && it.length <= 400 },
            cap = token["mcap"].double,
            volume = listOfNotNull(token["stats24h"]["buyVolume"].double, token["stats24h"]["sellVolume"].double).takeIf { it.isNotEmpty() }?.sum(),
        )
        val program = if (token["tokenProgram"].text == Programs.TOKEN_2022) Programs.TOKEN_2022 else Programs.TOKEN
        return mint to Listing(
            coin = Holding(mint, program, token["decimals"].long?.toInt() ?: 0, BigInteger.ZERO, info = info),
            topHolders = token["audit"]["topHoldersPercentage"].double,
            launches = token["audit"]["devMints"].long,
            created = (token["firstPool"]["createdAt"].text ?: token["createdAt"].text)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() },
            flagged = token["audit"]["isSus"] != null,
        )
    }

    suspend fun litecoin(): TokenInfo = ticker("Litecoin", Holding.LTC)

    suspend fun bitcoin(): TokenInfo = ticker("Bitcoin", Holding.BTC)

    private suspend fun ticker(name: String, symbol: String): TokenInfo {
        val ticker = http.get("https://data-api.binance.vision/api/v3/ticker/24hr?symbol=${symbol}USDT")
        val price = ticker["lastPrice"].double?.takeIf { it > 0 } ?: throw IOException("Unreadable answer")
        return TokenInfo(name, symbol, price, ticker["priceChangePercent"].double, verified = true)
    }

    suspend fun ether(): Pair<Double, Double?> {
        val ticker = http.get("https://data-api.binance.vision/api/v3/ticker/24hr?symbol=ETHUSDT")
        val price = ticker["lastPrice"].double?.takeIf { it > 0 } ?: throw IOException("Unreadable answer")
        return price to ticker["priceChangePercent"].double
    }

    suspend fun ethereumTokens(): Map<EthereumAsset, Pair<Double, Double?>> {
        val wanted = EthereumAsset.entries.filter { it != EthereumAsset.Eth }
        val answer = http.get("https://api.coingecko.com/api/v3/simple/price?ids=${wanted.joinToString(",") { it.gecko }}&vs_currencies=usd&include_24hr_change=true")
        return wanted.mapNotNull { asset -> answer[asset.gecko]["usd"].double?.takeIf { it > 0 }?.let { asset to (it to answer[asset.gecko]["usd_24h_change"].double) } }.toMap()
    }

    suspend fun history(mint: String?, range: Range, chain: Chain = Chain.Solana): List<PricePoint> {
        val coin = if (chain == Chain.Ethereum) EthereumAsset.of(mint).gecko else if (chain == Chain.Litecoin) "litecoin" else if (chain == Chain.Bitcoin) "bitcoin" else if (mint == null || mint == Holding.SOL_MINT) "solana" else "solana/contract/$mint"
        return http.get("https://api.coingecko.com/api/v3/coins/$coin/market_chart?vs_currency=usd&days=${range.days}")["prices"].list.mapNotNull { point ->
            val pair = point.list
            PricePoint(pair.getOrNull(0).double?.toLong() ?: return@mapNotNull null, pair.getOrNull(1).double ?: return@mapNotNull null)
        }
    }

    suspend fun candles(mint: String?, range: Range, price: Double?, chain: Chain = Chain.Solana): List<Candle> {
        val count = range.millis / range.step + 1
        if (chain == Chain.Ethereum && mint != null) return emptyList()
        if (mint == null || mint == Holding.SOL_MINT) {
            val step = when (range) {
                Range.Hour -> "1m"
                Range.Day -> "5m"
                Range.Week -> "1h"
                Range.Month -> "4h"
                Range.Year -> "1d"
            }
            val pair = when (chain) {
                Chain.Bitcoin -> "BTCUSDT"
                Chain.Litecoin -> "LTCUSDT"
                Chain.Ethereum -> "ETHUSDT"
                Chain.Solana -> "SOLUSDT"
            }
            return candles(http.get("https://data-api.binance.vision/api/v3/klines?symbol=$pair&interval=$step&limit=$count").list, 1)
        }
        val pool = pools[mint] ?: pool(mint, price)?.also { pools[mint] = it } ?: return emptyList()
        val step = when (range) {
            Range.Hour -> "minute?aggregate=1"
            Range.Day -> "minute?aggregate=5"
            Range.Week -> "hour?aggregate=1"
            Range.Month -> "hour?aggregate=4"
            Range.Year -> "day?aggregate=1"
        }
        return candles(http.get("$GECKO/pools/$pool/ohlcv/$step&limit=$count&currency=usd&token=$mint")["data"]["attributes"]["ohlcv_list"].list, 1000)
    }

    private fun candles(rows: List<JsonElement>, scale: Long): List<Candle> = rows.mapNotNull { row ->
        val values = row.list
        val time = values.getOrNull(0).long ?: return@mapNotNull null
        val prices = (1..4).map { values.getOrNull(it).double?.takeIf { price -> price > 0 } ?: return@mapNotNull null }
        Candle(time * scale, prices[0], prices[1], prices[2], prices[3])
    }.sortedBy { it.time }

    private suspend fun pool(mint: String, price: Double?): String? =
        http.get("$GECKO/tokens/$mint/pools?page=1")["data"].list.mapNotNull { pool ->
            val facts = pool["attributes"]
            val side = if (pool["relationships"]["base_token"]["data"]["id"].text == "solana_$mint") "base" else "quote"
            val here = facts["${side}_token_price_usd"].double ?: return@mapNotNull null
            val address = facts["address"].text?.takeIf { Address.read(it) != null } ?: return@mapNotNull null
            if (price != null && here / price !in 0.8..1.25) null else address to (facts["volume_usd"]["h24"].double ?: 0.0)
        }.maxByOrNull { it.second }?.first

    private companion object {
        const val TOKENS = "https://api.jup.ag/tokens/v2/search?query="
        const val WORTH_SHOWING = 10_000.0
        const val MATCHES = 12
        const val GECKO = "https://api.geckoterminal.com/api/v2/networks/solana"
    }
}
