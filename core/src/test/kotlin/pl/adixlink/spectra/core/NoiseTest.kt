package pl.adixlink.spectra.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Random

class NoiseTest {
    private val dice = Random(7)

    private class Fixed(private val value: Byte) : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) = bytes.fill(value)
    }

    private fun grain(spread: Double, base: ShortArray = ShortArray(SAMPLES) { 64 }) = ShortArray(SAMPLES) { (base[it] + dice.nextGaussian() * spread).toInt().toShort() }

    @Test
    fun tremblingPixelsAddUp() {
        val noise = Noise()
        repeat(70) { noise.add(grain(6.0)) }
        assertTrue(noise.enough)
        assertEquals(1f, noise.part)
        assertEquals(64, noise.take().size)
        assertEquals(0.0, noise.bits, 0.0)
    }

    @Test
    fun fixedErrorsCountForNothing() {
        val pattern = grain(40.0)
        val noise = Noise()
        repeat(200) { noise.add(pattern) }
        assertEquals(0.0, noise.bits, 0.0)
        assertFalse(noise.enough)
    }

    @Test
    fun smoothedPictureCountsForNothing() {
        val noise = Noise()
        repeat(200) { noise.add(ShortArray(SAMPLES) { if (dice.nextInt(20) == 0) 1 else 0 }) }
        assertEquals(0.0, noise.bits, 0.0)
    }

    @Test
    fun wholePictureGettingBrighterCountsForNothing() {
        val noise = Noise()
        repeat(200) { step -> noise.add(ShortArray(SAMPLES) { (step * 3).toShort() }) }
        assertEquals(0.0, noise.bits, 0.0)
    }

    @Test
    fun oneDifferentPixelChangesThePool() {
        val frame = grain(6.0)
        val changed = frame.copyOf().also { it[9] = (it[9] + 1).toShort() }
        assertFalse(Noise().apply { add(frame) }.take().contentEquals(Noise().apply { add(changed) }.take()))
    }

    @Test
    fun wordsDependOnBothSources() {
        for (size in Mnemonic.SIZES) {
            val one = ByteArray(64) { 1 }
            val two = ByteArray(64) { 2 }
            val words = Mnemonic.newEntropy(size, one, Fixed(5))
            assertEquals(size / 3 * 4, words.size)
            assertArrayEquals(words, Mnemonic.newEntropy(size, one, Fixed(5)))
            assertFalse(words.contentEquals(Mnemonic.newEntropy(size, two, Fixed(5))))
            assertFalse(words.contentEquals(Mnemonic.newEntropy(size, one, Fixed(6))))
            assertFalse(Mnemonic.newEntropy(size, one).contentEquals(Mnemonic.newEntropy(size, one)))
            assertArrayEquals(words, (Mnemonic.check(Mnemonic.toWords(words)) as PhraseCheck.Valid).entropy)
        }
    }

    private companion object {
        const val SAMPLES = 65_536
    }
}
