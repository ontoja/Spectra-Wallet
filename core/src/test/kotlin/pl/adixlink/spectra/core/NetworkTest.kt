package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows

class NetworkTest {
    private class Nodes(var main: () -> String) : Http {
        val asked = mutableListOf<String>()
        override suspend fun get(url: String): JsonElement = throw IOException()
        override suspend fun post(url: String, body: String): JsonElement {
            asked += url
            return Json.parseToJsonElement(if (url == "main") main() else """{"result":"spare"}""")
        }
    }

    private suspend fun SolanaRpc.ask() = call("getEpochInfo").text

    @Test
    fun `asks the open node while the server has no key`() = runBlocking {
        var now = -5_000L
        val nodes = Nodes { throw HttpFailure(424) }
        val rpc = SolanaRpc("main", nodes, "spare") { now }
        assertEquals("spare", rpc.ask())
        now += 599_000
        assertEquals("spare", rpc.ask())
        assertEquals(listOf("main", "spare", "spare"), nodes.asked)
        now += 2_000
        nodes.main = { """{"result":"main"}""" }
        assertEquals("main", rpc.ask())
    }

    @Test
    fun `comes back to the server soon after a lost connection`() = runBlocking {
        var now = 0L
        val nodes = Nodes { throw IOException("lost") }
        val rpc = SolanaRpc("main", nodes, "spare") { now }
        assertEquals("spare", rpc.ask())
        now += 61_000
        nodes.main = { """{"result":"main"}""" }
        assertEquals("main", rpc.ask())
    }

    @Test
    fun `keeps the answer of the server when Solana refuses`() {
        val nodes = Nodes { """{"error":{"code":-32002,"message":"no"}}""" }
        assertThrows(RpcFailure::class.java) { runBlocking { SolanaRpc("main", nodes, "spare").ask() } }
        assertEquals(listOf("main"), nodes.asked)
    }

    @Test
    fun `fails without a second node`() {
        assertThrows(HttpFailure::class.java) { runBlocking { SolanaRpc("main", Nodes { throw HttpFailure(424) }).ask() } }
    }
}
