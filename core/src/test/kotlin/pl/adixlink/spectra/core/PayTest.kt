package pl.adixlink.spectra.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

class PayTest {
    private val id = "pay_Pb2EPP17fpJLlrHLFncqJlWW"
    private val page = "https://pay.example/pay/$id"
    private val devnet = "solana:EtWTRABZaYq6iMfeYKouRu166VU2xqa1"
    private val mainnet = "solana:5eykt4UsFv8P8NJdTREpY1vzqKqZKvdp"
    private val usdc = "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"
    private val shop = "3RFwn4tydRj3PQabTdyTkrjn5KjhGUnwGL1wiA5MmoLP"
    private val reference = "Hi2v1Rvg4SjGs6HaKYdwCdNBfYTwBdt7jn2XkhmiLf5Q"

    private fun coin(id: String, token: String?, decimals: Int, chain: String) = """"asset_id":"$id","symbol":"X","network":"solana","network_name":"N","chain":"$chain","token":${token?.let { "\"$it\"" }},"decimals":$decimals"""

    private fun transfer(id: String = "solana:usdc", token: String? = usdc, decimals: Int = 6, chain: String = devnet, to: String = shop, atomic: String = "21471757", mark: String = "\"$reference\"") =
        """{${coin(id, token, decimals, chain)},"to":"$to","amount":"21.471757","amount_atomic":"$atomic","reference":$mark,"uri":"solana:$to"}"""

    private fun answer(
        transfer: String = "null",
        token: String = usdc,
        chain: String = devnet,
        status: String = "pending",
        canPay: Boolean = true,
        version: Int = 1,
        mode: String = "test",
        store: String = "Nordic Coffee",
        logo: String = "/api/checkout/payments/$id/logo",
        payment: String = id,
        hashes: String = "",
    ) = """{"object":"pay_request","version":$version,"id":"$payment","mode":"$mode","status":"$status","merchant":{"name":"$store","logo_path":"$logo"},"amount":"1089.00","currency":"PLN",
        "description":"Order 1051, espresso beans","expires_at":"2026-12-17T20:24:54.800Z","server_time":"2026-12-17T20:10:17.036Z","can_pay":$canPay,"can_choose":$canPay,
        "options":[{${coin("solana:sol", null, 9, chain)},"estimate":"0.3717"},{${coin("base:usdc", "0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913", 6, "eip155:8453")},"estimate":"21.4"},{${coin("solana:usdc", token, 6, chain)},"estimate":"21.471757"}],
        "transfer":$transfer,"transactions":[$hashes]}"""

    private inner class Shop(val get: () -> String = { answer() }, val post: () -> String = { answer(transfer()) }, val failure: Int? = null) : Http {
        val calls = mutableListOf<String>()

        override suspend fun get(url: String): JsonElement {
            calls += "GET $url"
            return Json.parseToJsonElement(get())
        }

        override suspend fun post(url: String, body: String): JsonElement {
            calls += "POST $url $body"
            if (failure != null) throw HttpFailure(failure)
            return Json.parseToJsonElement(post())
        }
    }

    private fun payments(http: Http = Shop(), test: Boolean = true) = Payments(http, test, setOf("pay.example", "pay.example:8443"))

    private fun refusal(work: suspend () -> Any?): PayRefusal {
        try {
            runBlocking { work() }
        } catch (refused: PayRefused) {
            return refused.refusal
        }
        fail("Nothing was refused")
        error("")
    }

