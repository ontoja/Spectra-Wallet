package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LoginTest {
    private val id = "lgn_hKQD8ICe7uj5fCeftYpAj3bD"
    private val site = "http://192.168.0.5:3000"
    private val key = ByteArray(32) { 7 }

    private fun answer(origin: String = site, login: String = id, mode: String = "test", version: Int = 1, code: String = "32", asks: String = "") =
        """{"object":"login_request","version":$version,"mode":"$mode","id":"$login","origin":"$origin","code":"$code","nonce":"Hi2v1Rvg4SjGs6HaKYdwCdNB",
        "issued_at":"2026-12-22T14:00:00.000Z","expires_at":"2026-12-22T14:05:00.000Z","server_time":"2026-12-22T14:01:00.000Z"$asks}"""

    private val solana = "GmaDrppBC7P5ARKV8g3djiwP89vz1jLK23V2GBjuAEGB"
    private val old = "26jqWzkRVktRC3SxWb6w15Vh5rMgbxiz98XY1KywE144stFpoxugEnpZ69RoZYfr2SVhqeAXCUqyBcyCSbHnu6wZ"
    private val all = ""","asks_for":["bitcoin","litecoin","ethereum"]"""
    private val wallet = mapOf(
        Chain.Solana to solana,
        Chain.Bitcoin to "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx",
        Chain.Litecoin to "tltc1qw508d6qejxtdg4y5r3zarvary0c5xw7klfsuq0",
        Chain.Ethereum to "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
    )

    private fun approve(asks: String, owned: Map<Chain, String> = wallet): Pair<String, JsonElement> = runBlocking {
        val http = Site(answer(asks = asks))
        val logins = Logins(http, true, emptySet())
        val request = logins.open(logins.link("$site/login/$id")!!)
        val payouts = request.payouts(owned::get)
        logins.approve(request, solana, key, payouts)
        request.message(solana, payouts) to Json.parseToJsonElement(http.posts.single().second)
    }

    private fun signs(message: String, body: JsonElement) = assertEquals(Base58.encode(Transaction.sign(message.toByteArray(), key)), body["signature"].text)

    private class Site(val text: String, val failure: Int? = null) : Http {
        val posts = mutableListOf<Pair<String, String>>()

        override suspend fun get(url: String): JsonElement = if (failure != null) throw HttpFailure(failure) else Json.parseToJsonElement(text)

        override suspend fun post(url: String, body: String): JsonElement {
            posts += url to body
            return Json.parseToJsonElement("""{"ok":true}""")
        }
    }

    private fun refusal(work: suspend () -> Unit): LoginRefusal = try {
        runBlocking { work() }
        fail("Accepted").let { error("") }
    } catch (refused: LoginRefused) {
        refused.refusal
    }

    @Test
    fun `the signature matches the one the gateway makes`() = runBlocking {
        val http = Site(answer())
        val logins = Logins(http, true, emptySet())
        val request = logins.open(logins.link("$site/login/$id")!!)
        assertEquals("32", request.code)
        assertEquals(240_000L, request.millisLeft)
        val address = Base58.encode(SolanaKeys.publicKey(key))
        logins.approve(request, address, key)
        val (url, body) = http.posts.single()
        assertEquals("$site/api/login/$id", url)
        assertEquals("GmaDrppBC7P5ARKV8g3djiwP89vz1jLK23V2GBjuAEGB", Json.parseToJsonElement(body)["address"].text)
        assertEquals("26jqWzkRVktRC3SxWb6w15Vh5rMgbxiz98XY1KywE144stFpoxugEnpZ69RoZYfr2SVhqeAXCUqyBcyCSbHnu6wZ", Json.parseToJsonElement(body)["signature"].text)
    }

    @Test
    fun `payout addresses are signed the way the gateway checks them`() {
        val (message, body) = approve(all)
        assertTrue(message.endsWith("\nExpiration Time: 2026-12-22T14:05:00.000Z\nPayout addresses:\n- Bitcoin: tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx\n- Litecoin: tltc1qw508d6qejxtdg4y5r3zarvary0c5xw7klfsuq0\n- Ethereum: 0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"))
        assertEquals("2UoGkLFFkE6bikFqyGLn3UzJkMGoztfKEwozVuAgqm9PDTV3gJuuzdc6kCke4EwS1a5NVSPd4kcD4LpCveG4wSyT", body["signature"].text)
        assertEquals(Json.parseToJsonElement("""{"bitcoin":"tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx","litecoin":"tltc1qw508d6qejxtdg4y5r3zarvary0c5xw7klfsuq0","ethereum":"0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"}"""), body["addresses"])
    }

    @Test
    fun `nothing is added when the page asks for nothing`() {
        listOf("", ""","asks_for":[]""", ""","asks_for":null""", ""","asks_for":["solana","dogecoin"]""").forEach { asks ->
            val (message, body) = approve(asks)
            assertTrue(message.endsWith("\nExpiration Time: 2026-12-22T14:05:00.000Z"))
            assertEquals(old, body["signature"].text)
            assertEquals(setOf("address", "signature"), body.jsonObject.keys)
        }
    }

    @Test
    fun `missing networks are left out and the order never changes`() {
        val (message, body) = approve(all, wallet - Chain.Litecoin)
        assertTrue(message.endsWith("Z\nPayout addresses:\n- Bitcoin: ${wallet[Chain.Bitcoin]}\n- Ethereum: ${wallet[Chain.Ethereum]}"))
        assertEquals(setOf("bitcoin", "ethereum"), body["addresses"]!!.jsonObject.keys)
        signs(message, body)

        val (mixed, partial) = approve(""","asks_for":["ethereum","solana","dogecoin","bitcoin","ethereum",7]""")
        assertEquals(message, mixed)
        assertEquals(body, partial)

        val (bare, none) = approve(all, mapOf(Chain.Solana to solana))
        assertTrue("Payout" !in bare)
        assertEquals(old, none["signature"].text)
        assertNull(none["addresses"])
    }

    @Test
    fun `only known pages can ask`() {
        val test = Logins(Site(""), true, setOf("pay.example"))
        val live = Logins(Site(""), false, setOf("pay.example"))
        assertEquals("pay.example", live.link("https://pay.example/login/$id")!!.host)
        assertNull(live.link("https://pay.example/pay/pay_Pb2EPP17fpJLlrHLFncqJlWW"))
        assertNull(live.link("not a link"))
        assertEquals(LoginRefusal.UnknownPage, refusal { live.link("$site/login/$id") })
        assertEquals(LoginRefusal.UnknownPage, refusal { test.link("https://evil.example/login/$id") })
        assertEquals(LoginRefusal.UnknownPage, refusal { live.link("https://pay.example@evil.example/login/$id") })
        assertTrue(test.link("$site/login/$id")!!.nearby)
    }

    @Test
    fun `a page that answers for someone else is refused`() {
        fun open(text: String, failure: Int? = null) = refusal { Logins(Site(text, failure), true, emptySet()).run { open(link("$site/login/$id")!!) } }
        assertEquals(LoginRefusal.Suspicious, open(answer(origin = "https://bank.example")))
        assertEquals(LoginRefusal.Suspicious, open(answer(login = "lgn_aaaaaaaaaaaaaaaaaaaaaaaa")))
        assertEquals(LoginRefusal.Suspicious, open(answer(code = "32\\nTransfer")))
        assertEquals(LoginRefusal.OtherNetwork, open(answer(mode = "live")))
        assertEquals(LoginRefusal.NeedsUpdate, open(answer(version = 2)))
        assertEquals(LoginRefusal.Ended, open("", 404))
        assertEquals(LoginRefusal.Ended, open("", 409))
    }
}
