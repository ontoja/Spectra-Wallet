package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Base58
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.LitecoinClient
import pl.adixlink.spectra.core.LitecoinNetwork
import pl.adixlink.spectra.core.NameRecord
import pl.adixlink.spectra.core.Names
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.core.SolanaKeys
import pl.adixlink.spectra.ui.SpectraApp
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class NickTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val servers = "spectra=https://names.test,partner=https://partner.test"
    private val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    private val litecoin = "tltc1qw508d6qejxtdg4y5r3zarvary0c5xw7klfsuq0"
    private val ether = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"

    private fun person(seed: Int, nick: String, wallet: String = "spectra", serial: Long = 1): NameRecord {
        val key = ByteArray(32) { seed.toByte() }
        val owner = Base58.encode(SolanaKeys.publicKey(key))
        return NameRecord(nick, wallet, "testnet", owner, mapOf("solana" to owner, "litecoin" to litecoin, "ethereum" to ether), serial, "2026-12-26T10:00:00Z").signed(key)
    }

    private val ola = person(3, "ola")
    private val kuba = person(4, "kuba", "partner")

    private val network = object : Http {
        val people = ConcurrentHashMap(mapOf("names.test/ola" to ola.json().toString(), "partner.test/kuba" to kuba.json().toString()))
        val sent = CopyOnWriteArrayList<String>()
        @Volatile var owner = ""
        @Volatile var mine: String? = null
        @Volatile var serial = 0L
        @Volatile var down = false

        override suspend fun bytes(url: String, limit: Int): ByteArray {
            if (down) throw IOException()
            val key = url.removePrefix("https://").replace("/v1/names/", "/").substringBefore('?')
            return (people[key] ?: throw HttpFailure(404)).toByteArray()
        }

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            if ("tokens/v2" in url) """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true,"stats24h":{"priceChange":2.5}}]"""
            else """{"prices":[[1,40],[2,45]]}""",
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("names.test" in url) return named(url, body)
            if ("\"method\":\"eth_" in body) throw IOException()
            val request = Json.parseToJsonElement(body).jsonObject
            val answer = when (request.getValue("method").jsonPrimitive.content) {
                "getBalance" -> """{"value":${2_000_000_000L - sent.size * 500_005_000L}}""".also { owner = request.getValue("params").jsonArray[0].jsonPrimitive.content }
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress" -> sent.mapIndexed { i, _ -> """{"signature":"${signature(i)}","slot":${1000 + i}}""" }.reversed().toString()
                "getTransaction" -> {
                    val index = sent.indices.first { signature(it) == request.getValue("params").jsonArray[0].jsonPrimitive.content }
                    """{"blockTime":${System.currentTimeMillis() / 1000},"meta":{"err":null,"fee":5000,"preBalances":[2000000000,1000000000,1],"postBalances":[1499995000,1500000000,1],"preTokenBalances":[],"postTokenBalances":[],"innerInstructions":[]},
                    "transaction":{"message":{"accountKeys":[{"pubkey":"$owner","signer":true},{"pubkey":"${sent[index]}","signer":false},{"pubkey":"${Programs.SYSTEM}","signer":false}],
                    "instructions":[{"program":"system","programId":"${Programs.SYSTEM}","parsed":{"type":"transfer","info":{"source":"$owner","destination":"${sent[index]}","lamports":500000000}}}]}}}"""
                }
                "getRecentPrioritizationFees" -> "[]"
                "getAccountInfo" -> """{"value":null}"""
                "getMinimumBalanceForRentExemption" -> "329600"
                "simulateTransaction" -> """{"value":{"err":null,"unitsConsumed":450,"accounts":[{"lamports":500000000}]}}"""
                "getLatestBlockhash" -> """{"value":{"blockhash":"$bonk","lastValidBlockHeight":100}}"""
                "sendTransaction" -> "\"x\"".also { sent += target }
                "getSignatureStatuses" -> """{"value":[{"confirmationStatus":"confirmed","err":null}]}"""
                else -> throw IOException()
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }

        @Volatile var target = ""

        private fun signature(index: Int) = Base58.encode(ByteArray(64) { (index + 1).toByte() })

        private fun named(url: String, body: String): JsonElement {
            if (down) throw IOException()
            when {
                url.endsWith("/v1/mine") -> Unit
                url.endsWith("/v1/remove") -> {
                    mine = null
                    serial++
                }
                else -> {
                    val nick = url.substringAfterLast('/')
                    if (people.containsKey("names.test/$nick")) throw HttpFailure(409)
                    mine = body
                    serial = Json.parseToJsonElement(body).jsonObject.getValue("serial").jsonPrimitive.content.toLong()
                }
            }
            return Json.parseToJsonElement("""{"serial":$serial,"left":4,"names":[],"record":$mine}""")
        }
    }

    private fun waitFor(text: String, part: Boolean = false) = try {
        rule.waitUntil(20_000) { rule.onAllNodesWithText(text, substring = part).fetchSemanticsNodes().isNotEmpty() }
    } catch (timeout: ComposeTimeoutException) {
        val seen = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString() }
        throw AssertionError("No \"$text\" in $seen", timeout)
    }

    private fun tap(text: String) {
        waitFor(text)
        rule.onAllNodesWithText(text).onLast().performClick()
    }

    private fun key(text: String) = rule.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()

    private fun hold(button: String, done: String) {
        waitFor(button)
        rule.onNodeWithText(button).performTouchInput { down(center) }
        waitFor(done, part = true)
        rule.onRoot().performTouchInput { up() }
    }

    private fun shot(name: String) {
        Thread.sleep(700)
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        java.io.File(rule.activity.getExternalFilesDir(null), "$name.png").outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun start(glass: Boolean): AppModel {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network, testNetwork = true, nameServers = servers)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
            model.chooseLook(glass)
        }
        rule.setContent { SpectraApp(model) }
        rule.waitUntil(20_000) { model.screen == Screen.OfferFingerprint || model.screen == Screen.Nick(true) }
        rule.runOnUiThread { if (model.screen == Screen.OfferFingerprint) model.skipFingerprint() }
        waitFor("Pick your nick")
        return model
    }

    private fun type(text: String) {
        rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription("Nick or Solana address").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Nick or Solana address").performTextReplacement(text)
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    private fun sendsByNick(glass: Boolean) {
        val look = if (glass) "n" else "o"
        val model = start(glass)
        shot("${look}1")
        rule.onNodeWithContentDescription("Your nick").performTextInput("Ola")
        waitFor("@ola is taken.")
        rule.onNodeWithContentDescription("Your nick").performTextReplacement("adix")
        waitFor("Free to take")
        shot("${look}2")
        tap("Take @adix")
        rule.waitUntil(20_000) { model.screen == Screen.Wallet }
        val record = Json.parseToJsonElement(network.mine!!).jsonObject
        assertEquals(setOf("solana", "bitcoin", "ethereum", "litecoin"), record.getValue("addresses").jsonObject.keys)
        assertEquals(model.session!!.address, record.getValue("owner").jsonPrimitive.content)
        waitFor("$100.00")

        rule.runOnUiThread { model.openReceive() }
        waitFor("@adix")
        shot("${look}3")
        rule.runOnUiThread { model.openReceive(Chain.Solana) }
        waitFor("Share @adix")
        shot("${look}4")
        rule.runOnUiThread { model.back(); model.back(); model.openSend() }

        type("nobody")
        waitFor("Nobody has the nick @nobody.")
        shot("${look}5")
        type("kuba@partner")
        waitFor("${Address.short(kuba.owner)}, uses another wallet")
        shot("${look}6")
        network.target = ola.owner
        type("@Ola")
        waitFor("First time? Ask if their address ends in ${ola.owner.takeLast(4)}.")
        shot("${look}7")
        if (glass) tap("Continue") else rule.onNodeWithContentDescription("Continue to @ola").performClick()
        waitFor("Enter an amount")
        shot("${look}8")
        key("2")
        key("5")
        waitFor("$25")
        tap("Review")
        waitFor("Hold to send")
        shot("${look}9")
        hold("Hold to send", "@ola")
        rule.waitUntil(20_000) { model.sending?.stage == SendStage.Sent }
        shot("${look}10")
        assertEquals(listOf(ola.owner), network.sent.toList())
        rule.runOnUiThread { model.back(); model.openTab(Screen.Activity) }
        waitFor("Sent to @ola")
        shot("${look}11")

        network.people["names.test/ola"] = person(9, "ola", serial = 7).json().toString()
        rule.runOnUiThread { model.openTab(Screen.Wallet); model.openSend() }
        type("ola")
        waitFor("This isn’t the @ola you know")
        shot("${look}12")
        assertNull(model.sending?.recipient)
        rule.runOnUiThread { model.continueSend() }
        assertEquals(Screen.Send, model.screen)
        tap("Use an address")
        rule.waitUntil(20_000) { model.sending?.to == "" }

        rule.runOnUiThread { model.back(); model.openSettings() }
        waitFor("Change your nick")
        shot("${look}13")
        rule.onNodeWithText("Change your nick").performClick()
        waitFor("Stop using @adix")
        shot("${look}14")
        tap("Stop using @adix")
        waitFor("Pick a nick")
        assertNull(network.mine)
        assertEquals(1, network.sent.size)
    }

    @Test
    fun sendsByNickInTheNewLook() = sendsByNick(glass = true)

    @Test
    fun sendsByNickInClassic() = sendsByNick(glass = false)

    @Test
    fun skippingAndNoNetworkDoNotBlockTheWallet() {
        network.down = true
        val model = start(glass = true)
        rule.onNodeWithContentDescription("Your nick").performTextInput("adix")
        waitFor("Can’t reach the nick list", part = true)
        assertFalse(model.naming!!.free)
        tap("Skip")
        waitFor("$100.00")
        rule.runOnUiThread { model.openSend() }
        type("ola")
        waitFor("Can’t look up nicks right now. Spectra keeps trying.")
        assertNull(model.sending?.recipient)
        network.down = false
        waitFor(Address.short(ola.owner))
        type(ola.owner)
        waitFor("New address")
        assertNull(network.mine)
    }

    @Test
    fun nicksWorkOnTheOtherNetworks() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val names = Names(network, true, Names.servers(servers, true))
        lateinit var coin: CoinFlow
        lateinit var ethereum: EthereumFlow
        rule.runOnUiThread {
            val book = NickBook(rule.activity, names, ola.owner, emptyMap(), scope) { null }
            coin = CoinFlow(LitecoinNetwork(LitecoinClient(network, true), litecoin, true), Holding.ltc(BigInteger.ONE), scope, book)
            ethereum = EthereumFlow(EthereumClient(network, true), "0x" + "1".repeat(40), Holding.eth(EthereumAsset.Eth, BigInteger.ONE, true), { null }, scope, book)
            coin.address("@ola")
            ethereum.address("kuba@partner")
        }
        rule.waitUntil(20_000) { coin.recipient != null && ethereum.recipient != null }
        assertEquals("@ola", coin.called)
        assertEquals(litecoin, coin.recipient)
        assertEquals("kuba@partner", ethereum.called)
        assertTrue(ether.equals(ethereum.recipient, ignoreCase = true))
        rule.runOnUiThread { scope.cancel() }
    }
}
