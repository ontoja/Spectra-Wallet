package pl.adixlink.spectra

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.CoinNetwork
import pl.adixlink.spectra.core.CoinTarget
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.LitecoinCoin
import pl.adixlink.spectra.core.LitecoinFees
import pl.adixlink.spectra.core.LitecoinPlan
import pl.adixlink.spectra.core.LitecoinSigned
import java.math.BigInteger

@RunWith(AndroidJUnit4::class)
class FlowRaceTest {
    private fun script(mark: Int) = byteArrayOf(0, 20) + ByteArray(20) { mark.toByte() }

    private inner class Slow : CoinNetwork {
        var gate = CompletableDeferred<Unit>().also { it.complete(Unit) }
        override val chain = Chain.Litecoin
        override val symbol = Holding.LTC
        override val dust = 1_000L
        override val site = "Test"
        override val rhythm = ""
        override val patience = ""
        override val change = script(9)
        override fun read(text: String): CoinTarget = text.toIntOrNull()?.let { CoinTarget.Valid(text, script(it)) } ?: CoinTarget.Wrong("No")
        override fun owns(address: String) = false
        override fun holding(units: BigInteger) = Holding.ltc(units)
        override fun explorer(txid: String) = txid
        override suspend fun fees() = LitecoinFees(1, 2, 3)
        override suspend fun coins(): List<LitecoinCoin> {
            gate.await()
            return listOf(LitecoinCoin("ab".repeat(32), 0, 100_000_000, true))
        }
        override suspend fun broadcast(signed: LitecoinSigned) = signed.txid
        override fun sign(plan: LitecoinPlan, key: ByteArray): LitecoinSigned? = null
    }

    @Test
    fun neverReviewsAnAddressThatChangedMeanwhile() = runBlocking {
        withContext(Dispatchers.Main) {
            val network = Slow()
            val flow = CoinFlow(network, Holding.ltc(BigInteger.valueOf(100_000_000)), CoroutineScope(Dispatchers.Main.immediate))
            flow.address("1")
            if (flow.input.money) flow.toggle()
            flow.press('.')
            flow.press('5')
            var reviews = 0
            network.gate = CompletableDeferred()
            assertTrue(flow.check({ reviews++ }))
            flow.address("2")
            network.gate.complete(Unit)
            while (flow.checking) kotlinx.coroutines.yield()
            assertEquals(0, reviews)
            assertNull(flow.plan)

            network.gate = CompletableDeferred()
            assertTrue(flow.check({ reviews++ }))
            flow.press('1')
            network.gate.complete(Unit)
            while (flow.checking) kotlinx.coroutines.yield()
            assertEquals(0, reviews)

            assertTrue(flow.check({ reviews++ }))
            while (flow.checking) kotlinx.coroutines.yield()
            assertEquals(1, reviews)
            assertNotNull(flow.plan)
            flow.address("1")
            assertFalse(flow.start())
            flow.address("2")
            assertTrue(flow.start())
        }
    }
}
