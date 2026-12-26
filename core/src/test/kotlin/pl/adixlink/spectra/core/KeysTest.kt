package pl.adixlink.spectra.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class KeysTest {
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private val known = List(11) { "abandon" } + "about"

    @Test
    fun wordListIsTheOfficialOne() {
        val bytes = checkNotNull(Mnemonic::class.java.getResourceAsStream("/bip39-english.txt")).readBytes()
        assertEquals("2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda", MessageDigest.getInstance("SHA-256").digest(bytes).hex())
        assertEquals(2048, Mnemonic.words.size)
    }

    @Test
    fun matchesPhantomAddress() {
        assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", SolanaKeys.address(Mnemonic.seed(known, "")))
    }

    @Test
    fun matchesTrezorSeed() {
        assertEquals(
            "c55257c360c07c72029aebc1b53c05ed0362ada38ead3e3e9efa3708e53495531f09a6987599d18264c1e1c92f2cf141630c7a3c4ab7c81b2f001698e7463b04",
            Mnemonic.seed(known, "TREZOR").hex(),
        )
    }

    @Test
    fun matchesIndependentSolanaSdk() {
        val rows = checkNotNull(javaClass.getResourceAsStream("/solana-vectors.tsv")).bufferedReader().readLines().filter { it.isNotBlank() }
        assertTrue(rows.size >= 40)
        rows.forEach { row ->
            val (phrase, passphrase, account, address) = row.split("\t")
            val words = phrase.split(" ")
            val entropy = (Mnemonic.check(words) as PhraseCheck.Valid).entropy
            assertEquals(words, Mnemonic.toWords(entropy))
            assertEquals(row, address, SolanaKeys.address(Mnemonic.seed(words, passphrase), account.toInt()))
        }
    }

    @Test
    fun newPhrasesAreValidAndDifferent() {
        val phrases = Mnemonic.SIZES.flatMap { size -> List(50) { Mnemonic.newEntropy(size) } }
        assertEquals(100, phrases.map { it.hex() }.toSet().size)
        phrases.forEach { entropy ->
            assertArrayEquals(entropy, (Mnemonic.check(Mnemonic.toWords(entropy)) as PhraseCheck.Valid).entropy)
        }
    }

    @Test
    fun explainsWhatIsWrong() {
        assertEquals(PhraseCheck.UnknownWord(2), Mnemonic.check(listOf("abandon", "abandonn")))
        assertEquals(PhraseCheck.WrongLength, Mnemonic.check(known.drop(1)))
        assertEquals(PhraseCheck.WrongOrder, Mnemonic.check(List(12) { "abandon" }))
        assertEquals(known, Mnemonic.split("  Abandon abandon,abandon abandon abandon abandon\nabandon abandon abandon abandon abandon 12. about "))
    }
}
