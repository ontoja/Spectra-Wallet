package pl.adixlink.spectra

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Abi
import pl.adixlink.spectra.core.EthereumAddress
import pl.adixlink.spectra.core.EthereumEffects
import pl.adixlink.spectra.core.EthereumMessage
import pl.adixlink.spectra.core.Hex
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.Keccak
import pl.adixlink.spectra.core.Recoverable
import pl.adixlink.spectra.core.Secp256k1
import pl.adixlink.spectra.ui.SpectraApp
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class ComputerTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val token = "0x1111111111111111111111111111111111111111"
    private val router = "0x3fC91A3afd70395Cd496C647d5a6CC9D4B2b7FAD"
    private val thief = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val site = "https://app.example.com"
    private val ether = BigInteger.TEN.pow(18)

    private val network = object : Http {
        @Volatile var mine = ""
        @Volatile var nonce = 0
        @Volatile var sends = 0

        private fun word(value: BigInteger) = Hex.of(Abi.word(value))
        private fun pad(address: String) = "0x" + address.removePrefix("0x").lowercase().padStart(64, '0')

        override suspend fun bytes(url: String, limit: Int): ByteArray = throw IOException()

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true}]"""
                "ticker/24hr" in url && "ETH" in url -> """{"lastPrice":"1500.00","priceChangePercent":"2.5"}"""
                "klines" in url -> "[]"
                "coingecko" in url -> """{"prices":[[1,1400],[2,1450]]}"""
                else -> "null"
            },
        )

        private fun simulate(call: JsonObject): String {
            val data = call.getValue("data").jsonPrimitive.content
            val to = call.getValue("to").jsonPrimitive.content
            val value = Hex.number(call.getValue("value").jsonPrimitive.content)!!
            val log = if (data.length > 10) """{"address":"$token","topics":["${EthereumEffects.APPROVAL}","${pad(mine)}","0x${data.substring(10, 74)}"],"data":"0x${data.takeLast(64)}"}"""
            else """{"address":"${EthereumEffects.ETH}","topics":["${EthereumEffects.TRANSFER}","${pad(mine)}","${pad(to)}"],"data":"0x${word(value)}"}"""
            return """[{"calls":[{"status":"0x1","gasUsed":"${if (data.length > 10) "0xb400" else "0x5208"}","logs":[$log]}]}]"""
        }

        override suspend fun post(url: String, body: String): JsonElement {
            val request = Json.parseToJsonElement(body).jsonObject
            val params = request["params"]!!.jsonArray
            fun text(at: Int) = (params[at] as JsonPrimitive).content
            val result = when (request["method"]!!.jsonPrimitive.content) {
                "getBalance" -> """{"value":2000000000}"""
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getProgramAccounts" -> "[]"
                "eth_getBalance" -> "\"${Hex.quantity(ether)}\"".also { mine = text(0) }
                "eth_getTransactionCount" -> "\"0x${nonce.toString(16)}\""
                "eth_getCode" -> if (text(0).equals(router, true) || text(0).equals(token, true)) "\"0x6001\"" else "\"0x\""
                "eth_feeHistory" -> """{"baseFeePerGas":["0x3b9aca00"],"reward":[["0xf4240","0x5f5e100","0x3b9aca00"]]}"""
                "eth_simulateV1" -> simulate(params[0].jsonObject["blockStateCalls"]!!.jsonArray[0].jsonObject["calls"]!!.jsonArray[0].jsonObject)
                "eth_call" -> {
                    val call = params[0].jsonObject
                    val data = call.getValue("data").jsonPrimitive.content
                    if (call.getValue("to").jsonPrimitive.content.equals(token, true) && data == "0x" + Hex.of(Abi.call("symbol()"))) "\"0x${"5553445a".padEnd(64, '0')}\""
                    else if (data == "0x" + Hex.of(Abi.call("decimals()"))) "\"0x${word(BigInteger.valueOf(6))}\"" else "\"0x${word(BigInteger.ZERO)}\""
                }
                "eth_sendRawTransaction" -> {
                    sends++
                    nonce++
                    "\"0x${Hex.of(Keccak.hash(Hex.read(text(0))!!))}\""
                }
                "eth_getTransactionReceipt" -> """{"status":"0x1"}"""
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$result}""")
        }
    }

    private fun seen() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString() }

    private fun waitFor(text: String, part: Boolean = false) = try {
        rule.waitUntil(20_000) { rule.onAllNodesWithText(text, substring = part).fetchSemanticsNodes().isNotEmpty() }
    } catch (timeout: ComposeTimeoutException) {
        throw AssertionError("No \"$text\" in ${seen()}", timeout)
    }

    private fun tap(text: String) {
        waitFor(text)
        rule.waitUntil(20_000) { rule.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText(text).onLast().performClick()
    }

    private fun shot(name: String) {
        Thread.sleep(800)
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(rule.activity.getExternalFilesDir(null), "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun code(from: JsonObject) = from.getValue("error").jsonObject.getValue("code").jsonPrimitive.content.toInt()

    private fun start(desk: Relay): AppModel {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network, testNetwork = true, relay = desk)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
        }
        rule.setContent { SpectraApp(model) }
        rule.waitUntil(20_000) { model.screen == Screen.OfferFingerprint || model.screen == Screen.Ready }
        rule.runOnUiThread { model.openWallet() }
        rule.waitUntil(20_000) { model.feed?.assets != null && model.feed?.ethereum?.isNotEmpty() == true }
        return model
    }

    private fun pair(model: AppModel, desk: Desk) {
        rule.runOnUiThread { model.openSettings(); model.openComputers() }
        waitFor("Spectra on your Mac")
        shot("p1")
        tap("Scan the code")
        rule.runOnUiThread { assertNull(model.scanned(desk.code)) }
        waitFor("Connect this computer?")
        shot("p2")
        tap("Connect")
        waitFor("Connected")
        shot("p3")
        tap("Done")
        waitFor("Open now, no sites yet")
        shot("p4")
        rule.waitUntil(20_000) { desk.wallet != null }
        rule.runOnUiThread { model.back(); model.back() }
    }

    private fun approve(amount: BigInteger, spender: String) = "0x095ea7b3" + spender.removePrefix("0x").lowercase().padStart(64, '0') + Hex.of(Abi.word(amount))

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    @Test
    fun aComputerConnectsAndAsks() {
        val desk = Desk()
        val model = start(desk)
        pair(model, desk)
        val coins = desk.wallet!!.getValue("coins").jsonArray.map { it.jsonObject.getValue("symbol").jsonPrimitive.content }
        assertTrue("$coins", coins.containsAll(listOf("SOL", "ETH")))

        desk.ask("early", "ethereum.message") { put("from", network.mine); put("message", "0x6869") }
        assertEquals(4100, code(desk.answer("early")))

        desk.ask("c", "connect") { putJsonArray("chains") { add("solana"); add("ethereum") } }
        waitFor("Connect to this app?")
        waitFor("app.example.com, in Safari on MacBook Air")
        shot("a1")
        tap("Connect")
        val accounts = desk.answer("c").getValue("accounts").jsonObject
        assertEquals(model.session!!.address, accounts.getValue("solana").jsonPrimitive.content)
        assertEquals(model.session!!.ethereum, accounts.getValue("ethereum").jsonPrimitive.content)
        val mine = model.session!!.ethereum!!

        desk.ask("e", "ethereum.send") { put("from", mine); put("to", token); put("value", "0x0"); put("data", approve(BigInteger.ONE.shiftLeft(256) - BigInteger.ONE, router)) }
        waitFor("Allow spending?")
        waitFor("could take all your USDZ later", part = true)
        shot("a2")
        tap("Approve")
        assertEquals(66, desk.answer("e").getValue("result").jsonPrimitive.content.length)
        assertEquals(1, network.sends)

        desk.ask("t", "ethereum.send") { put("from", mine); put("to", token); put("value", "0x0"); put("data", approve(BigInteger.TEN.pow(8), thief)) }
        waitFor("Spectra blocked this.", part = true)
        shot("a3")
        rule.onNodeWithText("Approve").assertIsNotEnabled()
        tap("Reject")
        assertEquals(4001, code(desk.answer("t")))
        assertEquals(1, network.sends)

        val login = "evil.example wants you to sign in with your Ethereum account:\n$mine\n\nHi"
        desk.ask("m", "ethereum.message") { put("from", mine); put("message", "0x" + Hex.of(login.toByteArray())) }
        waitFor("This sign-in is for evil.example, but the app says it’s app.example.com.", part = true)
        shot("a4")
        tap("Sign")
        val signature = Hex.read(desk.answer("m").getValue("result").jsonPrimitive.content)!!
        val signer = Secp256k1.recover(EthereumMessage.digest(login.toByteArray()), Recoverable(BigInteger(1, signature.copyOf(32)), BigInteger(1, signature.copyOfRange(32, 64)), signature[64].toInt() == 28))!!
        assertEquals(mine.lowercase(), EthereumAddress.of(signer).lowercase())

        val permit = """{"types":{"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}]},"primaryType":"Permit",
            "domain":{"name":"USDZ","version":"1","chainId":560048,"verifyingContract":"$token"},"message":{"owner":"$mine","spender":"%s","value":"5000000","nonce":0,"deadline":1900000000}}"""
        desk.ask("p", "ethereum.typed") { put("from", mine); put("data", permit.format(router)) }
        waitFor("could take up to 5 USDZ later", part = true)
        shot("a5")
        tap("Sign")
        assertEquals(132, desk.answer("p").getValue("result").jsonPrimitive.content.length)
        desk.ask("q", "ethereum.typed") { put("from", mine); put("data", permit.format(thief)) }
        waitFor("Spectra blocked this.", part = true)
        rule.onNodeWithText("Sign").assertIsNotEnabled()
        tap("Reject")
        assertEquals(4001, code(desk.answer("q")))
        val payment = """{"types":{"TransferWithAuthorization":[{"name":"from","type":"address"},{"name":"to","type":"address"},{"name":"value","type":"uint256"},{"name":"validAfter","type":"uint256"},{"name":"validBefore","type":"uint256"},{"name":"nonce","type":"bytes32"}]},"primaryType":"TransferWithAuthorization",
            "domain":{"name":"USDZ","version":"1","chainId":560048,"verifyingContract":"$token"},"message":{"from":"$mine","to":"$thief","value":"25000000","validAfter":0,"validBefore":1900000000,"nonce":"0x${"11".repeat(32)}"}}"""
        desk.ask("z", "ethereum.typed") { put("from", mine); put("data", payment) }
        waitFor("Send 25 USDZ?")
        waitFor("25 USDZ can leave your wallet", part = true)
        shot("a7")
        tap("Reject")
        assertEquals(4001, code(desk.answer("z")))
        desk.ask("w", "ethereum.typed") { put("from", mine); put("data", permit.format(router).replace("560048", "1")) }
        waitFor("This message is for another network, so Spectra refused to sign it.")
        assertEquals(-32602, code(desk.answer("w")))
        tap("Close")

        desk.ask("s", "solana.message") { putJsonArray("accounts") { add(model.session!!.address) }; putJsonArray("messages") { add(Base64.getEncoder().encodeToString("hello".toByteArray())) } }
        waitFor("hello")
        tap("Sign")
        assertEquals(1, desk.answer("s").getValue("signed").jsonArray.size)
    }

    @Test
    fun requestsSurviveALockAndNeverRepeat() {
        val desk = Desk()
        val model = start(desk)
        pair(model, desk)
        desk.ask("c", "connect") { putJsonArray("chains") { add("ethereum") } }
        tap("Connect")
        desk.answer("c")
        val mine = model.session!!.ethereum!!
        desk.ask("e", "ethereum.message") { put("from", mine); put("message", "0x6869") }
        waitFor("Sign message")
        val old = desk.last
        rule.runOnUiThread { model.lock() }
        waitFor("Enter your PIN")
        assertTrue(rule.onAllNodesWithText("Sign message").fetchSemanticsNodes().isEmpty())
        desk.ask("late", "ethereum.message") { put("from", mine); put("message", "0x6c617465") }
        "281946".forEach { digit -> rule.onNodeWithText("$digit").performClick() }
        waitFor("hi")
        tap("Sign")
        desk.answer("e")
        waitFor("late")
        desk.tell(buildJsonObject { put("type", "cancel"); put("id", "late") })
        rule.waitUntil(20_000) { model.asking.stage == Stage.Idle }
        desk.deliver(old)
        desk.ask("old", "ethereum.message", at = System.currentTimeMillis() / 1000 - 900) { put("from", mine); put("message", "0x6869") }
        assertEquals(-32000, code(desk.answer("old")))
        assertEquals(Stage.Idle, model.asking.stage)

        rule.runOnUiThread { model.lock() }
        waitFor("Enter your PIN")
        "281946".forEach { digit -> rule.onNodeWithText("$digit").performClick() }
        rule.waitUntil(20_000) { model.computers?.list?.size == 1 }
        assertEquals(setOf(site), model.computers!!.list!!.single().sites)
        rule.runOnUiThread { model.computers!!.disconnect(model.computers!!.list!!.single()) }
        rule.waitUntil(20_000) { desk.answers.any { it["type"]?.jsonPrimitive?.content == "forget" } }
        assertTrue(model.computers!!.list!!.isEmpty())
    }

    @Test
    fun theDuressWalletShowsNoComputer() {
        val desk = Desk()
        val model = start(desk)
        rule.runOnUiThread { model.ask(Guarded.DuressOn); model.confirm("281946", Guarded.DuressOn) }
        rule.waitUntil(20_000) { model.screen == Screen.ExtraWord }
        rule.runOnUiThread { model.extraWordChosen("plum"); model.pinChosen(PinUse.Duress, "735120") }
        rule.waitUntil(30_000) { model.session?.secret?.duress == true && !model.busy }
        rule.runOnUiThread { while (model.canGoBack) model.back(); model.openWallet() }
        pair(model, desk)
        val main = model.session!!.address
        rule.runOnUiThread { model.lock() }
        waitFor("Enter your PIN")
        val lines = desk.lines
        "735120".forEach { digit -> rule.onNodeWithText("$digit").performClick() }
        rule.waitUntil(20_000) { model.computers?.list != null }
        assertTrue(main != model.session!!.address)
        assertTrue(model.computers!!.list!!.isEmpty())
        assertEquals(lines, desk.lines)
    }

    @Test
    fun aRealExtensionTalksToThePhone() {
        val code = InstrumentationRegistry.getArguments().getString("code")
        assumeTrue(code != null)
        val model = start(SocketRelay.of("http://10.0.2.2:8787", true)!!)
        rule.runOnUiThread { model.openSettings(); model.openComputers() }
        tap("Scan the code")
        rule.runOnUiThread { assertNull(model.scanned(code!!)) }
        tap("Connect")
        waitFor("Connected")
        tap("Done")
        rule.runOnUiThread { model.back(); model.back() }
        waitFor("Connect to this app?")
        tap("Connect")
        waitFor("Hello from the page")
        tap("Sign")
        waitFor("Allow spending?")
        tap("Approve")
        waitFor("Hello Solana")
        tap("Sign")
        waitFor("Say no to this")
        tap("Cancel")
        rule.waitUntil(40_000) { model.screen == Screen.EthereumReview }
        waitFor("Hold to send")
        rule.onNodeWithText("Hold to send").performTouchInput { down(center) }
        rule.waitUntil(20_000) { model.screen == Screen.EthereumResult }
        rule.onRoot().performTouchInput { up() }
        rule.waitUntil(40_000) { model.computers!!.list!!.isEmpty() }
    }

    @Test
    fun aTransferFromTheComputerWaitsForTheHold() {
        val desk = Desk()
        val model = start(desk)
        pair(model, desk)
        desk.ask("s", "send", origin = null) { put("coin", "ETH"); put("to", thief); put("amount", "250000000000000000") }
        rule.waitUntil(20_000) { model.screen == Screen.EthereumReview }
        assertEquals(BigInteger("250000000000000000"), model.ethereumSending!!.plan!!.amount)
        shot("s1")
        assertFalse(desk.answers.any { it["id"]?.jsonPrimitive?.content == "s" })
        waitFor("Hold to send")
        rule.onNodeWithText("Hold to send").performTouchInput { down(center) }
        rule.waitUntil(20_000) { model.screen == Screen.EthereumResult }
        rule.onRoot().performTouchInput { up() }
        val answer = desk.answer("s")
        assertEquals("$answer", 66, answer["hash"]?.jsonPrimitive?.content?.length)
        assertEquals(1, network.sends)
        rule.runOnUiThread { while (model.canGoBack) model.back() }
        rule.waitUntil(20_000) { model.atRoot }
        desk.ask("n", "send", origin = null) { put("coin", "ETH"); put("to", thief); put("amount", "250000000000000000") }
        rule.waitUntil(20_000) { model.screen == Screen.EthereumReview }
        rule.runOnUiThread { while (model.canGoBack) model.back() }
        assertEquals(4001, code(desk.answer("n")))
        desk.ask("x", "send", origin = null) { put("coin", "BTC"); put("to", thief); put("amount", "1") }
        assertEquals(-32602, code(desk.answer("x")))
    }

    @Test
    fun theTestNetworkRefusesSwapsAndCash() {
        val desk = Desk()
        val model = start(desk)
        pair(model, desk)
        fun reason(id: String) = desk.answer(id).getValue("error").jsonObject.getValue("message").jsonPrimitive.content
        desk.ask("s", "swap", origin = null) { put("from", "SOL"); put("to", token); put("amount", "1") }
        assertEquals("Swaps only work on the real network.", reason("s"))
        desk.ask("c", "cash", origin = null) { put("move", "start") }
        assertEquals("Cash only works on the real network.", reason("c"))
        listOf("send", "swap", "cash", "stake", "release", "pay").forEach { kind ->
            desk.ask("o$kind", kind) { put("coin", "ETH"); put("to", thief); put("amount", "1") }
            assertEquals(-32602, code(desk.answer("o$kind")))
        }
        assertTrue(model.atRoot)
        assertEquals(0, network.sends)
    }

    private fun home(model: AppModel) {
        rule.runOnUiThread { while (model.canGoBack) model.back() }
        rule.waitUntil(20_000) { model.atRoot }
    }

    private fun mode(desk: Desk) = desk.wallet!!.getValue("guard").jsonObject.getValue("mode").jsonPrimitive.content

    private fun left(desk: Desk) = desk.wallet!!.getValue("guard").jsonObject.getValue("left").jsonPrimitive.content.toDouble()

    private fun allow(desk: Desk, id: String, mode: String) {
        desk.guard(id, mode)
        waitFor("Allow")
        shot("g-$mode")
        tap("Allow")
        assertEquals(mode, desk.answer(id).getValue("guard").jsonObject.getValue("mode").jsonPrimitive.content)
        rule.waitUntil(20_000) { mode(desk) == mode }
    }

    @Test
    fun touchApprovesOnlyWhatFitsTheLimit() {
        val desk = Desk()
        val model = start(desk)
        pair(model, desk)
        assertEquals("phone", mode(desk))
        desk.guard("bad", "touch", forged = true)
        assertEquals(-32602, code(desk.answer("bad")))
        desk.guard("odd", "touch", limit = 5000)
        assertEquals(-32602, code(desk.answer("odd")))
        desk.guard("no", "touch")
        tap("Cancel")
        assertEquals(4001, code(desk.answer("no")))
        assertEquals("phone", mode(desk))
        allow(desk, "g", "touch")

        desk.touch("c", "connect") { putJsonArray("chains") { add("ethereum") } }
        assertEquals(model.session!!.ethereum, desk.answer("c").getValue("accounts").jsonObject.getValue("ethereum").jsonPrimitive.content)
        assertEquals(Stage.Idle, model.asking.stage)
        desk.touch("f", "connect", "https://other.example.com", forged = true) { putJsonArray("chains") { add("ethereum") } }
        waitFor("Connect to this app?")
        tap("Cancel")
        assertEquals(4001, code(desk.answer("f")))

        fun send(wei: String): kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = { put("coin", "ETH"); put("to", thief); put("amount", wei) }
        desk.touch("s", "send", null, more = send("10000000000000000"))
        val once = desk.last
        val answer = desk.answer("s")
        assertEquals("$answer", 66, answer["hash"]?.jsonPrimitive?.content?.length)
        assertEquals(1, network.sends)
        rule.waitUntil(20_000) { left(desk) < 35.01 }
        assertTrue("${left(desk)}", left(desk) > 34)
        home(model)

        desk.deliver(once)
        desk.touch("s", "send", null, more = send("10000000000000000"))
        Thread.sleep(2500)
        assertTrue(model.atRoot)
        assertEquals(1, network.sends)

        listOf<Pair<String, () -> Unit>>(
            "big" to { desk.touch("big", "send", null, more = send("30000000000000000")) },
            "forged" to { desk.touch("forged", "send", null, forged = true, more = send("1000000000000000")) },
            "plain" to { desk.ask("plain", "send", null, more = send("1000000000000000")) },
        ).forEach { (id, ask) ->
            ask()
            rule.waitUntil(20_000) { model.screen == Screen.EthereumReview }
            waitFor("Hold to send")
            Thread.sleep(2500)
            assertEquals(id, Screen.EthereumReview, model.screen)
            assertEquals(id, 1, network.sends)
            home(model)
            assertEquals(4001, code(desk.answer(id)))
        }

        val mine = model.session!!.ethereum!!
        desk.touch("m", "ethereum.message") { put("from", mine); put("message", "0x6869") }
        waitFor("Sign message")
        tap("Cancel")
        assertEquals(4001, code(desk.answer("m")))

        rule.runOnUiThread { model.lock() }
        waitFor("Enter your PIN")
        "281946".forEach { digit -> rule.onNodeWithText("$digit").performClick() }
        rule.waitUntil(20_000) { model.computers?.list?.size == 1 }
        val kept = model.computers!!.list!!.single()
        assertEquals(pl.adixlink.spectra.core.GuardMode.Touch, kept.guard.mode)
        assertTrue(kept.left in 34.0..35.01)
        rule.runOnUiThread { model.openSettings(); model.openComputers(); model.openComputer(kept) }
        waitFor("app.example.com")
        shot("one")
        rule.onAllNodesWithText("Disconnect").onLast().performClick()
        rule.waitUntil(20_000) { desk.answers.any { it["type"]?.jsonPrimitive?.content == "leave" } }
        waitFor("Sites you connect to show up here.")
        tap("Ask only on this phone")
        rule.waitUntil(20_000) { mode(desk) == "phone" }
        waitFor("This phone")
        assertTrue(rule.onAllNodesWithText("Ask only on this phone").fetchSemanticsNodes().isEmpty())
        shot("one-phone")
    }

    @Test
    fun bothNeedsTheFingerAndThePhone() {
        val desk = Desk()
        val model = start(desk)
        pair(model, desk)
        allow(desk, "g", "both")
        desk.ask("p", "connect") { putJsonArray("chains") { add("ethereum") } }
        assertEquals(-32000, code(desk.answer("p")))
        assertEquals(Stage.Idle, model.asking.stage)
        desk.touch("c", "connect") { putJsonArray("chains") { add("ethereum") } }
        tap("Connect")
        assertTrue(desk.answer("c").containsKey("accounts"))
        desk.touch("s", "send", null) { put("coin", "ETH"); put("to", thief); put("amount", "1000000000000000") }
        rule.waitUntil(20_000) { model.screen == Screen.EthereumReview }
        waitFor("Hold to send")
        Thread.sleep(2500)
        assertEquals(0, network.sends)
        home(model)
        desk.ask("back", "guard", null) { put("mode", "phone"); put("limit", "50") }
        tap("Allow")
        desk.answer("back")
        rule.waitUntil(20_000) { mode(desk) == "phone" }
    }
}
