package pl.adixlink.spectra

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.solana.mobilewalletadapter.clientlib.protocol.JsonRpc20Client
import com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient
import com.solana.mobilewalletadapter.common.ProtocolContract
import com.solana.mobilewalletadapter.clientlib.scenario.LocalAssociationIntentCreator
import com.solana.mobilewalletadapter.clientlib.scenario.LocalAssociationScenario
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Base58
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ConnectEndToEndTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var me: String

    @After
    fun clean() {
        context.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { context.deleteSharedPreferences(it) }
        context.databaseList().forEach { context.deleteDatabase(it) }
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun tap(text: String) {
        waitFor(text)
        rule.waitUntil(20_000) { rule.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).performClick()
    }

    private fun wallet() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        lateinit var model: AppModel
        instrumentation.runOnMainSync {
            model = AppModel(context.applicationContext as Application)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
        }
        val until = System.currentTimeMillis() + 20_000
        while (model.session == null && System.currentTimeMillis() < until) Thread.sleep(100)
        me = checkNotNull(model.session).address
        instrumentation.runOnMainSync { model.lock() }
    }

    private fun connect(): Pair<LocalAssociationScenario, MobileWalletAdapterClient> {
        val scenario = LocalAssociationScenario(30_000)
        val intent = LocalAssociationIntentCreator.createAssociationIntent(null, scenario.port, scenario.session)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return scenario to scenario.start().get(30, TimeUnit.SECONDS)
    }

    private fun pin(digits: String) = digits.forEach { rule.onNodeWithText("$it").performClick() }

    @Test
    fun authorizesAndSignsAMessageOverMobileWalletAdapter() {
        wallet()
        val (scenario, client) = connect()
        val asked = client.authorize(Uri.parse("https://example.org"), null, "Test dApp", "solana:devnet", null, null, null, null)
        waitFor("Test dApp wants to use your wallet")
        pin("281946")
        waitFor("Connect to this app?")
        tap("Connect")
        val authorization = asked.get(20, TimeUnit.SECONDS) as MobileWalletAdapterClient.AuthorizationResult
        assertEquals(me, Base58.encode(authorization.accounts.single().publicKey))
        assertTrue(authorization.authToken.isNotEmpty())

        val message = "Sign in to Test dApp\nNonce: 7".toByteArray()
        val signing = client.signMessages(arrayOf(message), arrayOf(Address.bytes(me)))
        waitFor("Sign message")
        tap("Sign")
        val signed = (signing.get(20, TimeUnit.SECONDS) as MobileWalletAdapterClient.SignPayloadsResult).signedPayloads.single()
        assertArrayEquals(message, signed.copyOf(message.size))
        val verified = Ed25519Signer().run {
            init(false, Ed25519PublicKeyParameters(Address.bytes(me), 0))
            update(message, 0, message.size)
            verifySignature(signed.copyOfRange(message.size, signed.size))
        }
        assertTrue(verified)
        scenario.close().get(10, TimeUnit.SECONDS)
        rule.waitUntil(20_000) {
            try {
                rule.onAllNodesWithText("Sign message").fetchSemanticsNodes().isEmpty()
            } catch (_: IllegalStateException) {
                true
            }
        }
    }

    @Test
    fun refusesAnotherNetwork() {
        wallet()
        val (scenario, client) = connect()
        try {
            client.authorize(Uri.parse("https://example.org"), null, "Test dApp", "solana:mainnet", null, null, null, null).get(20, TimeUnit.SECONDS)
            fail()
        } catch (expected: ExecutionException) {
            assertEquals(ProtocolContract.ERROR_CLUSTER_NOT_SUPPORTED, (expected.cause as JsonRpc20Client.JsonRpc20RemoteException).code)
        }
        scenario.close().get(10, TimeUnit.SECONDS)
    }
}
