package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.ui.SpectraApp
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class HomeListTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Volatile
    private var litecoinUp = false

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "bitcore.io" in url && !litecoinUp -> throw IOException("502")
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true}]"""
                "ticker/24hr" in url -> """{"lastPrice":"80.00","priceChangePercent":"2.5"}"""
                "bitcore.io" in url || "klines" in url -> "[]"
                else -> """{"prices":[]}"""
            },
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("eth_" in body) throw IOException("offline")
            val answer = when (Regex("\"method\":\"(\\w+)\"").find(body)?.groupValues?.get(1)) {
                "getBalance" -> """{"value":0}"""
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getProgramAccounts" -> "[]"
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }

        override suspend fun postText(url: String, body: String): String = throw IOException("offline")
    }

    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun reach(text: String) {
        rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().indices.last.let { rule.onAllNodes(hasScrollAction())[it].performScrollToNode(hasText(text)) }
        rule.onAllNodesWithText(text).onFirst().assertExists()
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    @Test
    fun listsEveryCoinInAnEmptyWalletAndWhenANetworkIsDown() {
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
        rule.waitUntil(20_000) { count("0 SOL") == 1 && model.feed?.litecoinOffline == true }
        listOf("Solana", "Bitcoin", "Ethereum", "Litecoin").forEach(::reach)
        assertEquals(listOf(Holding.BTC, Holding.ETH, Holding.LTC), model.feed?.waiting?.map { it.id })
        litecoinUp = true
        rule.runOnUiThread { model.feed?.refreshNow() }
        rule.waitUntil(20_000) { model.feed?.litecoin != null }
        reach("0 LTC")
        assertEquals(listOf(Holding.SOL, Holding.LTC), model.feed?.listed?.map { it.id })
    }
}
