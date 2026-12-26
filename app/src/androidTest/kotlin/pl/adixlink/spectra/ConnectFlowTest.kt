package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
import pl.adixlink.spectra.ui.ConnectApp
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class ConnectFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val friend = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val blockhash = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val sent = AtomicInteger()
    private var takenOver = false
    @Volatile private var left = 1_899_995_000L
    private lateinit var me: String

    private fun account(program: String, lamports: Long) = """{"owner":"$program","lamports":$lamports,"data":["","base64"]}"""

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement("""[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true}]""")

        override suspend fun post(url: String, body: String): JsonElement {
            val answer = when (Regex("\"method\":\"(\\w+)\"").find(body)?.groupValues?.get(1)) {
                "getMultipleAccounts" -> """{"value":[${account(Programs.SYSTEM, 2_000_000_000)},null]}"""
                "simulateTransaction" -> """{"value":{"err":null,"unitsConsumed":300,"accounts":[${account(if (takenOver) friend else Programs.SYSTEM, left)},${account(Programs.SYSTEM, 100_000_000)}]}}"""
                "sendTransaction" -> "\"x\"".also { sent.incrementAndGet() }
                "getBalance" -> """{"value":2000000000}"""
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getProgramAccounts" -> "[]"
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private val dapp = Dapp("Test dApp", "example.org", null, "Chrome")

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun tap(text: String) {
        waitFor(text)
        rule.waitUntil(20_000) { rule.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).performClick()
    }

    private fun connected(): ConnectModel {
        val application = rule.activity.applicationContext as Application
        lateinit var wallet: AppModel
        rule.runOnUiThread {
            wallet = AppModel(application, network)
            wallet.startNew()
            wallet.finishNoise()
            wallet.phraseWritten("")
            wallet.phraseChecked()
            wallet.pinChosen(PinUse.New, "281946")
        }
        rule.waitUntil(20_000) { wallet.session != null }
        me = wallet.session!!.address
        rule.runOnUiThread { wallet.lock() }
        val model = ConnectModel(application, network, testNetwork = true)
        rule.setContent { ConnectApp(model) {} }
        return model
    }

    private fun pin(digits: String) = digits.forEach { rule.onNodeWithText("$it").performClick() }

    private fun verifies(signature: ByteArray, message: ByteArray) = Ed25519Signer().run {
        init(false, Ed25519PublicKeyParameters(Address.bytes(me), 0))
        update(message, 0, message.size)
        verifySignature(signature)
    }

    private fun transfer(): Pair<ByteArray, ByteArray> {
        val message = Transaction.compile(me, listOf(Instructions.transfer(me, friend, 100_000_000))).message(blockhash)
        return message to Transaction.unsigned(message)
    }

    @Test
    fun connectsAndSignsAfterReview() {
        val model = connected()
        val approved = AtomicReference<String>()
        rule.runOnUiThread { model.take(Plea.Connect(dapp, { approved.set(it) }, {})) }
        waitFor("Test dApp wants to use your wallet")
        pin("281946")
        waitFor("Connect to this app?")
        waitFor("example.org, opened from Chrome")
        tap("Connect")
        rule.waitUntil(5_000) { approved.get() != null }
        assertEquals(me, approved.get())

        val (message, unsigned) = transfer()
        val answer = AtomicReference<SignAnswer>()
        rule.runOnUiThread { model.take(Plea.Sign(dapp, listOf(me), listOf(unsigned), null) { answer.set(it) }) }
        waitFor("Review transaction")
        waitFor("−0.1 SOL")
        waitFor("$5.00")
        waitFor("0.000005 SOL")
        tap("Approve")
        rule.waitUntil(10_000) { answer.get() != null }
        val signed = (answer.get() as SignAnswer.Signed).payloads.single()
        assertArrayEquals(message, signed.copyOfRange(65, signed.size))
        assertTrue(verifies(signed.copyOfRange(1, 65), message))
        waitFor("Signed. Go back to Test dApp to continue.")
    }

    @Test
    fun looksAgainWhenTheResultChanges() {
        val model = connected()
        val (_, unsigned) = transfer()
        val answer = AtomicReference<SignAnswer>()
        rule.runOnUiThread { model.take(Plea.Sign(dapp, listOf(me), listOf(unsigned), SendOptions(false, null, null, false)) { answer.set(it) }) }
        pin("281946")
        waitFor("−0.1 SOL")
        rule.runOnUiThread { model.approvals.approve(Stage.Checking) }
        waitFor("−0.1 SOL")
        left = 399_995_000L
        tap("Approve")
        waitFor("The result changed since you opened this. Read it again before you approve.")
        waitFor("−1.6 SOL")
        assertEquals(null, answer.get())
        assertEquals(0, sent.get())
        tap("Approve")
        rule.waitUntil(10_000) { answer.get() != null }
        assertEquals(1, sent.get())
    }

    @Test
    fun refusesWhatItShouldNotSign() {
        val model = connected()
        val (message, unsigned) = transfer()
        val first = AtomicReference<SignAnswer>()
        rule.runOnUiThread { model.take(Plea.Message(dapp, listOf(me), listOf(message)) { first.set(it) }) }
        pin("281946")
        waitFor("This message is really a transaction. Spectra refused to sign it.")
        assertEquals(SignAnswer.Declined, first.get())

        val second = AtomicReference<SignAnswer>()
        rule.runOnUiThread { model.take(Plea.Sign(dapp, listOf(friend), listOf(unsigned), null) { second.set(it) }) }
        waitFor("This app needs to connect again.")
        assertEquals(SignAnswer.NotAllowed, second.get())

        takenOver = true
        val third = AtomicReference<SignAnswer>()
        rule.runOnUiThread { model.take(Plea.Sign(dapp, listOf(me), listOf(unsigned), null) { third.set(it) }) }
        waitFor("Spectra blocked this. It would give control of your wallet or tokens to someone else.")
        rule.onNodeWithText("Approve").assertIsNotEnabled()
        tap("Reject")
        assertEquals(SignAnswer.Declined, third.get())
        waitFor("Rejected. Nothing was signed.")
    }

    @Test
    fun signsMessagesAndSendsTransactions() {
        val model = connected()
        val text = "example.org wants you to sign in with your Solana account:\n${friend}\n\nWelcome".toByteArray()
        val signedIn = AtomicReference<SignAnswer>()
        rule.runOnUiThread { model.take(Plea.Message(dapp, listOf(me), listOf(text)) { signedIn.set(it) }) }
        pin("281946")
        waitFor("Sign in to example.org")
        waitFor("This sign-in is for a different wallet.")
        tap("Sign")
        rule.waitUntil(10_000) { signedIn.get() != null }
        val payload = (signedIn.get() as SignAnswer.Signed).payloads.single()
        assertArrayEquals(text, payload.copyOf(text.size))
        assertTrue(verifies(payload.copyOfRange(text.size, payload.size), text))

        val (_, unsigned) = transfer()
        val answer = AtomicReference<SignAnswer>()
        rule.runOnUiThread { model.take(Plea.Sign(dapp, listOf(me), listOf(unsigned), SendOptions(false, null, null, false)) { answer.set(it) }) }
        waitFor("Spectra sends it")
        tap("Approve")
        rule.waitUntil(10_000) { answer.get() != null }
        val signatures = (answer.get() as SignAnswer.Sent).signatures
        assertEquals(1, sent.get())
        assertEquals(64, signatures.single().size)
        waitFor("Sent. Go back to Test dApp to see it.")
    }
}
