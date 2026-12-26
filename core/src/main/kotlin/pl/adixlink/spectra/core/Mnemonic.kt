package pl.adixlink.spectra.core

import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.KeyParameter
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

sealed interface PhraseCheck {
    class Valid(val entropy: ByteArray) : PhraseCheck
    data class UnknownWord(val position: Int) : PhraseCheck
    data object WrongLength : PhraseCheck
    data object WrongOrder : PhraseCheck
}

object Mnemonic {
    val SIZES = listOf(12, 24)
    private const val UNIQUE = 4

    val words: List<String> by lazy {
        val stream = checkNotNull(Mnemonic::class.java.getResourceAsStream("/bip39-english.txt"))
        stream.bufferedReader().useLines { lines -> lines.filter { it.isNotBlank() }.toList() }
    }

    private val index: Map<String, Int> by lazy { words.withIndex().associate { it.value to it.index } }

    fun newEntropy(size: Int, noise: ByteArray? = null, random: SecureRandom = SecureRandom()): ByteArray {
        require(size in SIZES)
        if (noise == null) return ByteArray(size / 3 * 4).also(random::nextBytes)
        val secret = ByteArray(64).also(random::nextBytes)
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(secret, "HmacSHA512"))
        mac.update("Spectra recovery phrase $size".toByteArray())
        val mixed = mac.doFinal(noise)
        return mixed.copyOf(size / 3 * 4).also {
            mixed.fill(0)
            secret.fill(0)
        }
    }

    fun toWords(entropy: ByteArray): List<String> {
        require(entropy.size == 16 || entropy.size == 32)
        val bits = entropy + sha256(entropy)[0]
        return List(entropy.size * 3 / 4) { word ->
            var value = 0
            for (bit in word * 11 until word * 11 + 11) {
                value = (value shl 1) or ((bits[bit / 8].toInt() shr (7 - bit % 8)) and 1)
            }
            words[value]
        }
    }

    fun knows(word: String): Boolean = word in index

    fun starting(prefix: String, most: Int = 4): List<String> = if (prefix.isEmpty()) emptyList() else words.asSequence().filter { it.startsWith(prefix) }.take(most).toList()

    fun complete(typed: String): String = if (knows(typed) || typed.length < UNIQUE) typed else starting(typed, 2).singleOrNull() ?: typed

    fun split(text: String): List<String> = text.trim().lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }

    fun check(phrase: List<String>): PhraseCheck {
        val unknown = phrase.indexOfFirst { it !in index }
        if (unknown >= 0) return PhraseCheck.UnknownWord(unknown + 1)
        if (phrase.size !in SIZES) return PhraseCheck.WrongLength
        val bytes = ByteArray(phrase.size / 3 * 4 + 1)
        phrase.forEachIndexed { word, text ->
            val value = index.getValue(text)
            for (offset in 0 until 11) {
                if ((value shr (10 - offset)) and 1 == 1) {
                    val bit = word * 11 + offset
                    bytes[bit / 8] = (bytes[bit / 8].toInt() or (1 shl (7 - bit % 8))).toByte()
                }
            }
        }
        val entropy = bytes.copyOf(bytes.size - 1)
        return if (toWords(entropy) == phrase) PhraseCheck.Valid(entropy) else PhraseCheck.WrongOrder
    }

    fun seed(phrase: List<String>, passphrase: String): ByteArray {
        val password = phrase.joinToString(" ").toByteArray()
        val salt = ("mnemonic" + Normalizer.normalize(passphrase, Normalizer.Form.NFKD)).toByteArray()
        val generator = PKCS5S2ParametersGenerator(SHA512Digest())
        generator.init(password, salt, 2048)
        return (generator.generateDerivedParameters(512) as KeyParameter).key
    }

    private fun sha256(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
}
