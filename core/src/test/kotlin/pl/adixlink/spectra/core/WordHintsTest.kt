package pl.adixlink.spectra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordHintsTest {
    @Test
    fun suggestsAndCompletesWords() {
        assertEquals(listOf("abandon", "ability", "able", "about"), Mnemonic.starting("ab"))
        assertEquals(emptyList<String>(), Mnemonic.starting(""))
        assertEquals(emptyList<String>(), Mnemonic.starting("qzx"))
        assertEquals("abandon", Mnemonic.complete("aban"))
        assertEquals("add", Mnemonic.complete("add"))
        assertEquals("aba", Mnemonic.complete("aba"))
        assertEquals("qzxv", Mnemonic.complete("qzxv"))
        assertTrue(Mnemonic.knows("zoo"))
        assertFalse(Mnemonic.knows("zo"))
        assertEquals(Mnemonic.words.size, Mnemonic.words.map { it.take(4) }.toSet().size)
    }
}
