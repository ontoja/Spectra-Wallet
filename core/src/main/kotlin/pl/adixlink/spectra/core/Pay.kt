package pl.adixlink.spectra.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.net.URI
import java.net.URISyntaxException
import java.time.Instant
import java.time.format.DateTimeParseException

sealed interface PayRefusal {
    data object NotAPayment : PayRefusal
    data object UnknownPage : PayRefusal
    data class OtherNetwork(val test: Boolean) : PayRefusal
    data object NeedsUpdate : PayRefusal
    data object NotFound : PayRefusal
    data object AlreadyPaid : PayRefusal
    data object Ended : PayRefusal
    data object NoCoin : PayRefusal
    data object Suspicious : PayRefusal
}

class PayRefused(val refusal: PayRefusal) : Exception(refusal.toString())

class PayLink internal constructor(private val origin: String, val host: String, internal val path: String) {
    val url: String get() = origin + path
    internal val reusable: Boolean get() = path.startsWith("/l/")
    internal val nearby: Boolean
        get() {
            val name = host.substringBefore(':')
            if (!origin.startsWith("http://") || name == "localhost" || name.startsWith("127.")) return false
            return '.' !in name || name.endsWith(".local") || name.all { it.isDigit() || it == '.' }
        }

    internal fun api(path: String = this.path) = "$origin/api$path"
    internal fun at(path: String) = origin + path
    internal fun payment(id: String) = PayLink(origin, host, "/pay/$id")
}

class PayCoin(val id: String, val chain: Chain, val mint: String?, val name: String, val symbol: String, val decimals: Int, internal val network: String) {
    val listing: String? get() = if (chain != Chain.Solana) null else if (mint == null) Holding.SOL_MINT else USDC_LIVE

    companion object {
        private const val USDC_LIVE = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        private const val USDC_TEST = "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"

        fun accepted(test: Boolean): List<PayCoin> {
            val solana = if (test) "solana:EtWTRABZaYq6iMfeYKouRu166VU2xqa1" else "solana:5eykt4UsFv8P8NJdTREpY1vzqKqZKvdp"
            return listOf(
                PayCoin("solana:usdc", Chain.Solana, if (test) USDC_TEST else USDC_LIVE, "USD Coin", "USDC", 6, solana),
                PayCoin("solana:sol", Chain.Solana, null, "Solana", Holding.SOL, Holding.SOL_DECIMALS, solana),
                PayCoin("ethereum:eth", Chain.Ethereum, null, "Ethereum", Holding.ETH, Holding.ETH_DECIMALS, if (test) "eip155:560048" else "eip155:1"),
                PayCoin("litecoin:ltc", Chain.Litecoin, null, "Litecoin", Holding.LTC, Holding.LTC_DECIMALS, if (test) "bip122:4966625a4b2851d9fdee139e56211a0d" else "bip122:12a765e31ffd4059bada1e25190f6e98"),
                PayCoin("bitcoin:btc", Chain.Bitcoin, null, "Bitcoin", Holding.BTC, Holding.BTC_DECIMALS, if (test) "bip122:00000008819873e925422c1ff0f99f7c" else "bip122:000000000019d6689c085ae165831e93"),
            )
        }
    }
}

class PayOption(val coin: PayCoin, val estimate: BigInteger?) {
    val needed: BigInteger get() = estimate?.let { it + it / MARGIN } ?: BigInteger.ONE

    private companion object {
        val MARGIN: BigInteger = BigInteger.valueOf(100)
    }
}

data class PayTransfer(val coin: PayCoin, val to: String, val amount: BigInteger, val reference: String?)

class PayRequest(
    val link: PayLink,
    val store: String,
    val amount: String,
    val note: String?,
    val millisLeft: Long,
    val canPay: Boolean,
    val canChoose: Boolean,
    val paid: Boolean,
    val settled: Boolean,
    val options: List<PayOption>,
    val transfer: PayTransfer?,
    val signatures: List<String>,
    internal val logo: String?,
) {
    fun requireOpen(): PayRequest = if (canPay) this else throw PayRefused(if (paid) PayRefusal.AlreadyPaid else PayRefusal.Ended)
}

class Payments(private val http: Http, private val test: Boolean, private val hosts: Set<String>) {
    private val coins = PayCoin.accepted(test)

    val listings: List<String> get() = coins.mapNotNull { it.listing }

    fun link(text: String): PayLink {
        val uri = try {
            URI(text.trim())
        } catch (_: URISyntaxException) {
            refuse(PayRefusal.NotAPayment)
        }
        val path = uri.rawPath.orEmpty()
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http" || !PAYMENT.matches(path) && !REUSABLE.matches(path)) refuse(PayRefusal.NotAPayment)
        val name = uri.host?.lowercase()
        if (name == null || uri.rawUserInfo != null) refuse(PayRefusal.UnknownPage)
        val host = if (uri.port == -1) name else "$name:${uri.port}"
        val known = if (scheme == "https") host in hosts else test
        if (!known) refuse(PayRefusal.UnknownPage)
        return PayLink("$scheme://$host", host, path)
    }

    fun nearby(text: String): Boolean = try {
        link(text).nearby
    } catch (_: PayRefused) {
        false
    }

    suspend fun open(link: PayLink): PayRequest = ask(link) { if (link.reusable) http.post(link.api(), "") else http.get(link.api()) }

