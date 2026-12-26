package pl.adixlink.spectra.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class VaultTest {
    private class MemoryStore(var bytes: ByteArray? = null) : VaultStore {
        override fun read() = bytes
        override fun write(bytes: ByteArray) {
            this.bytes = bytes
        }
    }

    private fun device(key: Byte = 7) = DeviceKey { data ->
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(ByteArray(32) { key }, "HmacSHA256")) }.doFinal(data)
    }

    private val kdf = Argon2Kdf(memoryKib = 64, passes = 1)
    private val store = MemoryStore()
    private val vault = Vault(store, device(), kdf)
    private val entropy = ByteArray(32) { it.toByte() }

    @Test
    fun opensOnlyWithTheRightPin() {
        assertFalse(vault.exists)
        vault.create(Secret(entropy, "zażółć"), "123456")
        val opened = checkNotNull(vault.open("123456"))
        assertArrayEquals(entropy, opened.entropy)
        assertEquals("zażółć", opened.passphrase)
        assertNull(vault.open("123457"))
    }

    @Test
    fun copiedFileIsUselessOnAnotherDevice() {
        vault.create(Secret(entropy), "123456")
        assertNull(Vault(store, device(key = 8), kdf).open("123456"))
    }

    @Test
    fun duressPinOpensTheSmallWallet() {
        vault.create(Secret(entropy), "123456")
        val before = checkNotNull(vault.open("123456"))
        assertEquals(VaultChange.Done, vault.enableDuress("123456", "654321", "extra"))
        val main = checkNotNull(vault.open("123456"))
        val small = checkNotNull(vault.open("654321"))
        assertEquals("extra", main.passphrase)
        assertTrue(main.duress)
        assertEquals("", small.passphrase)
        assertFalse(small.duress)
        assertEquals(before.address(), small.address())
        assertNotEquals(main.address(), small.address())
    }

    @Test
    fun smallWalletLooksLikeAnOrdinaryOne() {
        vault.create(Secret(entropy), "123456")
        val ordinary = checkNotNull(vault.open("123456")).encode()
        val size = store.bytes!!.size
        vault.enableDuress("123456", "654321", "extra")
        assertArrayEquals(ordinary, checkNotNull(vault.open("654321")).encode())
        assertEquals(size, store.bytes!!.size)
    }

    @Test
    fun turningDuressOffRemovesTheSmallWallet() {
        vault.create(Secret(entropy), "123456")
        vault.enableDuress("123456", "654321", "extra")
        assertEquals(VaultChange.Done, vault.disableDuress("123456"))
        assertNull(vault.open("654321"))
        val main = checkNotNull(vault.open("123456"))
        assertEquals("extra", main.passphrase)
        assertFalse(main.duress)
    }

    @Test
    fun pinsCannotCollide() {
        vault.create(Secret(entropy), "123456")
        assertEquals(VaultChange.PinTaken, vault.enableDuress("123456", "123456", "extra"))
        assertEquals(VaultChange.WrongPin, vault.enableDuress("000000", "654321", "extra"))
        vault.enableDuress("123456", "654321", "extra")
        assertEquals(VaultChange.PinTaken, vault.changePin("123456", "654321"))
        assertEquals(VaultChange.Done, vault.changePin("123456", "111111"))
        assertNull(vault.open("123456"))
        assertTrue(checkNotNull(vault.open("111111")).duress)
        assertFalse(checkNotNull(vault.open("654321")).duress)
    }

    @Test
    fun smallWalletWinsWhenItsPinMatchesTheMainOne() {
        vault.create(Secret(entropy), "123456")
        vault.enableDuress("123456", "654321", "extra")
        assertEquals(VaultChange.Done, vault.changePin("654321", "123456"))
        assertFalse(checkNotNull(vault.open("123456")).duress)
    }
}
