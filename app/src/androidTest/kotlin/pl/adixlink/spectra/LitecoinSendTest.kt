package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
import pl.adixlink.spectra.core.Bech32
import pl.adixlink.spectra.core.Hashes
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.ui.SpectraApp

@RunWith(AndroidJUnit4::class)
class LitecoinSendTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val friend = Bech32.segwit("tltc", 0, ByteArray(20) { 7 })
    @Volatile private var broadcast: String? = null

    private fun address(url: String) = url.substringAfter("/address/").substringBefore('/')

    @Volatile
    private var mine = ""

    @Volatile
    private var busy = true

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true}]"""
                "ticker/24hr" in url -> """{"lastPrice":"80.00","priceChangePercent":"2.5"}"""
                "unspent=true" in url -> """[{"mintTxid":"${"ab".repeat(32)}","mintIndex":1,"mintHeight":100,"spentHeight":-2,"value":50000000},{"mintTxid":"${"cd".repeat(32)}","mintIndex":0,"mintHeight":-1,"spentHeight":-2,"value":1000000}]"""
                "/txs" in url -> """[{"mintTxid":"${"ab".repeat(32)}","mintHeight":100,"spentTxid":"","spentHeight":-2,"value":50000000}]""".also { mine = address(url) }
                "/coins" in url -> """{"inputs":[{"address":"$friend","value":50000200}],"outputs":[{"address":"false","value":0},{"address":"$mine","value":50000000}]}"""
                "bitcore.io" in url && "/tx/" in url -> """{"txid":"${url.substringAfter("/tx/")}","blockHeight":100,"blockTime":"2023-11-14T22:13:20.000Z","fee":200}"""
                "/fee/" in url && !busy -> """{"feerate":0.00001}"""
                "/fee/" in url -> """{"feerate":${mapOf("2" to "0.00004", "6" to "0.00002")[url.substringAfterLast('/')] ?: "0.00001"}}"""
                "klines" in url -> "[]"
                else -> """{"prices":[[1,40],[2,45]]}"""
            },
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("bitcore.io" in url) {
                val hex = body.substringAfter("\"rawTx\":\"").substringBefore('"')
                broadcast = hex
                return Json.parseToJsonElement("""{"txid":"${txid(hex)}"}""")
            }
            val answer = when (Regex("\"method\":\"(\\w+)\"").find(body)?.groupValues?.get(1)) {
                "getBalance" -> """{"value":2000000000}"""
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getProgramAccounts" -> "[]"
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private fun txid(hex: String): String {
        val raw = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        var at = 6
        fun byte() = raw[at++].toInt() and 0xff
        repeat(byte()) {
            at += 36
            val script = byte()
            at += script + 4
        }
        repeat(byte()) {
            at += 8
            val script = byte()
            at += script
        }
        val base = raw.copyOfRange(0, 4) + raw.copyOfRange(6, at) + raw.copyOfRange(raw.size - 4, raw.size)
        return Hashes.double(base).reversedArray().joinToString("") { "%02x".format(it) }
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun shown(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1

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
        listOf("attempts", "settings", "payments").forEach { rule.activity.deleteSharedPreferences(it) }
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
        waitFor("0.51 LTC")
        return model
    }

    @Test
    fun saysWhenEverySpeedCostsTheSame() {
        val model = openWallet()
        val note = "Litecoin isn’t busy, so every speed costs the same right now."
        fun notes() = rule.onAllNodes(hasText(note, substring = true)).fetchSemanticsNodes().size
        listOf(true, false).forEach { glass ->
            listOf(true, false).forEach { rush ->
                busy = rush
                rule.runOnUiThread {
                    model.chooseLook(glass)
                    model.openSend(model.feed!!.litecoin!!)
                }
                rule.waitUntil(20_000) { model.coinSending?.loaded == true }
                rule.runOnUiThread { model.openSpeed() }
                rule.waitUntil(20_000) { shown("Fast speed") }
                assertEquals("glass $glass, busy $rush", if (rush) 0 else 1, notes())
                if (!rush) shot("same-${if (glass) "new" else "classic"}")
                rule.runOnUiThread {
                    model.closeSpeed()
                    model.back()
                }
                rule.waitUntil(20_000) { !shown("Fast speed") && model.screen == Screen.Wallet }
            }
        }
        rule.runOnUiThread { model.chooseLook(true) }
    }

    @Test
    fun receivesAndSendsLitecoin() {
        val model = openWallet()
        waitFor("$140.80")
        val mine = model.session?.litecoin.orEmpty()
        assertTrue(mine, mine.startsWith("tltc1q"))

        tap("Receive")
        rule.waitUntil(20_000) { shown("Receive on Litecoin") }
        shot("r1")
        rule.onNodeWithContentDescription("Receive on Litecoin").performClick()
        waitFor("Litecoin test network. Send only test LTC here.")
        rule.onNodeWithContentDescription("QR code with your Litecoin address").assertExists()
        shot("r2")
        if (model.glassy) waitFor(Address.short(mine)) else {
            waitFor("${mine.take(6)}...${mine.takeLast(6)}")
            rule.onNodeWithContentDescription("Show the whole address").performClick()
            waitFor(mine)
        }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil(20_000) { shown("Receive on Solana") }
        rule.onNodeWithContentDescription(if (model.glassy) "Close" else "Back").performClick()

        tap("Send")
        if (model.glassy) {
            rule.waitUntil(20_000) { shown("Search your coins") }
            rule.onNodeWithContentDescription("Search your coins").performTextInput("ltc")
            tap("Litecoin")
        } else {
            waitFor("Search")
            rule.onNodeWithContentDescription("Show Litecoin").performClick()
            rule.waitUntil(5_000) { rule.onAllNodesWithText("SOL").fetchSemanticsNodes().isEmpty() }
            tap("LTC")
        }
        rule.waitUntil(20_000) { shown("Litecoin address") }
        rule.onNodeWithContentDescription("Litecoin address").performTextInput("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")
        waitFor("This is a Bitcoin address. Litecoin sent here would be lost.")
        rule.onNodeWithContentDescription("Clear").performClick()
        rule.onNodeWithContentDescription("Litecoin address").performTextInput(friend)
        if (model.glassy) tap("Continue") else {
            rule.waitUntil(20_000) { shown("Continue to ${Address.short(friend)}") }
            rule.onNodeWithContentDescription("Continue to ${Address.short(friend)}").performClick()
        }
        waitFor("Enter an amount")
        waitFor("0.01 LTC is still confirming and can’t be sent yet.")
        rule.runOnUiThread { listOf('1', '6').forEach { model.coinSending?.press(it) } }
        waitFor("$16")
        waitFor("0.2 LTC")
        tap("Review")
        if (model.glassy) {
            waitFor("Hold to send")
            waitFor("$16")
            assertEquals(282L, model.coinSending?.plan?.fee)
            rule.onNodeWithContentDescription("Speed, Normal").performScrollTo().performClick()
            rule.waitUntil(20_000) { shown("Fast speed") }
            rule.onNodeWithContentDescription("Fast speed").performClick()
            rule.waitUntil(20_000) { shown("Speed, Fast") && model.coinSending?.plan?.fee == 564L && model.coinSending?.checking == false }
            rule.waitUntil(5_000) { !shown("Fast speed") }
        } else {
            waitFor("Review send")
            waitFor("$16.00")
            tap("Recipient")
            waitFor(friend)
            tap("Network fee")
            rule.waitUntil(20_000) { rule.onAllNodes(hasText("0.00000282 LTC", substring = true)).fetchSemanticsNodes().size == 1 }
            rule.onNodeWithContentDescription("Speed, Normal").performScrollTo().performClick()
            waitFor("How fast it goes")
            rule.onNodeWithContentDescription("Fast speed").performClick()
            tap("Done")
            rule.waitUntil(20_000) { rule.onAllNodes(hasText("0.00000564 LTC", substring = true)).fetchSemanticsNodes().size == 1 }
            rule.onNodeWithContentDescription("Speed, Fast").assertExists()
        }
        assertEquals(null, broadcast)
        rule.onNodeWithText("Hold to send").performTouchInput { down(center) }
        waitFor(if (model.glassy) "$16 is on its way" else "Sent")
        rule.onRoot().performTouchInput { up() }
        val hex = broadcast.orEmpty()
        assertTrue(hex, hex.startsWith("02000000000101" + "ab".repeat(32) + "01000000"))
        assertTrue(hex, hex.contains("002d310100000000160014" + "07".repeat(20)))
        assertEquals(model.coinSending?.txid, txid(hex))
        waitFor(if (model.glassy) "Details" else "View on SoChain")
        tap(if (model.glassy) "Done" else "Back to wallet")
        waitFor("Litecoin")
        rule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top) }
        tap("Litecoin")
        rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription("View on SoChain").fetchSemanticsNodes().size + rule.onAllNodesWithText("View on SoChain").fetchSemanticsNodes().size == 1 }
        rule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top) }
        waitFor("Received LTC")
    }
}
