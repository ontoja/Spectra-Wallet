package pl.adixlink.spectra

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.Instructions
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.core.Transaction
import pl.adixlink.spectra.ui.SpectraApp
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class BrowserTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val friend = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val blockhash = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val sent = AtomicInteger()
    private lateinit var me: String

    private fun account(program: String, lamports: Long) = """{"owner":"$program","lamports":$lamports,"data":["","base64"]}"""

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement("""[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true}]""")

        override suspend fun post(url: String, body: String): JsonElement {
            val answer = when (Regex("\"method\":\"(\\w+)\"").find(body)?.groupValues?.get(1)) {
                "getMultipleAccounts" -> """{"value":[${account(Programs.SYSTEM, 2_000_000_000)},null]}"""
                "simulateTransaction" -> """{"value":{"err":null,"unitsConsumed":300,"accounts":[${account(Programs.SYSTEM, 1_899_995_000)},${account(Programs.SYSTEM, 100_000_000)}]}}"""
                "sendTransaction" -> "\"x\"".also { sent.incrementAndGet() }
                "getBalance" -> """{"value":2000000000}"""
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getProgramAccounts" -> "[]"
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private val page = """
        <!doctype html><html><head><title>Example dApp</title></head><body style="background:#123;color:#fff">Example dApp
        <script>
        window.log = [];
        window.found = null;
        var api = { register: function (wallet) { if (wallet.name === 'Spectra') window.found = wallet; return function () {}; } };
        window.addEventListener('wallet-standard:register-wallet', function (event) { event.detail(api); });
        window.dispatchEvent(new CustomEvent('wallet-standard:app-ready', { detail: api }));
        function bytes(text) { var raw = atob(text); var out = new Uint8Array(raw.length); for (var i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i); return out; }
        function text(data) { var out = ''; for (var i = 0; i < data.length; i++) out += String.fromCharCode(data[i]); return btoa(out); }
        function note(tag) { return function (value) { window.log.push(tag + ':' + value); }; }
        function fail(error) { window.log.push('error:' + error.code); }
        </script></body></html>
    """.trimIndent()

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings", "browser").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun tap(text: String) {
        waitFor(text)
        rule.waitUntil(20_000) { rule.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).performClick()
    }

    private fun find(view: View): WebView? = view as? WebView ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }

    private fun js(script: String): String {
        val done = CountDownLatch(1)
        var result = "null"
        rule.runOnUiThread {
            val web = find(rule.activity.window.decorView)
            if (web == null) done.countDown() else web.evaluateJavascript(script) {
                result = it
                done.countDown()
            }
        }
        done.await(10, TimeUnit.SECONDS)
        return result
    }

    private fun run(script: String) {
        js("window.log = []; $script; 0")
    }

    private fun logged(prefix: String): String {
        var found = ""
        rule.waitUntil(20_000) {
            val log = js("window.log ? window.log.join('|') : ''").takeIf { it != "null" }?.let { Json.parseToJsonElement(it).jsonPrimitive.content }.orEmpty()
            found = log.split('|').firstOrNull { it.startsWith(prefix) }.orEmpty()
            found.isNotEmpty() || log.startsWith("error:") && !prefix.startsWith("error:")
        }
        assertTrue("expected $prefix, got $found", found.startsWith(prefix))
        return found.removePrefix(prefix)
    }

    private fun verifies(signature: ByteArray, message: ByteArray) = Ed25519Signer().run {
        init(false, Ed25519PublicKeyParameters(Address.bytes(me), 0))
        update(message, 0, message.size)
        verifySignature(signature)
    }

    private fun opened(): AppModel {
        val application = rule.activity.applicationContext as Application
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(application, network)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
        }
        rule.waitUntil(20_000) { model.session != null }
        me = model.session!!.address
        model.browser.serve = { url -> page.takeIf { url == "https://example.org/" } }
        rule.setContent { SpectraApp(model) }
        rule.runOnUiThread { model.openTab(Screen.Explore) }
        waitFor("Popular on Solana")
        rule.onNodeWithContentDescription("Search or type a site").performTextInput("example.org/")
        rule.onNodeWithContentDescription("Search or type a site").performImeAction()
        rule.waitUntil(20_000) { js("window.found ? window.found.name : ''") == "\"Spectra\"" }
        val height = js("(function () { var box = document.createElement('div'); box.style.cssText = 'position:fixed;top:0;height:100vh'; document.body.appendChild(box); var size = box.getBoundingClientRect().height; box.remove(); return size; })()")
        assertTrue("page height was $height", height.toDouble() > 100)
        return model
    }

    @Test
    fun connectsSignsAndRefusesOnASite() {
        val model = opened()
        waitFor("example.org")
        val features = "window.found.features"

        run("$features['solana:signMessage'].signMessage({ account: { address: '$me' }, message: new Uint8Array([1]) }).then(note('x'), fail)")
        logged("error:4100")
        run("$features['standard:connect'].connect({ silent: true }).then(function (r) { window.log.push('silent:' + r.accounts.length); }, fail)")
        assertEquals("0", logged("silent:"))

        run("$features['standard:connect'].connect().then(function (r) { window.log.push('connected:' + r.accounts[0].address + ':' + window.found.accounts.length); }, fail)")
        waitFor("Connect to this app?")
        waitFor("Check that example.org is the site you meant to open. Fake sites often copy real ones.")
        tap("Connect")
        assertEquals("$me:1", logged("connected:"))
        assertTrue(model.browser.trusted("https://example.org", me))

        val message = Transaction.compile(me, listOf(Instructions.transfer(me, friend, 100_000_000))).message(blockhash)
        val unsigned = Base64.getEncoder().encodeToString(Transaction.unsigned(message))
        val ask = "{ account: window.found.accounts[0], transaction: bytes('$unsigned'), chain: 'solana:devnet' }"
        run("$features['solana:signTransaction'].signTransaction($ask).then(function (r) { note('signed')(text(r[0].signedTransaction)); }, fail)")
        waitFor("Review transaction")
        waitFor("−0.1 SOL")
        tap("Approve")
        val signed = Base64.getDecoder().decode(logged("signed:"))
        assertArrayEquals(message, signed.copyOfRange(65, signed.size))
        assertTrue(verifies(signed.copyOfRange(1, 65), message))

        run("$features['solana:signTransaction'].signTransaction($ask).then(note('x'), fail)")
        tap("Reject")
        logged("error:4001")

        run("$features['solana:signAndSendTransaction'].signAndSendTransaction({ account: window.found.accounts[0], transaction: bytes('$unsigned'), chain: 'solana:mainnet' }).then(note('x'), fail)")
        logged("error:4901")

        run("$features['solana:signMessage'].signMessage({ account: window.found.accounts[0], message: new TextEncoder().encode('Hello from example.org') }).then(function (r) { note('message')(text(r[0].signature) + ':' + new TextDecoder().decode(r[0].signedMessage)); }, fail)")
        tap("Sign")
        val (signature, text) = logged("message:").split(':', limit = 2)
        assertEquals("Hello from example.org", text)
        assertTrue(verifies(Base64.getDecoder().decode(signature), text.toByteArray()))

        run("$features['solana:signAndSendTransaction'].signAndSendTransaction($ask).then(function (r) { note('sent')(text(r[0].signature)); }, fail)")
        waitFor("Spectra sends it")
        tap("Approve")
        assertEquals(64, Base64.getDecoder().decode(logged("sent:")).size)
        assertEquals(1, sent.get())

        run("$features['standard:disconnect'].disconnect().then(function () { window.log.push('gone:' + window.found.accounts.length); }, fail)")
        assertEquals("0", logged("gone:"))
        assertFalse(model.browser.trusted("https://example.org", me))
    }
}