    suspend fun choose(request: PayRequest, coin: PayCoin): PayRequest {
        val link = request.link
        val answer = try {
            ask(link) { http.post(link.api(), buildJsonObject { put("asset_id", coin.id) }.toString()) }
        } catch (failure: HttpFailure) {
            if (failure.status == 400) refuse(PayRefusal.NoCoin)
            if (failure.status == 409) open(link) else throw failure
        }
        if (answer.requireOpen().transfer?.coin !== coin) refuse(PayRefusal.Suspicious)
        return answer
    }

    suspend fun logo(request: PayRequest): ByteArray? = request.logo?.let { http.bytes(request.link.at(it), LOGO_SIZE) }

    private suspend fun ask(link: PayLink, call: suspend () -> JsonElement): PayRequest = try {
        read(link, call())
    } catch (failure: HttpFailure) {
        if (failure.status == 404) refuse(PayRefusal.NotFound)
        throw failure
    }

    internal fun read(link: PayLink, json: JsonElement): PayRequest {
        if (json["object"].text != "pay_request") throw IOException("Unreadable answer")
        if (json["version"].long != 1L) refuse(PayRefusal.NeedsUpdate)
        val id = json["id"].text?.takeIf { PAYMENT.matches("/pay/$it") } ?: throw IOException("Unreadable answer")
        val payment = link.payment(id)
        if (!link.reusable && payment.path != link.path) refuse(PayRefusal.Suspicious)
        when (json["mode"].text) {
            "test" -> if (!test) refuse(PayRefusal.OtherNetwork(test = true))
            "live" -> if (test) refuse(PayRefusal.OtherNetwork(test = false))
            else -> throw IOException("Unreadable answer")
        }
        val currency = json["currency"].text?.takeIf(CURRENCY::matches) ?: throw IOException("Unreadable answer")
        val amount = json["amount"].text?.takeIf(AMOUNT::matches) ?: throw IOException("Unreadable answer")
        return PayRequest(
            link = payment,
            store = clean(json["merchant"]["name"].text, 60) ?: payment.host,
            amount = "${Format.plain(BigDecimal(amount))} $currency",
            note = clean(json["description"].text, 160),
            millisLeft = moment(json["expires_at"]) - moment(json["server_time"]),
            canPay = json["can_pay"].bool,
            canChoose = json["can_choose"].bool,
            paid = json["status"].text in PAID,
            settled = json["status"].text in SETTLED,
            options = coins.mapNotNull { coin ->
                json["options"].list.firstOrNull { describes(it, coin) }?.let { PayOption(coin, it["estimate"].text?.takeIf(ESTIMATE::matches)?.toBigDecimalOrNull()?.movePointRight(coin.decimals)?.setScale(0, RoundingMode.UP)?.toBigInteger()) }
            },
            transfer = json["transfer"]?.let(::transfer),
            signatures = json["transactions"].list.mapNotNull { it["hash"].text },
            logo = json["merchant"]["logo_path"].text?.takeIf(LOGO::matches),
        )
    }

    private fun describes(json: JsonElement, coin: PayCoin) =
        json["asset_id"].text == coin.id && json["chain"].text == coin.network && json["token"].text == coin.mint && json["decimals"].long == coin.decimals.toLong()

    private fun transfer(json: JsonElement): PayTransfer? {
        val coin = coins.firstOrNull { describes(json, it) } ?: return null
        val to = json["to"].text?.let { recipient(coin, it) }
        val reference = json["reference"].text?.takeIf(::isAddress)
        val amount = json["amount_atomic"].text?.takeIf(ATOMIC::matches)?.toBigInteger()?.takeIf { it.signum() > 0 && it.bitLength() < if (coin.chain == Chain.Ethereum) 97 else 63 }
        if (to == null || amount == null || reference == to || (reference == null) == (coin.chain == Chain.Solana)) refuse(PayRefusal.Suspicious)
        return PayTransfer(coin, to, amount, reference)
    }

    private fun recipient(coin: PayCoin, text: String): String? = when (coin.chain) {
        Chain.Solana -> text.takeIf(::isAddress)
        Chain.Bitcoin -> (BitcoinAddress.read(text, test) as? BitcoinTarget.Valid)?.address
        Chain.Litecoin -> (LitecoinAddress.read(text, test) as? LitecoinTarget.Valid)?.address
        Chain.Ethereum -> (EthereumAddress.read(text, if (test) 560048 else 1) as? EthereumTarget.Valid)?.address
    }

    private fun isAddress(text: String) = Base58.decode(text)?.size == Address.LENGTH

    private fun moment(json: JsonElement?): Long = try {
        Instant.parse(json.text.orEmpty()).toEpochMilli()
    } catch (failure: DateTimeParseException) {
        throw IOException("Unreadable answer", failure)
    }

    private fun refuse(refusal: PayRefusal): Nothing = throw PayRefused(refusal)

    private companion object {
        val PAYMENT = Regex("/pay/pay_[0-9A-Za-z]{24}")
        val REUSABLE = Regex("/l/lnk_[0-9A-Za-z]{24}")
        val LOGO = Regex("/api/[0-9A-Za-z_/-]{1,200}")
        val CURRENCY = Regex("[A-Z]{3}")
        val AMOUNT = Regex("[0-9]{1,15}(\\.[0-9]{1,8})?")
        val ESTIMATE = Regex("[0-9]{1,15}(\\.[0-9]{1,18})?")
        val ATOMIC = Regex("[0-9]{1,30}")
        val SETTLED = setOf("paid", "overpaid", "paid_late")
        val PAID = SETTLED + "detected"
        const val LOGO_SIZE = 1_000_000
    }
}
