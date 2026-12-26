package pl.adixlink.spectra

import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Mnemonic
import pl.adixlink.spectra.core.Secret
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class FingerprintTest {
    @get:Rule
    val rule = ActivityScenarioRule(MainActivity::class.java)

    private fun <T> onScreen(work: (MainActivity, (T) -> Unit) -> Unit): T {
        val result = CompletableFuture<T>()
        rule.scenario.onActivity { activity -> work(activity) { result.complete(it) } }
        return result.get(30, TimeUnit.SECONDS)
    }

    @Test
    fun savesAndOpensTheWallet() {
        lateinit var fingerprint: Fingerprint
        rule.scenario.onActivity { fingerprint = Fingerprint(it) }
        assumeTrue(fingerprint.available)
        val secret = Secret(Mnemonic.newEntropy(24), "extra")
        assertTrue(onScreen { activity, done -> fingerprint.enable(activity, secret, done) })
        val opened = onScreen<FingerprintResult> { activity, done -> fingerprint.open(activity, done = done) }
        assertTrue(opened is FingerprintResult.Opened)
        val restored = (opened as FingerprintResult.Opened).secret
        assertArrayEquals(secret.entropy, restored.entropy)
        assertEquals("extra", restored.passphrase)
        fingerprint.disable()
    }
}
