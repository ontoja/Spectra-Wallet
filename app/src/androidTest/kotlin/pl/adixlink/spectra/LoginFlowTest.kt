package pl.adixlink.spectra

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.ui.SpectraApp

@RunWith(AndroidJUnit4::class)
class LoginFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val id = "lgn_hKQD8ICe7uj5fCeftYpAj3bD"
    private val site = "http://localhost:3000"
    private val chains = listOf(Chain.Bitcoin, Chain.Litecoin, Chain.Ethereum)
    @Volatile private var posted: String? = null
    @Volatile private var used = ""

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement {
            if ("mempool.space" in url && "/address/" in url) {
                val address = url.substringAfter("/address/").substringBefore('/')
                return Json.parseToJsonElement(if (url.endsWith("/txs") || url.endsWith("/utxo")) "[]" else """{"address":"$address","chain_stats":{"tx_count":${if (address == used) 1 else 0}},"mempool_stats":{}}""")
            }
            if ("api/login/" !in url) throw IOException("offline")
            return Json.parseToJsonElement("""{"object":"login_request","version":1,"mode":"test","id":"$id","origin":"$site","code":"32","nonce":"Hi2v1Rvg4SjGs6HaKYdwCdNB","asks_for":["bitcoin","litecoin","ethereum"],
                "issued_at":"2026-12-22T14:00:00.000Z","expires_at":"2026-12-22T14:05:00.000Z","server_time":"2026-12-22T14:01:00.000Z"}""")
        }

        override suspend fun post(url: String, body: String): JsonElement {
            if ("api/login/" !in url) throw IOException("offline")
            posted = body
            return Json.parseToJsonElement("""{"ok":true}""")
        }
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun shot(name: String) {
        Thread.sleep(700)
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(rule.activity.getExternalFilesDir(null), "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun signIn(model: AppModel, pin: String, name: String): Map<String, String> {
        posted = null
        rule.runOnUiThread {
            model.lock()
            model.openLogin("$site/login/$id")
        }
        waitFor("Your sign-in opens next.")
        pin.forEach { digit -> rule.onNodeWithText("$digit").performClick() }
        waitFor("The page also gets your addresses")
        val session = model.session!!
        chains.forEach { waitFor(Address.short(session.on(it)!!)) }
        shot(name)
        rule.onNodeWithText("Approve").performClick()
        waitFor("You’re signed in")
        val body = Json.parseToJsonElement(posted!!).jsonObject
        assertEquals(session.address, body["address"]!!.jsonPrimitive.content)
        val sent = body["addresses"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(chains.associate { it.name.lowercase() to session.on(it)!! }, sent)
        rule.runOnUiThread { model.leaveLogin() }
        return sent + ("solana" to session.address)
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    @Test
    fun sharesTheAddressesOfTheWalletThatSigns() {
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
        rule.waitUntil(20_000) { model.screen in listOf(Screen.Ready, Screen.Wallet) }
        rule.runOnUiThread {
            used = model.session!!.on(Chain.Bitcoin)!!
            model.openWallet()
            model.toggleFreshBitcoin()
        }
        rule.waitUntil(30_000) { model.address(Chain.Bitcoin) != used }
        val first = signIn(model, "281946", "l1")

        rule.runOnUiThread { model.confirm("281946", Guarded.DuressOn) }
        rule.waitUntil(20_000) { model.screen == Screen.ExtraWord }
        rule.runOnUiThread {
            model.extraWordChosen("Blue Horse 7")
            model.pinChosen(PinUse.Duress, "730518")
        }
        rule.waitUntil(20_000) { !model.busy && model.session?.secret?.passphrase == "Blue Horse 7" }
        val main = signIn(model, "281946", "l2")
        val small = signIn(model, "730518", "l3")
        assertEquals(first, small)
        main.forEach { (network, address) -> assertNotEquals(address, small[network]) }
    }
}
