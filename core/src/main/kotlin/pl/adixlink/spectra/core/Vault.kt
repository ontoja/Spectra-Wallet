package pl.adixlink.spectra.core

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface VaultStore {
    fun read(): ByteArray?
    fun write(bytes: ByteArray)
}

fun interface DeviceKey {
    fun mac(data: ByteArray): ByteArray
}

fun interface PinKdf {
    fun derive(pin: String, salt: ByteArray): ByteArray
}

class Argon2Kdf(private val memoryKib: Int = 32 * 1024, private val passes: Int = 3) : PinKdf {
    override fun derive(pin: String, salt: ByteArray): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(memoryKib)
            .withIterations(passes)
            .withParallelism(1)
            .withSalt(salt)
            .build()
        return ByteArray(32).also { Argon2BytesGenerator().apply { init(parameters) }.generateBytes(pin.toByteArray(), it) }
    }
}

enum class VaultChange { Done, WrongPin, PinTaken }

class Vault(
    private val store: VaultStore,
    private val deviceKey: DeviceKey,
    private val kdf: PinKdf = Argon2Kdf(),
    private val random: SecureRandom = SecureRandom(),
) {
    private class Contents(val salt: ByteArray, val slots: List<ByteArray>)
    private class Opened(val index: Int, val secret: Secret, val contents: Contents)

    val exists: Boolean get() = store.read() != null

    fun create(secret: Secret, pin: String) {
        requirePin(pin)
        val salt = noise(SALT)
        val index = random.nextInt(2)
        val slots = List(2) { if (it == index) seal(secret, it, stretch(pin, salt)) else noise(SLOT) }
        save(Contents(salt, slots))
    }

    fun open(pin: String): Secret? = unlock(pin)?.secret

    fun enableDuress(pin: String, duressPin: String, passphrase: String): VaultChange {
        requirePin(duressPin)
        require(passphrase.isNotEmpty())
        if (pin == duressPin) return VaultChange.PinTaken
        val opened = unlock(pin) ?: return VaultChange.WrongPin
        val main = opened.secret.copy(passphrase = passphrase, duress = true)
        val small = opened.secret.copy(passphrase = "", duress = false)
        val salt = opened.contents.salt
        replace(opened) { index ->
            if (index == opened.index) seal(main, index, stretch(pin, salt)) else seal(small, index, stretch(duressPin, salt))
        }
        return VaultChange.Done
    }

    fun disableDuress(pin: String): VaultChange {
        val opened = unlock(pin) ?: return VaultChange.WrongPin
        replace(opened) { index ->
            if (index == opened.index) seal(opened.secret.copy(duress = false), index, stretch(pin, opened.contents.salt)) else noise(SLOT)
        }
        return VaultChange.Done
    }

    fun changePin(pin: String, newPin: String): VaultChange {
        requirePin(newPin)
        val opened = unlock(pin) ?: return VaultChange.WrongPin
        val stretched = stretch(newPin, opened.contents.salt)
        val other = 1 - opened.index
        if (opened.secret.duress && unseal(opened.contents.slots[other], other, stretched) != null) return VaultChange.PinTaken
        replace(opened) { index -> if (index == opened.index) seal(opened.secret, index, stretched) else opened.contents.slots[index] }
        return VaultChange.Done
    }

    private fun unlock(pin: String): Opened? {
        val contents = load() ?: return null
        val stretched = stretch(pin, contents.salt)
        val opened = contents.slots.mapIndexed { index, slot -> unseal(slot, index, stretched)?.let { Opened(index, it, contents) } }.filterNotNull()
        return opened.firstOrNull { !it.secret.duress } ?: opened.firstOrNull()
    }

    private fun replace(opened: Opened, slot: (Int) -> ByteArray) = save(Contents(opened.contents.salt, List(2, slot)))

    private fun stretch(pin: String, salt: ByteArray) = kdf.derive(pin, salt)

    private fun slotKey(index: Int, stretched: ByteArray) = SecretKeySpec(deviceKey.mac(stretched + index.toByte()), "AES")

    private fun cipher(mode: Int, index: Int, stretched: ByteArray, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, slotKey(index, stretched), GCMParameterSpec(128, nonce))
        updateAAD(byteArrayOf(VERSION, index.toByte()))
    }

    private fun seal(secret: Secret, index: Int, stretched: ByteArray): ByteArray {
        val nonce = noise(NONCE)
        val plain = secret.encode()
        return (nonce + cipher(Cipher.ENCRYPT_MODE, index, stretched, nonce).doFinal(plain)).also { plain.fill(0) }
    }

    private fun unseal(slot: ByteArray, index: Int, stretched: ByteArray): Secret? {
        val cipher = cipher(Cipher.DECRYPT_MODE, index, stretched, slot.copyOf(NONCE))
        val plain = try {
            cipher.doFinal(slot, NONCE, slot.size - NONCE)
        } catch (_: GeneralSecurityException) {
            return null
        }
        return Secret.decode(plain).also { plain.fill(0) }
    }

    private fun noise(size: Int) = ByteArray(size).also(random::nextBytes)

    private fun save(contents: Contents) = store.write(byteArrayOf(VERSION) + contents.salt + contents.slots[0] + contents.slots[1])

    private fun load(): Contents? {
        val bytes = store.read() ?: return null
        check(bytes.size == FILE && bytes[0] == VERSION)
        val first = 1 + SALT
        return Contents(
            salt = bytes.copyOfRange(1, first),
            slots = listOf(bytes.copyOfRange(first, first + SLOT), bytes.copyOfRange(first + SLOT, FILE)),
        )
    }

    private fun requirePin(pin: String) = require(pin.length == PIN_LENGTH && pin.all { it in '0'..'9' })

    companion object {
        const val PIN_LENGTH = 6
        private const val VERSION: Byte = 1
        private const val SALT = 16
        private const val NONCE = 12
        private const val SLOT = NONCE + Secret.SIZE + 16
        private const val FILE = 1 + SALT + 2 * SLOT
    }
}
