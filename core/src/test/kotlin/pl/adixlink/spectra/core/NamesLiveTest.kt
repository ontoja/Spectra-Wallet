package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.security.SecureRandom

class NamesLiveTest {
    private val server = System.getenv("NAMES_SERVER").orEmpty()

    private class Person {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val owner = Base58.encode(SolanaKeys.publicKey(key))
        val nick = "t" + owner.lowercase().filter { it.isLetterOrDigit() }.take(12)
    }

    private fun refusal(work: suspend () -> Unit): NameRefusal = try {
        runBlocking { work() }
        fail("Accepted").let { error("") }
    } catch (refused: NameRefused) {
        refused.refusal
    }

    @Test
    fun takesFindsChangesAndRemovesANick() {
        assumeTrue(server.isNotEmpty())
        val names = Names(UrlHttp(), true, Names.servers("spectra=$server", true))
        val one = Person()
        val two = Person()
        val addresses = mapOf(Chain.Solana to one.owner, Chain.Ethereum to "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed")
        runBlocking {
            assertNull(names.mine(one.owner, one.key).record)
            assertEquals(one.nick, names.claim(one.nick, one.owner, addresses, one.key).record?.nick)
            assertEquals(one.owner, names.find(names.read("@${one.nick}")!!).on(Chain.Solana))
        }
        assertEquals(NameRefusal.Taken, refusal { names.claim(one.nick, two.owner, mapOf(Chain.Solana to two.owner), two.key) })
        runBlocking { assertEquals(two.nick, names.claim(two.nick + "x", one.owner, addresses, one.key).record?.nick?.dropLast(1)) }
        assertEquals(NameRefusal.Retired, refusal { names.find(names.read(one.nick)!!) })
        val after = runBlocking { names.remove(one.owner, one.key) }
        assertNull(after.record)
        assertTrue(one.nick in after.names)
        assertEquals(NameRefusal.Retired, refusal { names.find(names.read(two.nick + "x")!!) })
        assertEquals(NameRefusal.NotFound, refusal { names.find(names.read(two.nick)!!) })
    }
}
