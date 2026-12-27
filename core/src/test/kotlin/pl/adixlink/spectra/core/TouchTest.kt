package pl.adixlink.spectra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class TouchTest {
    private val pair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }
    private val key = Web64.of(pair.public.encoded.takeLast(65).toByteArray())
    private val ask = """{"type":"ask","id":"a","kind":"send","amount":"5"}"""

    private fun proof(text: String) = Web64.of(
        Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(text.toByteArray())
            sign()
        },
    )

    @Test
    fun aFingerApprovesExactlyOneRequest() {
        val good = proof("Spectra Touch v1|here|$ask")
        assertTrue(TouchProof.holds("here", ask, good, key))
        assertFalse(TouchProof.holds("there", ask, good, key))
        assertFalse(TouchProof.holds("here", ask.replace("\"5\"", "\"50\""), good, key))
        assertFalse(TouchProof.holds("here", ask, null, key))
        assertFalse(TouchProof.holds("here", ask, "AAAA", key))
        assertFalse(TouchProof.holds("here", ask, good, null))
        assertFalse(TouchProof.holds("here", ask, proof("$ask"), key))
    }

    @Test
    fun onlyARealPointIsAKey() {
        assertNotNull(TouchProof.key(key))
        assertNull(TouchProof.key(Web64.of(ByteArray(65).also { it[0] = 4; it[40] = 9 })))
        assertNull(TouchProof.key(Web64.of(ByteArray(64))))
        assertNull(TouchProof.key("not a key"))
        assertNull(TouchProof.ask("[1]"))
        assertNull(TouchProof.ask("nonsense"))
    }

    @Test
    fun theLimitCountsTheLastDay() {
        val now = 1_000_000L
        val spent = listOf(Spent(now - DayLimit.DAY, 40.0), Spent(now - 60, 30.0))
        assertEquals(20.0, DayLimit.left(50, spent, now), 1e-9)
        assertTrue(DayLimit.allows(50, spent, 20.0, now))
        assertFalse(DayLimit.allows(50, spent, 20.01, now))
        assertFalse(DayLimit.allows(50, spent, 0.0, now))
        assertFalse(DayLimit.allows(50, spent, -5.0, now))
        assertFalse(DayLimit.allows(50, spent, Double.NaN, now))
        assertEquals(0.0, DayLimit.left(20, spent, now), 0.0)
    }
}
