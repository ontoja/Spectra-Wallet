package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SendTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val friend = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    private val submitted = AtomicInteger()

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            if ("tokens/v2" in url) """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true,"stats24h":{"priceChange":2.5}},{"id":"$bonk","name":"Bonk","symbol":"BONK","usdPrice":0.00001,"isVerified":true}]"""
            else if ("klines" in url) candles()
            else """{"prices":[[1,40],[2,45]]}""",
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("\"method\":\"eth_" in body) throw IOException()
            val answer = when (Regex("\"method\":\"(\\w+)\"").find(body)?.groupValues?.get(1)) {
                "getBalance" -> """{"value":2000000000}"""
                "getTokenAccountsByOwner" -> if (Programs.TOKEN_2022 in body) """{"value":[]}""" else """{"value":[{"pubkey":"$friend","account":{"space":165,"data":{"parsed":{"info":{"mint":"$bonk","tokenAmount":{"amount":"100000000000","decimals":5}}}}}}]}"""
                "getSignaturesForAddress" -> "[]"
                "getRecentPrioritizationFees" -> "[]"
                "getAccountInfo" -> """{"value":null}"""
                "getMinimumBalanceForRentExemption" -> "329600"
                "simulateTransaction" -> """{"value":{"err":null,"unitsConsumed":450,"accounts":[{"lamports":500000000}]}}"""
                "getLatestBlockhash" -> """{"value":{"blockhash":"$bonk","lastValidBlockHeight":100}}"""
                "sendTransaction" -> "\"x\"".also { submitted.incrementAndGet() }
                "getSignatureStatuses" -> """{"value":[{"confirmationStatus":"confirmed","err":null}]}"""
                "getProgramAccounts", "getEpochInfo", "getVoteAccounts", "getStakeMinimumDelegation" -> throw IOException()
                else -> error(body)
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private fun candles(): String {
        val now = System.currentTimeMillis()
        return (288 downTo 0).joinToString(",", "[", "]") { """[${now - it * 300_000L},"${60 - it * 0.05}","${60.5 - it * 0.05}","${59.5 - it * 0.05}","${60 - it * 0.05}"]""" }
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun tap(text: String) {
        waitFor(text)
        rule.onNodeWithText(text).performClick()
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

    private fun openWallet(): AppModel {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network)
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

        waitFor("$110.00")
        waitFor("Bonk")
        return model
    }

    @Test
    fun chartFollowsTheFinger() {
        openWallet()
        tap("Solana")
        waitFor("$50.00")
        rule.waitUntil(20_000) { rule.onAllNodes(hasContentDescription("Chart, +", substring = true)).fetchSemanticsNodes().size == 1 }
        for (button in listOf("Show candles", "Hide candles")) {
            rule.onNode(hasContentDescription("Chart, +", substring = true)).performTouchInput {
                down(center)
                advanceEventTime(200)
                moveTo(percentOffset(0.25f, 0.5f))
            }
            rule.waitUntil(5_000) { rule.onAllNodesWithText("$50.00").fetchSemanticsNodes().isEmpty() }
            rule.onAllNodes(hasText("hours ago", substring = true)).assertCountEquals(1)
            rule.onNode(hasContentDescription("Chart, +", substring = true)).performTouchInput { up() }
            waitFor("$50.00")
            rule.onNodeWithContentDescription(button).performClick()
        }
        rule.onNodeWithContentDescription("Show candles").assertIsDisplayed()
        tap("1H")
        rule.waitUntil(20_000) { rule.onAllNodes(hasContentDescription("past hour", substring = true)).fetchSemanticsNodes().size == 1 }
    }

    @Test
    fun sendsSolFromStartToEnd() {
        val model = openWallet()
        rule.onNodeWithContentDescription("Settings").performClick(); waitFor("Lock now"); rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("More actions").performClick(); waitFor("Scan")
        rule.onNodeWithContentDescription("Close actions").performClick(); rule.waitUntil(5_000) { rule.onAllNodesWithText("Scan").fetchSemanticsNodes().isEmpty() }
        tap("Search tokens"); rule.onNodeWithContentDescription("Search tokens").performTextInput("bon"); waitFor("Your tokens"); waitFor("Bonk")
        rule.onNodeWithContentDescription("Back").performClick(); waitFor("$110.00")
        tap("Activity"); waitFor("No activity yet.")
        tap("Home"); waitFor("$110.00")
        rule.onNodeWithText("1,000,000 BONK").assertExists()
        rule.onNodeWithContentDescription("Hide amounts").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("$110.00").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithContentDescription("Show amounts").performClick()

        if (model.glassy) return sendsInTheNewLook(model)
        tap("Send")
        waitFor("Search")
        tap("SOL")
        rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription("Solana address").fetchSemanticsNodes().size == 1 }
        rule.onNodeWithContentDescription("Solana address").performTextInput(friend)
        rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription("Continue to ${Address.short(friend)}").fetchSemanticsNodes().size == 1 }
        rule.onNodeWithContentDescription("Continue to ${Address.short(friend)}").performClick()
        waitFor("Enter an amount")
        rule.onNodeWithText(Address.short(friend)).assertIsDisplayed()
        rule.runOnUiThread { listOf('2', '5').forEach { model.sending?.press(it) } }
        waitFor("$25")
        waitFor("0.5 SOL")
        listOf("25%", "50%", "100%", "7", "Review").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        val order = listOf(
            rule.onNodeWithContentDescription("Back"), rule.onNodeWithText("$25"), rule.onNodeWithText("0.5 SOL"), rule.onNodeWithText("50%"),
            rule.onNodeWithText("1"), rule.onNodeWithText("0"), rule.onNodeWithText("Review"),
        ).map { it.getUnclippedBoundsInRoot() }
        println("SendLayout ${order.joinToString { "${it.top.value.toInt()}-${it.bottom.value.toInt()}" }}")
        order.zipWithNext { upper, lower -> assertTrue("$upper overlaps $lower", upper.bottom.value <= lower.top.value + 1) }
        rule.onNodeWithContentDescription("Enter the amount in SOL").performClick()
        waitFor("0.5 SOL")
        waitFor("$25.00")
        rule.onNodeWithContentDescription("Enter the amount in dollars").performClick()
        tap("100%")
        waitFor("1.999994995 SOL")
        tap("25%")
        waitFor("0.49 SOL")
        rule.runOnUiThread { listOf('<', '5').forEach { if (it == '<') repeat(3) { model.sending?.erase() } else model.sending?.press(it) } }
        waitFor("$25")
        waitFor("0.5 SOL")
        tap("Review")
        waitFor("Review send")
        waitFor("$25.00")
        waitFor("Sending")
        tap("Recipient")
        waitFor(friend)
        tap("Network fee")
        waitFor("0.000005005 SOL")
        waitFor("1.499994995 SOL")
        rule.onNodeWithContentDescription("Speed, Normal").performScrollTo().performClick()
        waitFor("How fast it goes")
        rule.onNodeWithContentDescription("Push through Jito").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Fast speed").performClick()
        tap("Done")
        waitFor("0.0000051 SOL")
        waitFor("1.4999949 SOL")
        rule.onNodeWithContentDescription("Speed, Fast").assertIsDisplayed()
        assertEquals(0, submitted.get())
        rule.onNodeWithText("Hold to send").performTouchInput {
            down(center)
            advanceEventTime(200)
            up()
        }
        rule.waitForIdle()
        assertEquals(0, submitted.get())
        rule.onNodeWithText("Hold to send").assertIsDisplayed().performTouchInput { down(center) }
        waitFor("Sent")
        assertEquals(1, submitted.get())
        rule.onRoot().performTouchInput { up() }
        tap("Back to wallet")
        waitFor("Bonk")
        rule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top) }
        tap("Bonk")
        waitFor("Token")
        rule.onNodeWithText("Buy more").assertIsDisplayed()
    }

    private fun shown(description: String) = rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1 }

    private fun sendsInTheNewLook(model: AppModel) {
        shot("s0")
        rule.onNodeWithContentDescription("More actions").performClick()
        waitFor("Scan")
        shot("s1")
        rule.onNodeWithContentDescription("Close actions").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Scan").fetchSemanticsNodes().isEmpty() }
        tap("Send")
        shown("Search your coins")
        shot("s2")
        tap("Solana")
        shown("Solana address")
        shot("s3")
        rule.onNodeWithContentDescription("Solana address").performTextInput(friend)
        waitFor("New address")
        shot("s4")
        tap("Continue")
        waitFor("Enter an amount")
        waitFor("To ${Address.short(friend)}")
        shot("s5")
        rule.runOnUiThread { listOf('2', '5').forEach { model.sending?.press(it) } }
        waitFor("$25")
        waitFor("0.5 SOL")
        shot("s6")
        val order = listOf(
            rule.onNodeWithContentDescription("Back"), rule.onNodeWithText("$25"), rule.onNodeWithText("0.5 SOL"), rule.onNodeWithText("50%"),
            rule.onNodeWithText("1"), rule.onNodeWithText("0"), rule.onNodeWithText("Review"),
        ).map { it.getUnclippedBoundsInRoot() }
        order.zipWithNext { upper, lower -> assertTrue("$upper overlaps $lower", upper.bottom.value <= lower.top.value + 1) }
        rule.onNodeWithContentDescription("Enter the amount in SOL").performClick()
        waitFor("0.5 SOL")
        waitFor("$25.00")
        rule.onNodeWithContentDescription("Enter the amount in dollars").performClick()
        tap("Max")
        waitFor("1.999994995 SOL")
        tap("25%")
        waitFor("0.49 SOL")
        rule.runOnUiThread {
            repeat(3) { model.sending?.erase() }
            model.sending?.press('5')
        }
        waitFor("$25")
        tap("Review")
        waitFor("Hold to send")
        waitFor("To ${Address.short(friend)}")
        waitFor("First time")
        waitFor("under $0.01")
        waitFor("$75.00")
        shot("s7")
        assertEquals(5_005L, model.sending?.plan?.fee)
        rule.onNodeWithContentDescription("Speed, Normal").performScrollTo().performClick()
        shown("Fast speed")
        rule.onNodeWithContentDescription("Push through Jito").assertIsNotEnabled()
        shot("s8")
        rule.onNodeWithContentDescription("Fast speed").performClick()
        shown("Speed, Fast")
        rule.waitUntil(20_000) { model.sending?.plan?.fee == 5_100L && model.sending?.checking == false }
        waitFor("Hold to send")
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Fast speed").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Hold to send").performTouchInput {
            down(center)
            advanceEventTime(200)
            up()
        }
        rule.waitForIdle()
        assertEquals(0, submitted.get())
        rule.onNodeWithText("Hold to send").performTouchInput { down(center) }
        waitFor("$25 sent")
        assertEquals(1, submitted.get())
        rule.onRoot().performTouchInput { up() }
        waitFor("Details")
        shot("s9")
        tap("Done")
        waitFor("Bonk")
        rule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top) }
        tap("Bonk")
        waitFor("Buy more")
        shot("s10")
    }
}