    @Test
    fun opensOnlyKnownPaymentPages() {
        val payments = payments()
        assertEquals(page, payments.link(" $page?x=1#no-spectra\n").url)
        assertEquals("pay.example:8443", payments.link("https://PAY.example:8443/pay/$id").host)
        assertEquals("http://localhost:3000/l/lnk_Pb2EPP17fpJLlrHLFncqJlWW", payments.link("http://localhost:3000/l/lnk_Pb2EPP17fpJLlrHLFncqJlWW").url)
        listOf(
            "https://evil.example/pay/$id", "https://pay.example.evil.com/pay/$id", "https://pay.example@evil.com/pay/$id", "https://evil.com@pay.example/pay/$id",
            "http://pay.example@evil.com/pay/$id", "https://pay.example:444/pay/$id", "https://localhost/pay/$id", "https:///pay/$id", "http:///pay/$id",
        ).forEach { assertEquals(it, PayRefusal.UnknownPage, refusal { payments.link(it) }) }
        listOf(
            "", "hello", shop, "solana:$shop?amount=1", "javascript:alert(1)", "file:///pay/$id", "https://pay.example/", "https://pay.example/pay/$id/x", "https://pay.example/x/../pay/$id",
            "https://pay.example/pay/pay_short", "https://pay.example/pay/%70ay_Pb2EPP17fpJLlrHLFncqJlWW", "https://pay.example/login?next=/pay/$id",
        ).forEach { assertEquals(it, PayRefusal.NotAPayment, refusal { payments.link(it) }) }
        listOf("http://localhost:3000", "http://192.168.1.20:3000", "http://100.64.0.5", "http://shop.example:8080").forEach { origin ->
            assertEquals("$origin/pay/$id", payments.link("$origin/pay/$id").url)
            assertEquals(origin, PayRefusal.UnknownPage, refusal { payments(test = false).link("$origin/pay/$id") })
        }
        assertEquals(PayRefusal.UnknownPage, refusal { payments(test = false).link("http://pay.example/pay/$id") })
    }

    @Test
    fun knowsWhenAStoreIsOnTheSameNetwork() {
        val payments = payments()
        listOf("http://192.168.0.123:3000", "http://10.0.0.4", "http://mac.local:3000", "http://mac:3000").forEach { assertTrue(it, payments.nearby("$it/pay/$id")) }
        listOf("http://localhost:3000", "http://127.0.0.1:3000", "http://shop.example", "https://pay.example", "https://192.168.0.123").forEach { assertFalse(it, payments.nearby("$it/pay/$id")) }
        assertFalse(payments(test = false).nearby("http://192.168.0.123:3000/pay/$id"))
    }

    @Test
    fun readsAndChoosesLikeTheRealService() = runBlocking {
        val http = Shop()
        val payments = payments(http)
        val request = payments.open(payments.link(page))
        assertEquals("Nordic Coffee", request.store)
        assertEquals("1,089.00 PLN", request.amount)
        assertEquals("Order 1051, espresso beans", request.note)
        assertEquals(877_764L, request.millisLeft)
        assertEquals(listOf("USDC" to 21_471_757L, "SOL" to 371_700_000L), request.options.map { it.coin.symbol to it.estimate?.toLong() })
        assertEquals(21_686_474L, request.options.first().needed.toLong())
        assertNull(request.transfer)
        val chosen = checkNotNull(payments.choose(request, request.options.first().coin).transfer)
        assertEquals(shop, chosen.to)
        assertEquals(BigInteger.valueOf(21_471_757), chosen.amount)
        assertEquals(reference, chosen.reference)
        assertEquals(chosen, payments.choose(request, request.options.first().coin).transfer)
        assertEquals(listOf("GET https://pay.example/api/pay/$id", "POST https://pay.example/api/pay/$id {\"asset_id\":\"solana:usdc\"}"), http.calls.take(2))
    }

    @Test
    fun aReusableLinkBecomesOnePayment() = runBlocking {
        val http = Shop(post = { answer() })
        val payments = payments(http)
        val request = payments.open(payments.link("https://pay.example/l/lnk_Pb2EPP17fpJLlrHLFncqJlWW"))
        assertEquals(page, request.link.url)
        payments.open(request.link)
        assertEquals(listOf("POST https://pay.example/api/l/lnk_Pb2EPP17fpJLlrHLFncqJlWW ", "GET https://pay.example/api/pay/$id"), http.calls)
    }

    private fun opened(answer: String, test: Boolean = true): PayRefusal = payments(Shop(get = { answer }), test).let { refusal { it.open(it.link(page)).requireOpen() } }

