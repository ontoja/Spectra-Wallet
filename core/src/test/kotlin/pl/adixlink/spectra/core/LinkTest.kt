package pl.adixlink.spectra.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class LinkTest {
    private class Desk : AutoCloseable {
        private val process = ProcessBuilder("node", File("../computer/test/peer.mjs").absolutePath).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        private val input = process.inputStream.bufferedReader()
        private val output = process.outputStream.bufferedWriter()
        val code: String = input.readLine()

        fun tell(line: String): String {
            output.write(line)
            output.newLine()
            output.flush()
            return input.readLine()
        }

        override fun close() {
            output.close()
            process.waitFor(5, TimeUnit.SECONDS)
            process.destroy()
        }
    }

    private fun code(text: String) = (LinkCode.read(text, true) as LinkScan.Valid).code
    private fun say(word: String) = buildJsonObject { put("say", word) }

    @Test
    fun thePhoneAndTheComputerUnderstandEachOther() = Desk().use { desk ->
        val phone = LinkChannel.join(code(desk.code))!!
        val first = desk.tell(phone.seal(say("cześć 🌘")))
        assertEquals(say("cześć 🌘"), phone.open(first)!!["heard"])
        val saved = Json.parseToJsonElement(phone.save().toString()).jsonObject
        val later = LinkChannel.load(saved)!!
        val long = say("x".repeat(100_000))
        val second = desk.tell(later.seal(long))
        assertEquals(long, later.open(second)!!["heard"])
        assertNull(later.open(second))
        assertNull(later.open(first))
        assertEquals(2, later.taken)
    }

    @Test
    fun repeatedAndChangedMessagesAreRefused() = Desk().use { desk ->
        val phone = LinkChannel.join(code(desk.code))!!
        val hello = phone.seal(say("one"))
        val answer = desk.tell(hello)
        assertEquals("refused", desk.tell(hello))
        val next = phone.seal(say("two"))
        assertEquals("refused", desk.tell(next.replace("\"n\":2", "\"n\":3")))
        assertFalse(desk.tell(next) == "refused")
        val envelope = Json.parseToJsonElement(answer).jsonObject
        assertNull(phone.open(answer.replace("\"n\":1", "\"n\":9")))
        assertNull(phone.open(buildJsonObject { put("n", 1); put("box", (envelope["box"].text!!.let { (if (it[20] == 'A') "B" else "A").let { other -> it.replaceRange(20, 21, other) } })) }.toString()))
        assertNull(phone.open("nonsense"))
        assertNull(phone.open("{\"n\":\"1\",\"box\":\"AAAA\"}"))
        assertNotNull(phone.open(answer))
    }

    @Test
    fun aStrangerWhoSeesTheChannelCannotJoin() = Desk().use { desk ->
        val real = code(desk.code)
        val guess = LinkCode(real.deskKey, ByteArray(32) { 7 })
        assertEquals("refused", desk.tell(LinkChannel.join(guess)!!.seal(say("hi"))))
        assertNull(LinkChannel.join(LinkCode(ByteArray(32), real.secret)))
        assertTrue(real.channel.length == 43 && real.secret.let(Web64::of) !in real.channel)
    }

    @Test
    fun codesAreReadOnlyForTheRightNetwork() {
        val key = Web64.of(ByteArray(32) { 1 })
        assertTrue(LinkCode.read("spectra-computer:1:test:$key:$key", true) is LinkScan.Valid)
        assertEquals(false, (LinkCode.read("spectra-computer:1:main:$key:$key", true) as LinkScan.OtherNetwork).test)
        assertEquals(LinkScan.NeedsUpdate, LinkCode.read("spectra-computer:2:x", true))
        listOf("spectra-computer:1:test:$key", "spectra-computer:1:test:$key:${key.dropLast(1)}", "spectra-computer:1:moon:$key:$key", "https://example.com", key).forEach { assertNull(LinkCode.read(it, true)) }
    }
}
