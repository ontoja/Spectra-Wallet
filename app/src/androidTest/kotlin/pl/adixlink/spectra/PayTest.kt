package pl.adixlink.spectra

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
class PayTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val id = "pay_Pb2EPP17fpJLlrHLFncqJlWW"
    private val link = "http://localhost:3000/pay/$id"
    private val usdc = "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"
    private val shop = "3RFwn4tydRj3PQabTdyTkrjn5KjhGUnwGL1wiA5MmoLP"
    private val reference = "Hi2v1Rvg4SjGs6HaKYdwCdNBfYTwBdt7jn2XkhmiLf5Q"
    private val mine = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val theirs = Address.tokenAccount(shop, usdc, Programs.TOKEN)
    private val sent = CopyOnWriteArrayList<String>()

    private val network = object : Http {
        @Volatile var owner = ""
        @Volatile var coin = ""
        @Volatile var tokens = 30_000_000L
        @Volatile var price = 21_471_757L

        fun asset(id: String) = if (id == "solana:sol") """"asset_id":"$id","chain":"solana:EtWTRABZaYq6iMfeYKouRu166VU2xqa1","token":null,"decimals":9""" else """"asset_id":"$id","chain":"solana:EtWTRABZaYq6iMfeYKouRu166VU2xqa1","token":"$usdc","decimals":6"""

        fun payment(): String {
            val transfer = if (coin.isEmpty()) "null" else """{${asset(coin)},"to":"$shop","amount_atomic":"${if (coin == "solana:sol") 371_700_000 else price}","reference":"$reference"}"""
            return """{"object":"pay_request","version":1,"id":"$id","mode":"test","status":"pending","merchant":{"name":"Nordic Coffee","logo_path":null},"amount":"89.00","currency":"PLN","description":"Order 1051, espresso beans",
                "expires_at":"2026-12-17T20:24:54.800Z","server_time":"2026-12-17T20:10:17.036Z","can_pay":true,"can_choose":true,
                "options":[{${asset("solana:sol")},"estimate":"0.3717"},{${asset("solana:usdc")},"estimate":"21.471757"}],"transfer":$transfer,"transactions":[]}"""
        }

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "api/pay/" in url -> payment()
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true},{"id":"EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v","name":"USD Coin","symbol":"USDC","usdPrice":1,"isVerified":true}]"""
                else -> "[]"
            },
        )

        private fun state(lamports: Long, program: String = Programs.SYSTEM, data: ByteArray = ByteArray(0)) = """{"owner":"$program","lamports":$lamports,"data":["${Base64.getEncoder().encodeToString(data)}","base64"]}"""

        private fun token(holder: String, amount: Long) = state(754_475, Programs.TOKEN, ByteBuffer.allocate(165).order(ByteOrder.LITTLE_ENDIAN).put(Address.bytes(usdc)).put(Address.bytes(holder)).putLong(amount).put(108, 1).array())

        private fun account(address: String, after: Boolean): String {
            val sol = after && coin == "solana:sol"
            val paid = if (after && !sol) price else 0
            return when (address) {
                owner -> state(2_000_000_000L - if (sol) 371_705_005 else if (after) 5_016 else 0)
                mine -> token(owner, tokens - paid)
                theirs -> token(shop, paid)
                shop -> state(1_000_000L + if (sol) 371_700_000 else 0)
                else -> "null"
            }
        }

        override suspend fun post(url: String, body: String): JsonElement {
            if ("\"method\":\"eth_" in body) throw IOException()
            if ("api/pay/" in url) {
                coin = Json.parseToJsonElement(body).jsonObject.getValue("asset_id").jsonPrimitive.content
                return Json.parseToJsonElement(payment())
            }
            val request = Json.parseToJsonElement(body).jsonObject
            val params = request.getValue("params").jsonArray
            fun addresses(list: JsonElement, after: Boolean) = list.jsonArray.joinToString(",", "[", "]") { account(it.jsonPrimitive.content, after) }
            val answer = when (request.getValue("method").jsonPrimitive.content) {
                "getBalance" -> """{"value":2000000000}""".also { owner = params[0].jsonPrimitive.content }
                "getTokenAccountsByOwner" -> if (Programs.TOKEN_2022 in body || tokens == 0L) """{"value":[]}""" else """{"value":[{"pubkey":"$mine","account":{"space":165,"data":{"parsed":{"info":{"mint":"$usdc","tokenAmount":{"amount":"$tokens","decimals":6}}}}}}]}"""
                "getSignaturesForAddress", "getRecentPrioritizationFees" -> "[]"
                "getAccountInfo" -> """{"value":${account(params[0].jsonPrimitive.content, false)}}"""
                "getMinimumBalanceForRentExemption" -> "329600"
                "getTokenAccountBalance" -> """{"value":{"amount":"0"}}"""
                "getMultipleAccounts" -> """{"value":${addresses(params[0], false)}}"""
                "simulateTransaction" -> """{"value":{"err":null,"unitsConsumed":450,"accounts":${addresses(params[1].jsonObject.getValue("accounts").jsonObject.getValue("addresses"), true)}}}"""
                "getLatestBlockhash" -> """{"value":{"blockhash":"$usdc","lastValidBlockHeight":100}}"""
                "sendTransaction" -> "\"x\"".also { sent += params[0].jsonPrimitive.content }
                "getSignatureStatuses" -> """{"value":[{"confirmationStatus":"confirmed","err":null}]}"""
                "getProgramAccounts", "getEpochInfo", "getVoteAccounts", "getStakeMinimumDelegation" -> throw IOException()
                else -> error(body)
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private fun waitFor(text: String) = try {
        rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
    } catch (failure: Throwable) {
        throw AssertionError("Waiting for \"$text\"", failure)
    }

    private fun tap(text: String) {
        waitFor(text)
        rule.onNodeWithText(text).performClick()
    }

    private fun slide() {
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Slide to pay").fetchSemanticsNodes().size == 1 }
        rule.onNodeWithTag("slide", useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(width.toFloat(), 0f)) }
            up()
        }
    }

    private fun enterPin() = "281946".forEach { digit -> rule.onNodeWithText("$digit").performClick() }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings", "payments").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    private fun openWallet(): AppModel {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network, testNetwork = true, payHosts = emptySet())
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
        rule.waitUntil(20_000) { model.feed?.holdings != null }
        return model
    }

    private fun contains(transaction: String, address: String): Boolean {
        val bytes = Base64.getDecoder().decode(transaction).toList()
        return bytes.windowed(32).any { it == Address.bytes(address).toList() }
    }

    @Test
    fun paysWithAPinAndChangesTheCoin() {
        val model = openWallet()
        rule.runOnUiThread { model.openPayment(link) }
        waitFor("Nordic Coffee")
        listOf("89.00 PLN", "21.471757 USDC", "0.000005016 SOL").forEach(::waitFor)
        tap("Nordic Coffee")
        listOf("Order 1051, espresso beans", "localhost:3000", "Worth $21.47").forEach(::waitFor)
        rule.onNodeWithContentDescription("Pay with USDC").assertIsSelected()
        rule.onNodeWithContentDescription("Pay with SOL").performTouchInput { click(Offset(centerX, 40f)) }
        waitFor("0.3717 SOL")
        waitFor("Worth $18.58")
        waitFor("0.000005005 SOL")
        rule.waitUntil(10_000) { model.paying?.ready == true }
        rule.onNodeWithContentDescription("Pay with USDC").performTouchInput { click(Offset(centerX, 40f)) }
        waitFor("21.471757 USDC")
        waitFor("Slide to pay")
        val order = listOf("Nordic Coffee", "89.00 PLN", "Order 1051, espresso beans", "localhost:3000", "21.471757 USDC", "Slide to pay").map { rule.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot() }
        rule.onNodeWithContentDescription("Time left").assertIsDisplayed()
        order.zipWithNext { upper, lower -> assertTrue("$upper overlaps $lower", upper.bottom.value <= lower.top.value + 1) }
        rule.waitUntil(10_000) { model.paying?.ready == true }
        slide()
        waitFor("To pay Nordic Coffee.")
        assertEquals(0, sent.size)
        enterPin()
        waitFor("Paid")
        waitFor("Nordic Coffee got 21.471757 USDC.")
        assertEquals(1, sent.size)
        listOf(reference, usdc, theirs, mine).forEach { assertTrue(it, contains(sent.single(), it)) }
        waitFor("Back to Nordic Coffee")
        rule.runOnUiThread { model.leavePayment() }
        rule.waitUntil(10_000) { model.screen == Screen.Wallet }
        assertNull(model.paying)
    }

    @Test
    fun opensThePaymentAfterUnlocking() {
        val model = openWallet()
        rule.runOnUiThread {
            model.lock()
            model.openPayment(link)
        }
        waitFor("Your payment opens next.")
        enterPin()
        waitFor("Slide to pay")
        rule.onNodeWithTag("slide", useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(width / 2f, 0f)) }
            up()
        }
        rule.waitForIdle()
        assertEquals(Screen.Pay, model.screen)
        assertEquals(0, sent.size)
        slide()
        waitFor("Paid")
        assertEquals(1, sent.size)
    }

    @Test
    fun paysNothingWhenTheStoreChangesTheAmount() {
        val model = openWallet()
        rule.runOnUiThread {
            model.lock()
            model.openPayment(link)
        }
        waitFor("Your payment opens next.")
        enterPin()
        waitFor("Slide to pay")
        network.price = 29_000_000
        slide()
        waitFor("Not paid")
        assertEquals(0, sent.size)
        tap("Try again")
        waitFor("29 USDC")
    }

    @Test
    fun explainsWhatCantBePaid() {
        network.tokens = 1_000_000
        val model = openWallet()
        rule.runOnUiThread { model.openPayment(link) }
        waitFor("0.3717 SOL")
        rule.runOnUiThread { model.openPayment("https://evil.example/pay/$id") }
        waitFor("Spectra does not know this payment page.")
        waitFor("Back to the store")
        rule.runOnUiThread { model.leavePayment() }
        rule.waitUntil(10_000) { model.screen == Screen.Wallet }
    }

    @Test
    fun scansPaymentsAndAddresses() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(rule.activity.packageName, Manifest.permission.CAMERA)
        val model = openWallet()
        rule.onNodeWithContentDescription("More actions").performClick()
        tap("Scan")
        waitFor("Point at a code")
        rule.onNodeWithContentDescription("Camera").assertIsDisplayed()
        Thread.sleep(3_000)
        rule.runOnUiThread {
            listOf("hello", "https://evil.example/pay/$id", "solana:$shop?amount=1&reference=$reference").forEach { assertNotNull(it, model.scanned(it)) }
            assertNull(model.scanned(shop))
        }
        waitFor("Enter an amount")
        assertEquals(Screen.SendAmount, model.screen)
        assertEquals(shop, model.sending?.to)
        rule.runOnUiThread {
            model.sending?.address("")
            model.openScan()
            assertNull(model.scanned("solana:$shop"))
            assertEquals(shop, model.sending?.to)
        }
        rule.waitUntil(5_000) { model.screen == Screen.SendAmount }
        rule.runOnUiThread {
            model.openScan()
            assertNull(model.scanned(link))
        }
        waitFor("21.471757 USDC")
    }
}