    @Test
    fun explainsPaymentsThatCantBePaid() {
        assertEquals(PayRefusal.AlreadyPaid, opened(answer(status = "detected", canPay = false)))
        assertEquals(PayRefusal.AlreadyPaid, opened(answer(status = "paid", canPay = false)))
        assertEquals(PayRefusal.Ended, opened(answer(status = "expired", canPay = false)))
        assertEquals(PayRefusal.Ended, opened(answer(status = "canceled", canPay = false)))
        assertEquals(PayRefusal.NeedsUpdate, opened(answer(version = 2)))
        assertEquals(PayRefusal.OtherNetwork(test = false), opened(answer(mode = "live")))
        assertEquals(PayRefusal.OtherNetwork(test = true), opened(answer(), test = false))
        assertEquals(PayRefusal.Suspicious, opened(answer(payment = "pay_aaaaaaaaaaaaaaaaaaaaaaaa")))
    }

    @Test
    fun refusesALyingServer() = runBlocking {
        fun chosen(transfer: String): PayRefusal {
            val payments = payments(Shop(post = { answer(transfer) }))
            return refusal { payments.open(payments.link(page)).let { payments.choose(it, it.options.first().coin) } }
        }
        listOf(
            "null",
            transfer(id = "solana:sol", token = null, decimals = 9),
            transfer(token = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"),
            transfer(token = shop),
            transfer(token = null),
            transfer(decimals = 9),
            transfer(chain = mainnet),
            transfer(to = "0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913"),
            transfer(atomic = "0"),
            transfer(atomic = "-5"),
            transfer(atomic = "21.5"),
            transfer(atomic = "99999999999999999999"),
            transfer(mark = "null"),
            transfer(mark = "\"$shop\""),
        ).forEach { assertEquals(it, PayRefusal.Suspicious, chosen(it)) }
        val payments = payments()
        for (other in listOf(answer(chain = mainnet), answer(token = shop))) {
            val options = payments.read(payments.link(page), Json.parseToJsonElement(other)).options
            assertFalse(options.any { it.coin.symbol == "USDC" })
        }
        val odd = payments.read(payments.link(page), Json.parseToJsonElement(answer(store = "Nordic\\u202e Coffee\\n", logo = "//evil.example/logo")))
        assertEquals("Nordic Coffee", odd.store)
        assertNull(payments.logo(odd))
    }

    @Test
    fun readsBitcoinLitecoinAndEther() {
        val signet = "bip122:00000008819873e925422c1ff0f99f7c"
        val litecoin = "bip122:4966625a4b2851d9fdee139e56211a0d"
        val hoodi = "eip155:560048"
        val btc = Bech32.segwit("tb", 0, ByteArray(20) { 7 })
        val ltc = Bech32.segwit("tltc", 0, ByteArray(20) { 7 })
        val eth = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        val payments = payments()
        fun read(transfer: String) = payments.read(payments.link(page), Json.parseToJsonElement(answer(transfer))).transfer
        fun coin(id: String, decimals: Int, chain: String, to: String, atomic: String, mark: String = "null", token: String? = null) = transfer(id, token, decimals, chain, to, atomic, mark)
        listOf(
            Triple(coin("bitcoin:btc", 8, signet, btc, "33171"), Chain.Bitcoin, btc),
            Triple(coin("litecoin:ltc", 8, litecoin, ltc, "35705178"), Chain.Litecoin, ltc),
            Triple(coin("ethereum:eth", 18, hoodi, eth, "150000000000000000000"), Chain.Ethereum, eth),
        ).forEach { (text, chain, to) ->
            val found = checkNotNull(read(text))
            assertEquals(chain, found.coin.chain)
            assertEquals(to, found.to)
            assertNull(found.reference)
        }
        listOf(
            coin("bitcoin:btc", 8, signet, "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", "33171"),
            coin("bitcoin:btc", 8, signet, ltc, "33171"),
            coin("litecoin:ltc", 8, litecoin, btc, "33171"),
            coin("bitcoin:btc", 8, signet, btc, "33171", "\"$reference\""),
            coin("bitcoin:btc", 8, signet, btc, "9999999999999999999"),
            coin("ethereum:eth", 18, hoodi, eth.replace("EfF", "eFF"), "1000"),
            coin("ethereum:eth", 18, hoodi, shop, "1000"),
        ).forEach { assertEquals(it, PayRefusal.Suspicious, refusal { read(it) }) }
        listOf(
            coin("bitcoin:btc", 8, "bip122:000000000019d6689c085ae165831e93", btc, "33171"),
            coin("bitcoin:btc", 9, signet, btc, "33171"),
            coin("ethereum:eth", 18, "eip155:1", eth, "1000"),
            coin("ethereum:eth", 18, hoodi, eth, "1000", token = eth),
        ).forEach { assertNull(it, read(it)) }
    }

    @Test
    fun noticesWhenTheStoreChangesThePayment() = runBlocking {
        val payments = payments()
        val link = payments.link(page)
        fun read(transfer: String) = payments.read(link, Json.parseToJsonElement(answer(transfer))).transfer
        assertEquals(read(transfer()), read(transfer()))
        listOf(transfer(to = usdc), transfer(atomic = "21471758"), transfer(mark = "\"$usdc\""), transfer(id = "solana:sol", token = null, decimals = 9), "null").forEach { assertNotEquals(read(transfer()), read(it)) }
    }

    @Test
    fun translatesServiceErrors() {
        fun choosing(status: Int, after: String = answer()): suspend () -> Any? {
            var first = true
            val payments = payments(Shop(get = { if (first) answer().also { first = false } else after }, failure = status))
            return { payments.open(payments.link(page)).let { payments.choose(it, it.options.first().coin) } }
        }
        assertEquals(PayRefusal.NoCoin, refusal(choosing(400)))
        assertEquals(PayRefusal.NotFound, refusal(choosing(404)))
        assertEquals(PayRefusal.AlreadyPaid, refusal(choosing(409, answer(status = "detected", canPay = false))))
        try {
            runBlocking { choosing(503)() }
            fail()
        } catch (_: IOException) {
        }
    }

    private val key = ByteArray(32) { 3 }
    private val me = Base58.encode(SolanaKeys.publicKey(key))

    private fun takes(balance: Long, gone: Long, arrives: Long): Boolean = runBlocking {
        fun account(lamports: Long) = """{"owner":"${Programs.SYSTEM}","lamports":$lamports,"data":["","base64"]}"""
        val rpc = SolanaRpc("", FakeHttp { method, params ->
            when (method) {
                "getAccountInfo" -> """"result":{"value":{"owner":"${Programs.SYSTEM}","lamports":1000}}"""
                "getMinimumBalanceForRentExemption" -> "\"result\":329600"
                "getMultipleAccounts" -> """"result":{"value":[${params.list.first().list.joinToString(",") { if (it.text == me) account(balance) else account(1000) }}]}"""
                "simulateTransaction" -> {
                    val asked = params.list[1]["accounts"]["addresses"].list.map { it.text }
                    """"result":{"value":{"err":null,"unitsConsumed":450,"accounts":[${asked.joinToString(",") { if (it == me) account(balance - gone) else account(1000 + arrives) }}]}}"""
                }
                else -> error(method)
            }
        })
        val transfers = Transfers(rpc)
        val ready = transfers.plan(me, shop, Holding.sol(BigInteger.valueOf(balance)), BigInteger.valueOf(500_000_000), balance, FeeRate(10_000), reference) as PlanResult.Ready
        assertEquals(5_005L, ready.plan.fee)
        transfers.takesOnly(ready.plan)
    }

    @Test
    fun paysOnlyWhenNothingElseLeavesTheWallet() {
        assertTrue(takes(1_000_000_000, 500_005_005, 500_000_000))
        assertFalse(takes(1_000_000_000, 500_005_006, 500_000_000))
        assertFalse(takes(1_000_000_000, 600_005_005, 500_000_000))
        assertFalse(takes(1_000_000_000, 500_005_005, 499_999_999))
    }

    @Test
    fun readsCodes() {
        val code = QRCodeWriter().encode(page, BarcodeFormat.QR_CODE, 300, 300)
        for (dark in listOf(20, 230)) {
            val stride = 704
            val light = ByteArray(stride * 480) { (250 - dark).toByte() }
            for (y in 0 until 300) for (x in 0 until 300) light[(y + 90) * stride + x + 170] = (if (code[x, y]) dark else 250 - dark).toByte()
            assertEquals(page, Qr.read(light, stride, 640, 480))
        }
        assertNull(Qr.read(ByteArray(640 * 480), 640, 640, 480))
    }
}
