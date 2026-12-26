package pl.adixlink.spectra

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Mnemonic
import pl.adixlink.spectra.core.Secret
import pl.adixlink.spectra.core.Vault
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@RunWith(AndroidJUnit4::class)
class LinkTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun intent(page: String) = Intent(Intent.ACTION_VIEW, Uri.parse("spectra://pay?request=${Uri.encode(page)}")).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(context.packageName)

    private fun waitFor(text: String) = rule.waitUntil(30_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    @After
    fun clean() {
        context.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { context.deleteSharedPreferences(it) }
    }

    @Test
    fun browserLinksReachTheRunningKyvro() {
        val page = "http://localhost:3000/pay/pay_000000000000000000000000"
        val status = try {
            (URL(page.replace("/pay/pay", "/api/pay/pay")).openConnection() as HttpURLConnection).apply { connectTimeout = 3_000 }.responseCode
        } catch (_: IOException) {
            0
        }
        assumeTrue("Kyvro isn’t running", status == 404)
        assertEquals(MainActivity::class.java.name, intent(page).resolveActivity(context.packageManager)?.className)
        Vault(FileStore(context, "vault"), KeystoreKey("spectra.pin").apply { create() }).create(Secret(Mnemonic.newEntropy(12)), "281946")
        ActivityScenario.launch<MainActivity>(intent(page)).use { scenario ->
            waitFor("Your payment opens next.")
            "281946".forEach { rule.onNodeWithText("$it").performClick() }
            waitFor("This payment doesn’t exist. Ask the store for a new one.")
            scenario.onActivity { it.startActivity(intent("https://evil.example/pay/pay_000000000000000000000000")) }
            waitFor("Spectra does not know this payment page.")
        }
    }
}
