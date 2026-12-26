package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.ui.SpectraApp
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class SwapTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val usdc = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val pebble = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val account = "GkwFnmMDvn3HGMpJpWBg8tgJxr3NxNvg3AXxvXVPbRGJ"
    private val sentTo = CopyOnWriteArrayList<String>()
    private val slippages = CopyOnWriteArrayList<String>()

    private val network = object : Http {
        @Volatile var owner = ""
        @Volatile var bought = usdc

        fun state(program: String, lamports: Long, data: ByteArray) = """{"owner":"$program","lamports":$lamports,"data":["${Base64.getEncoder().encodeToString(data)}","base64"]}"""

        fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","decimals":9,"usdPrice":50,"isVerified":true},
                    {"id":"$usdc","name":"USD Coin","symbol":"USDC","decimals":6,"usdPrice":1,"isVerified":true,"liquidity":90000000},
                    {"id":"$pebble","name":"Pebble","symbol":"PEBL","decimals":6,"usdPrice":1,"liquidity":38200,"audit":{"topHoldersPercentage":61.2,"devMints":1},"firstPool":{"createdAt":"2020-01-01T00:00:00Z"}}]"""
                "tip_floor" in url -> "[{}]"
                "swap/v2/build" in url -> {
                    slippages += url.substringAfter("slippageBps=").substringBefore('&')
                    bought = url.substringAfter("outputMint=").substringBefore('&')
                    """{"inputMint":"${Holding.SOL_MINT}","outputMint":"$bought","inAmount":"${url.substringAfter("amount=").substringBefore('&')}","outAmount":"4990000","otherAmountThreshold":"4950000","priceImpactPct":"0.0001",
                    "computeBudgetInstructions":[],"setupInstructions":[],"otherInstructions":[],"cleanupInstruction":null,"addressesByLookupTableAddress":{},
                    "swapInstruction":{"programId":"${Programs.JUPITER}","accounts":[{"pubkey":"$owner","isSigner":true,"isWritable":true},{"pubkey":"$account","isSigner":false,"isWritable":true}],"data":"AQ=="}}"""
                }
                else -> """{"prices":[[1,40],[2,45]]}"""
            },
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("\"method\":\"eth_" in body) throw IOException()
            val request = Json.parseToJsonElement(body).jsonObject
            val params = request.getValue("params").jsonArray
            fun list(element: JsonElement) = element.jsonArray.map { it.jsonPrimitive.content }
            val answer = when (val method = request.getValue("method").jsonPrimitive.content) {
                "getBalance" -> """{"value":2000000000}""".also { owner = params[0].jsonPrimitive.content }
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress" -> "[]"
                "getMultipleAccounts" -> """{"value":[${list(params[0]).joinToString(",") {
                    when (it) {
                        owner -> state(Programs.SYSTEM, 2_000_000_000, ByteArray(0))
                        pebble -> state(Programs.TOKEN, 1_500_000, buffer(82).apply { put(44, 6).put(45, 1) }.array())
                        else -> "null"
                    }
                }}]}"""
                "simulateTransaction" -> """{"value":{"err":null,"unitsConsumed":90000,"accounts":[${list(params[1].jsonObject.getValue("accounts").jsonObject.getValue("addresses")).joinToString(",") {
                    when (it) {
                        owner -> state(Programs.SYSTEM, 1_898_000_000, ByteArray(0))
                        account -> state(Programs.TOKEN, 754_475, buffer(165).put(Address.bytes(bought)).put(Address.bytes(owner)).putLong(4_990_000).put(108, 1).array())
                        else -> "null"
                    }
                }}]}}"""
                "getLatestBlockhash" -> """{"value":{"blockhash":"$usdc","lastValidBlockHeight":100}}"""
                "sendTransaction" -> "\"x\"".also { sentTo += url }
                "getSignatureStatuses" -> """{"value":[{"confirmationStatus":"confirmed","err":null}]}"""
                "getProgramAccounts", "getEpochInfo", "getVoteAccounts", "getStakeMinimumDelegation" -> throw IOException()
                else -> error(method)
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private fun waitFor(text: String) = try {
        rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
    } catch (timeout: ComposeTimeoutException) {
        val seen = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString() }
        throw AssertionError("No \"$text\" in $seen", timeout)
    }

    private fun tap(text: String) {
        waitFor(text)
        rule.onNodeWithText(text).performClick()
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
        val picture = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        java.io.File(rule.activity.getExternalFilesDir(null), "$name.png").outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    @Test
    fun swapsAndBuysARiskyToken() {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network, testNetwork = false)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
        }
        rule.setContent { SpectraApp(model) }
        rule.waitUntil(20_000) { model.screen in listOf(Screen.OfferFingerprint, Screen.Ready, Screen.Wallet) }
        rule.runOnUiThread { if (model.screen == Screen.OfferFingerprint) model.skipFingerprint() }
        rule.runOnUiThread { model.openWallet() }
        waitFor("2 SOL")

        tap("Swap")
        waitFor("Enter an amount")
        if (model.glassy) return swapsInTheNewLook(model)
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Decimal point").fetchSemanticsNodes().size == 1 }
        key("0")
        rule.onNodeWithContentDescription("Decimal point").performClick()
        key("1")
        waitFor("0.1")
        waitFor("4.99")
        waitFor("1 SOL = 49.9 USDC")
        assertEquals("rtse", slippages.last())
        rule.onNodeWithContentDescription("Swap settings, slippage auto").performClick()
        rule.onNodeWithContentDescription("1% slippage").performClick()
        tap("Done")
        rule.waitUntil(20_000) { slippages.last() == "100" }
        rule.onNodeWithContentDescription("Enter the amount in dollars").performClick()
        waitFor("$5")
        waitFor("0.1 SOL")
        rule.onNodeWithContentDescription("Enter the amount in SOL").performClick()
        tap("Review swap")
        waitFor("Swap SOL for USDC")
        waitFor("+4.99 USDC")
        waitFor("4.95 USDC")
        waitFor("1%")
        assertEquals(0, sentTo.size)
        hold("Hold to swap", "Swapped")
        assertEquals(1, sentTo.size)
        tap("Back to wallet")

        tap("Swap")
        waitFor("Enter an amount")
        rule.onAllNodesWithContentDescription("Back").assertCountEquals(0)
        rule.onNodeWithContentDescription("Change what you get, USDC").performClick()
        rule.onNodeWithContentDescription("Paste a token address").performTextInput(pebble)
        waitFor("High risk")
        waitFor("Largest wallets hold 61%")
        waitFor("No new supply can be created")
        waitFor("You get about 4.99 PEBL for $5.00")
        tap("Review purchase")
        waitFor("Buy PEBL")
        hold("Hold to buy", "Bought")
        assertEquals(2, sentTo.size)
        sentTo.forEach { assertEquals(true, "jito" in it && "bundleOnly=true" in it) }
    }

    private fun press(description: String) {
        rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1 }
        rule.onNodeWithContentDescription(description).performClick()
    }

    private fun swapsInTheNewLook(model: AppModel) {
        shot("w1")
        key("5")
        waitFor("$5")
        waitFor("0.1 SOL")
        waitFor("4.99 USDC")
        assertEquals("rtse", slippages.last())
        shot("w2")
        press("Swap settings, slippage auto")
        waitFor("Slippage")
        shot("w3")
        press("1% slippage")
        rule.waitUntil(20_000) { slippages.last() == "100" }
        press("Enter the amount in SOL")
        waitFor("$5.00")
        press("Change what you get, USDC")
        waitFor("What do you want?")
        shot("w4")
        press("Back")
        tap("Review")
        waitFor("Hold to swap")
        waitFor("for 0.1 SOL")
        waitFor("1 SOL = 49.9 USDC")
        waitFor("4.95 USDC")
        shot("w5")
        val before = model.swapping?.plan
        press("Slippage, 1%")
        press("Auto slippage")
        rule.waitUntil(20_000) { slippages.last() == "rtse" && model.swapping?.plan !== before && model.swapping?.outdated == false }
        waitFor("Hold to swap")
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Auto slippage").fetchSemanticsNodes().isEmpty() }
        assertEquals(0, sentTo.size)
        hold("Hold to swap", "+4.99 USDC")
        assertEquals(1, sentTo.size)
        waitFor("Details")
        shot("w6")
        tap("Done")

        tap("Swap")
        waitFor("Enter an amount")
        press("Change what you get, USDC")
        rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription("Name or token address").fetchSemanticsNodes().size == 1 }
        rule.onNodeWithContentDescription("Name or token address").performTextInput(pebble)
        waitFor("High risk")
        waitFor("Largest wallets hold 61%")
        waitFor("No new supply can be created")
        shot("w7")
        rule.waitUntil(20_000) { model.swapping?.to?.mint == pebble }
        tap("Get it anyway")
        waitFor("Enter an amount")
        rule.onAllNodesWithContentDescription("Back").assertCountEquals(0)
        key("5")
        waitFor("4.99 PEBL")
        tap("Review")
        waitFor("Hold to swap")
        shot("w8")
        hold("Hold to swap", "+4.99 PEBL")
        assertEquals(2, sentTo.size)
        sentTo.forEach { assertEquals(true, "jito" in it && "bundleOnly=true" in it) }
    }
}
