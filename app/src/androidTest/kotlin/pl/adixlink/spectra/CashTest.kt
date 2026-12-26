package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Base58
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.ui.SpectraApp
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class CashTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val usdc = Dollars.mint(false)
    private val lent = Dollars.LENT
    private val jup = "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN"
    private val vine = "vines1vzrYbzLMRdu58ou5XTby4qAqVRLmqo36NKPTg"

    private class Trade(val from: String, val to: String, val paid: Long, val got: Long)

    private val network = object : Http {
        @Volatile var owner = ""
        @Volatile var sol = 13_762_000_000L
        @Volatile var worth = 0.999
        @Volatile var lending = true
        @Volatile var last: Trade? = null
        val held = ConcurrentHashMap(mapOf(jup to 52_000_000L))
        val sent = CopyOnWriteArrayList<Trade>()
        val routes = CopyOnWriteArrayList<String>()
        val limits = CopyOnWriteArrayList<String>()
        val history = CopyOnWriteArrayList<Pair<String, String>>()

        val prices = mapOf(Holding.SOL_MINT to 61.09 / 1e9, usdc to 1.0 / 1e6, lent to 1.074323 / 1e6, jup to 0.41 / 1e6)

        fun account(mint: String) = Address.tokenAccount(owner, mint, Programs.TOKEN)

        fun state(program: String, lamports: Long, data: ByteArray) = """{"owner":"$program","lamports":$lamports,"data":["${Base64.getEncoder().encodeToString(data)}","base64"]}"""

        fun token(mint: String, amount: Long) = state(Programs.TOKEN, 2_039_280, ByteBuffer.allocate(165).order(ByteOrder.LITTLE_ENDIAN).put(Address.bytes(mint)).put(Address.bytes(owner)).putLong(amount).put(108, 1).array())

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","decimals":9,"usdPrice":61.09,"isVerified":true,"stats24h":{"priceChange":0.8}},
                    {"id":"$usdc","name":"USD Coin","symbol":"USDC","decimals":6,"usdPrice":1,"isVerified":true,"liquidity":90000000},
                    {"id":"$lent","name":"Jupiter Lend USDC","symbol":"jlUSDC","decimals":6,"usdPrice":1.074,"isVerified":true,"liquidity":90000000},
                    {"id":"$jup","name":"Jupiter","symbol":"JUP","decimals":6,"usdPrice":0.41,"isVerified":true,"liquidity":9000000}]"""
                "earn/tokens" in url -> """[{"address":"$lent","decimals":6,"totalRate":"492","convertToAssets":"1074323"}]"""
                "earn/earnings" in url -> """[{"address":"$lent","ownerAddress":"$owner","earnings":"1840000"}]"""
                "tip_floor" in url -> "[{}]"
                "swap/v2/build" in url -> {
                    fun part(name: String) = url.substringAfter("$name=").substringBefore('&')
                    val from = part("inputMint")
                    val to = part("outputMint")
                    val paid = part("amount").toLong()
                    routes += "$from $to"
                    limits += part("slippageBps")
                    if (!lending && lent in listOf(from, to)) throw HttpFailure(400)
                    val got = (paid * prices.getValue(from) / prices.getValue(to) * if (lent in listOf(from, to) && usdc in listOf(from, to)) 1.0 else worth).toLong()
                    last = Trade(from, to, paid, got)
                    val accounts = listOf(from, to).filter { it != Holding.SOL_MINT }.joinToString("") { ""","isWritable":true},{"pubkey":"${account(it)}","isSigner":false""" }
                    """{"inputMint":"$from","outputMint":"$to","inAmount":"$paid","outAmount":"$got","otherAmountThreshold":"${(got * 0.995).toLong()}","priceImpactPct":"0.0001",
                    "computeBudgetInstructions":[],"setupInstructions":[],"otherInstructions":[],"cleanupInstruction":null,"addressesByLookupTableAddress":{},
                    "swapInstruction":{"programId":"${Programs.JUPITER}","accounts":[{"pubkey":"$owner","isSigner":true$accounts,"isWritable":true}],"data":"AQ=="}}"""
                }
                else -> """{"prices":[[1,40],[2,45]]}"""
            },
        )

        private fun change(position: Int, mint: String, who: String, amount: Long) = """{"accountIndex":$position,"mint":"$mint","owner":"$who","uiTokenAmount":{"amount":"$amount","decimals":${if (mint == Holding.SOL_MINT) 9 else 6}}}"""

        fun remember(days: Int, before: List<String>, after: List<String>, lamports: Long = 0) {
            val time = System.currentTimeMillis() / 1000 - days * 86_400L
            val signature = Base58.encode(ByteArray(64) { (history.size + 1).toByte() })
            history.add(0, signature to """{"blockTime":$time,"meta":{"err":null,"fee":5000,"preBalances":[${9_000_000_000L},1,1],"postBalances":[${9_000_000_000L - 5000 + lamports},1,1],"preTokenBalances":$before,"postTokenBalances":$after,"innerInstructions":[]},
                "transaction":{"message":{"accountKeys":[{"pubkey":"$owner","signer":true},{"pubkey":"$usdc","signer":false},{"pubkey":"$jup","signer":false}],"instructions":[]}}}""")
        }

        fun past() {
            if (history.isNotEmpty()) return
            remember(6, listOf(change(1, usdc, owner, 90_000_000), change(2, jup, owner, 0)), listOf(change(1, usdc, owner, 70_000_000), change(2, jup, owner, 48_000_000)))
            remember(1, listOf(change(1, usdc, owner, 70_000_000), change(2, usdc, vine, 0)), listOf(change(1, usdc, owner, 58_000_000), change(2, usdc, vine, 12_000_000)))
        }

        override suspend fun post(url: String, body: String): JsonElement {
            if ("\"method\":\"eth_" in body) throw IOException()
            val request = Json.parseToJsonElement(body).jsonObject
            val params = request.getValue("params").jsonArray
            fun list(element: JsonElement) = element.jsonArray.map { it.jsonPrimitive.content }
            val answer = when (val method = request.getValue("method").jsonPrimitive.content) {
                "getBalance" -> """{"value":$sol}""".also { owner = params[0].jsonPrimitive.content }
                "getTokenAccountsByOwner" -> if (Programs.TOKEN_2022 in body) """{"value":[]}""" else """{"value":[${held.entries.joinToString(",") { (mint, amount) ->
                    """{"pubkey":"${account(mint)}","account":{"space":165,"data":{"parsed":{"info":{"mint":"$mint","tokenAmount":{"amount":"$amount","decimals":6}}}}}}"""
                }}]}"""
                "getSignaturesForAddress" -> {
                    past()
                    if (params[0].jsonPrimitive.content == owner) history.mapIndexed { i, (signature, _) -> """{"signature":"$signature","slot":${1000 - i}}""" }.toString() else "[]"
                }
                "getTransaction" -> history.first { it.first == params[0].jsonPrimitive.content }.second
                "getMultipleAccounts" -> """{"value":[${list(params[0]).joinToString(",") { address ->
                    val mint = held.keys.firstOrNull { account(it) == address }
                    if (address == owner) state(Programs.SYSTEM, sol, ByteArray(0)) else if (mint != null) token(mint, held.getValue(mint)) else "null"
                }}]}"""
                "simulateTransaction" -> {
                    val trade = last!!
                    """{"value":{"err":null,"unitsConsumed":90000,"accounts":[${list(params[1].jsonObject.getValue("accounts").jsonObject.getValue("addresses")).joinToString(",") { address ->
                        when (address) {
                            owner -> state(Programs.SYSTEM, sol - if (trade.from == Holding.SOL_MINT) trade.paid else 0, ByteArray(0))
                            account(trade.to) -> token(trade.to, (held[trade.to] ?: 0) + trade.got)
                            account(trade.from) -> token(trade.from, (held[trade.from] ?: 0) - trade.paid)
                            else -> "null"
                        }
                    }}]}}"""
                }
                "getRecentPrioritizationFees" -> "[]"
                "getLatestBlockhash" -> """{"value":{"blockhash":"$usdc","lastValidBlockHeight":100}}"""
                "sendTransaction" -> {
                    val trade = last!!
                    sent += trade
                    if (trade.from == Holding.SOL_MINT) sol -= trade.paid else held.merge(trade.from, -trade.paid, Long::plus)
                    held.merge(trade.to, trade.got, Long::plus)
                    held.values.removeAll { it == 0L }
                    val both = listOf(trade.from to -trade.paid, trade.to to trade.got).filter { it.first != Holding.SOL_MINT }
                    remember(0, both.mapIndexed { i, (mint, moved) -> change(i + 1, mint, owner, if (moved < 0) -moved else 0) }, both.mapIndexed { i, (mint, moved) -> change(i + 1, mint, owner, if (moved < 0) 0 else moved) }, if (trade.from == Holding.SOL_MINT) -trade.paid else 0)
                    "\"x\""
                }
                "getSignatureStatuses" -> """{"value":[{"confirmationStatus":"confirmed","err":null}]}"""
                "getProgramAccounts", "getEpochInfo", "getVoteAccounts", "getStakeMinimumDelegation" -> throw IOException()
                else -> error(method)
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private fun waitFor(text: String) = try {
        rule.waitUntil(25_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    } catch (timeout: ComposeTimeoutException) {
        val seen = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString() }
        throw AssertionError("No \"$text\" in $seen", timeout)
    }

    private fun waitForPart(text: String) = try {
        rule.waitUntil(25_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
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
        waitFor(done)
        rule.onRoot().performTouchInput { up() }
    }

    private fun shot(name: String) {
        Thread.sleep(700)
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        java.io.File(rule.activity.getExternalFilesDir(null), "$name.png").outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun open(glass: Boolean = true, relay: Relay? = null): AppModel {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network, testNetwork = false, relay = relay)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
            model.chooseLook(glass)
        }
        rule.setContent { SpectraApp(model) }
        rule.waitUntil(20_000) { model.screen in listOf(Screen.OfferFingerprint, Screen.Ready, Screen.Wallet) }
        rule.runOnUiThread { if (model.screen == Screen.OfferFingerprint) model.skipFingerprint() }
        rule.runOnUiThread { model.openWallet() }
        waitFor("13.762 SOL")
        return model
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    @Test
    fun sellsACoinForCash() {
        val model = open()
        waitFor("Earn 4.9% a year")
        shot("c1")
        tap("Cash")
        waitFor("Activity")
        waitFor("Bought Jupiter")
        tap("Add")
        waitFor("Sell a coin")
        shot("c2")
        tap("Sell a coin")
        waitFor("What do you sell?")
        shot("c3")
        tap("Solana")
        waitFor("Sell Solana")
        waitFor("Enter an amount")
        shot("c4")
        key("2")
        key("5")
        waitFor("$25")
        waitFor("$24.97 Cash")
        waitForPart("At least $24.85 if the price moves")
        shot("c5")
        rule.onNodeWithText("Hold to sell").performTouchInput {
            down(center)
            advanceEventTime(300)
            up()
        }
        Thread.sleep(1_200)
        assertEquals(0, network.sent.size)
        hold("Hold to sell", "+$24.97 Cash")
        shot("c6")
        assertEquals("rtse", network.limits.last())
        assertEquals("${Holding.SOL_MINT} $usdc", network.sent.single().let { "${it.from} ${it.to}" })
        tap("See your cash")
        waitFor("Sold Solana")
        waitFor("+$24.97")
        assertEquals(Screen.Cash, model.screen)
        shot("c7")

        network.worth = 0.9
        rule.runOnUiThread { model.openAsset(jup) }
        tap("Sell")
        waitFor("Sell Jupiter")
        tap("50%")
        waitForPart("You lose about 10.0% on this")
        shot("c8")
        assertEquals(1, network.sent.size)
    }

    @Test
    fun earnsStopsAndTakesCashOut() {
        network.held[usdc] = 124_500_000
        val model = open()
        waitFor("$124.50")
        tap("Cash")
        tap("Earn 4.9% a year")
        waitForPart("All $124.50 starts earning.")
        shot("e1")
        hold("Hold to start earning", "$124.50 is earning")
        shot("e2")
        assertEquals(setOf("10"), network.limits.toSet())
        assertEquals("$usdc $lent", network.sent.single().let { "${it.from} ${it.to}" })
        tap("Done")
        waitFor("Earning 4.9% a year")
        waitFor("+$1.84")
        waitFor("about $0.50")
        waitFor("Started earning")
        shot("e3")

        rule.runOnUiThread { model.openSell(model.feed!!.holding(Holding.SOL)!!) }
        waitFor("You get, earning right away")
        tap("1")
        waitFor("Hold to sell")
        assertEquals("${Holding.SOL_MINT} $lent", network.routes.last())
        assertEquals("100", network.limits.last())
        network.lending = false
        tap("0")
        waitFor("$9.99 Cash")
        assertEquals("${Holding.SOL_MINT} $usdc", network.routes.last())
        network.lending = true
        rule.runOnUiThread { model.back() }

        tap("Send")
        waitFor("Take cash out")
        tap("2")
        tap("0")
        waitForPart("At least $19.90")
        shot("e4")
        hold("Hold to take it out", "$20.00 is out")
        assertEquals("$lent $usdc", network.sent.last().let { "${it.from} ${it.to}" })
        waitFor("Send it")
        shot("e5")
        rule.runOnUiThread { model.back() }
        waitFor("$104.50 earning 4.9% a year")
        shot("e6")
        tap("Send")
        waitFor("Take out more first")
        shot("e7")
        tap("Send $20.00")
        waitFor("Who gets it?")
        rule.runOnUiThread { model.back() }

        tap("$104.50 earning 4.9% a year")
        waitForPart("$20.00 isn’t earning yet.")
        shot("e8")
        tap("Stop earning")
        hold("Hold to stop earning", "Earning stopped")
        assertEquals(false, network.held.containsKey(lent))
        tap("Done")
        waitFor("Earn 4.9% a year")
        waitFor("Taken out of earning")
        tap("Buy")
        waitFor("USD Coin")
        shot("e9")
    }

    @Test
    fun leavesClassicAsItWas() {
        network.held[usdc] = 50_000_000
        val model = open(glass = false)
        waitFor("USD Coin")
        rule.onAllNodesWithText("Cash").assertCountEquals(0)
        assertEquals(null, model.feed?.rate)
        tap("Jupiter")
        tap("Sell")
        rule.waitUntil(5_000) { model.screen == Screen.Swap }
        rule.runOnUiThread { model.chooseLook(true) }
    }

    @Test
    fun explainsWhenLendingIsClosed() {
        network.held[usdc] = 50_000_000
        network.lending = false
        open()
        tap("Cash")
        tap("Earn 4.9% a year")
        waitFor("Jupiter Lend isn’t taking new money right now. Try again later.")
        waitFor("Not possible right now")
        shot("l1")
        assertEquals(0, network.sent.size)
    }

    @Test
    fun theComputerSwapsAndMovesCash() {
        val desk = Desk("main")
        val model = open(relay = desk)
        fun home() {
            rule.runOnUiThread { while (model.canGoBack) model.back() }
            rule.waitUntil(20_000) { model.atRoot }
        }
        fun approved(id: String, button: String, from: String, to: String) {
            waitFor(button)
            shot("m$id")
            assertTrue(desk.answers.none { it["id"]?.jsonPrimitive?.content == id })
            rule.onNodeWithText(button).performTouchInput { down(center) }
            rule.waitUntil(20_000) { desk.answers.any { it["id"]?.jsonPrimitive?.content == id } }
            assertEquals("true", desk.answer(id)["sent"]?.jsonPrimitive?.content)
            rule.onRoot().performTouchInput { up() }
            assertEquals("$from $to", network.sent.last().let { "${it.from} ${it.to}" })
            home()
        }
        rule.runOnUiThread { model.openSettings(); model.openComputers() }
        tap("Scan the code")
        rule.runOnUiThread { assertNull(model.scanned(desk.code)) }
        tap("Connect")
        waitFor("Connected")
        tap("Done")
        home()
        rule.waitUntil(20_000) { desk.wallet?.get("cash") != null && desk.activity != null }
        assertEquals(usdc, desk.wallet!!.getValue("cash").jsonObject.getValue("dollars").jsonPrimitive.content)

        desk.ask("w", "swap", origin = null) { put("from", "SOL"); put("to", jup); put("amount", "1000000000"); put("slippage", "100") }
        approved("w", "Hold to swap", Holding.SOL_MINT, jup)
        assertEquals("100", network.limits.last())
        assertEquals(1_000_000_000L, network.sent.last().paid)

        desk.ask("c", "cash", origin = null) { put("move", "sell"); put("coin", "SOL"); put("amount", "500000000") }
        approved("c", "Hold to sell", Holding.SOL_MINT, usdc)
        rule.waitUntil(20_000) { desk.wallet!!.getValue("cash").jsonObject.getValue("idle").jsonPrimitive.content != "0" }
        desk.ask("e", "cash", origin = null) { put("move", "start") }
        approved("e", "Hold to start earning", usdc, lent)
        rule.waitUntil(20_000) { desk.wallet!!.getValue("cash").jsonObject.getValue("earning").jsonPrimitive.content != "0" }

        val before = network.sent.size
        desk.ask("k", "cash", origin = null) { put("move", "stop") }
        waitFor("Hold to stop earning")
        desk.tell(buildJsonObject { put("type", "cancel"); put("id", "k") })
        rule.waitUntil(20_000) { model.atRoot }
        assertEquals(before, network.sent.size)

        desk.ask("o", "cash", origin = null) { put("move", "out"); put("amount", "10000000") }
        approved("o", "Hold to take it out", lent, usdc)
        rule.waitUntil(20_000) { "swapped" in desk.activity.toString() }
    }
}
