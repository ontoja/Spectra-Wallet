package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.Instant

class NamesTest {
    private val vectors = Json.parseToJsonElement(File("../names/example/vectors.json").readText())
    private val record = vectors["record"] as JsonObject
    private val other = vectors["other"] as JsonObject
    private val key = ByteArray(32) { 1 }
    private val owner = record["owner"].text!!

    private class Site(val answer: (url: String, body: String?) -> String) : Http {
        val asked = mutableListOf<Pair<String, String?>>()

        private fun ask(url: String, body: String?): String {
            asked += url to body
            return answer(url, body)
        }

        override suspend fun get(url: String): JsonElement = error(url)
        override suspend fun post(url: String, body: String): JsonElement = Json.parseToJsonElement(ask(url, body))
        override suspend fun bytes(url: String, limit: Int): ByteArray = ask(url, null).toByteArray()
    }

    private fun names(http: Http) = Names(http, false, mapOf("spectra" to "https://names.test", "partner" to "https://partner.test"), clock = { Instant.parse("2026-12-26T10:00:00.9Z") })

    private fun find(answer: JsonElement, text: String = "@adix", known: KnownName? = null): NameRecord = runBlocking {
        val names = names(Site { _, _ -> answer.toString() })
        names.find(names.read(text)!!) { _, _ -> known }
    }

    private fun refusal(work: suspend () -> Unit): NameRefusal = try {
        runBlocking { work() }
        fail("Accepted").let { error("") }
    } catch (refused: NameRefused) {
        refused.refusal
    }

    private fun JsonObject.with(name: String, value: JsonElement) = JsonObject(this + (name to value))

    @Test
    fun readsTheSharedExample() {
        val found = find(record)
        assertEquals(vectors["message"].text, found.message())
        assertEquals(owner, found.on(Chain.Solana))
        assertEquals("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", found.on(Chain.Bitcoin))
        assertNull(found.on(Chain.Litecoin))
    }

    @Test
    fun signsLikeTheSharedExample() {
        val addresses = (record["addresses"] as JsonObject).mapValues { it.value.text!! }
        val made = NameRecord("adix", "spectra", "mainnet", owner, addresses, 3, "2026-12-26T10:00:00Z").signed(key)
        assertEquals(record["signature"].text, made.signature)
        assertEquals(record, made.json())
    }

    @Test
    fun everyChangedFieldIsRefused() {
        val changes = mapOf(
            "version" to JsonPrimitive(2),
            "nick" to JsonPrimitive("ad1x"),
            "wallet" to JsonPrimitive("partner"),
            "network" to JsonPrimitive("testnet"),
            "owner" to other["owner"]!!,
            "addresses" to other["addresses"]!!,
            "serial" to JsonPrimitive(4),
            "updated" to JsonPrimitive("2026-12-26T10:00:01Z"),
            "signature" to other["signature"]!!,
        )
        changes.forEach { (name, value) -> assertEquals(name, NameRefusal.Broken, refusal { find(record.with(name, value)) }) }
        val sneaky = JsonObject(mapOf("solana" to JsonPrimitive("$owner\nserial: 9")))
        assertEquals(NameRefusal.Broken, refusal { find(record.with("addresses", sneaky)) })
        assertEquals(NameRefusal.Broken, refusal { find(JsonPrimitive("adix")) })
    }

    @Test
    fun anotherOwnerOrAnOlderEntryIsRefused() {
        assertEquals(3, find(record, known = KnownName(owner, 3)).serial)
        assertEquals(NameRefusal.OtherOwner, refusal { find(other, known = KnownName(owner, 3)) })
        assertEquals(NameRefusal.Older, refusal { find(record, known = KnownName(owner, 4)) })
    }

    @Test
    fun readsNicksButNotAddresses() {
        val names = names(Site { _, _ -> "" })
        assertEquals("ola", names.read(" @Ola ")?.nick)
        assertEquals("partner", names.read("kuba@partner")?.wallet)
        listOf("", "@", "ab", "@@ola", "1ola", "ola@", "ola@partner@x", "żółw", "o la", owner, "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed").forEach { assertNull(it, names.read(it)) }
        assertEquals("@ola", names.title("ola", "spectra"))
        assertEquals("kuba@partner", names.title("kuba", "partner"))
    }

    @Test
    fun asksTheRightServer() {
        val site = Site { _, _ -> throw HttpFailure(404) }
        val names = names(site)
        assertEquals(NameRefusal.NotFound, refusal { names.find(names.read("kuba@partner")!!) })
        assertEquals("https://partner.test/v1/names/kuba?network=mainnet", site.asked.single().first)
        assertEquals(NameRefusal.UnknownWallet, refusal { names.find(names.read("kuba@nowhere")!!) })
        assertEquals(1, site.asked.size)
        listOf(410 to NameRefusal.Retired, 429 to NameRefusal.Busy).forEach { (status, wanted) ->
            assertEquals(wanted, refusal { names(Site { _, _ -> throw HttpFailure(status) }).let { it.find(it.read("ola")!!) } })
        }
    }

    @Test
    fun onlySafeServersAreUsed() {
        assertEquals(mapOf("spectra" to "https://a.test"), Names.servers("spectra=https://a.test/, partner=http://b.test, x, =https://c.test", false))
        assertEquals(setOf("spectra", "partner"), Names.servers("spectra=https://a.test,partner=http://b.test", true).keys)
        assertTrue(Names.servers("", false).isEmpty())
    }

    @Test
    fun takingANickSignsAllAddresses() {
        var kept: String? = null
        val site = Site { url, body ->
            if (url.endsWith("/v1/mine")) """{"serial":${if (kept == null) 6 else 7},"left":4,"record":$kept}""" else body!!.also { kept = it }
        }
        val own = runBlocking { names(site).claim("adix", owner, mapOf(Chain.Solana to owner, Chain.Ethereum to "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"), key) }
        assertEquals("adix", own.record?.nick)
        assertEquals(7L, own.record?.serial)
        assertEquals("2026-12-26T10:00:00Z", own.record?.updated)
        assertEquals("https://names.test/v1/names/adix", site.asked[1].first)
    }

    @Test
    fun aTakenNickIsReported() {
        val site = Site { url, _ -> if (url.endsWith("/v1/mine")) """{"serial":0,"left":5,"record":null}""" else throw HttpFailure(409) }
        assertEquals(NameRefusal.Taken, refusal { names(site).claim("adix", owner, mapOf(Chain.Solana to owner), key) })
    }
}
