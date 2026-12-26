package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private fun keys(vararg names: String) = names.withIndex().joinToString(",") { (i, name) -> """{"pubkey":"$name","signer":${i == 0}}""" }

    private fun token(index: Int, owner: String, amount: Long) = """{"accountIndex":$index,"mint":"M","owner":"$owner","uiTokenAmount":{"amount":"$amount","decimals":2}}"""

    private fun read(keys: String, before: String, after: String, instructions: String = "", tokensBefore: String = "", tokensAfter: String = "", error: String = "null") = EntryReader.read(
        "s", "me",
        Json.parseToJsonElement("""{"blockTime":1,"transaction":{"message":{"accountKeys":[$keys],"instructions":[$instructions]}},"meta":{"err":$error,"fee":5000,"preBalances":[$before],"postBalances":[$after],"preTokenBalances":[$tokensBefore],"postTokenBalances":[$tokensAfter]}}"""),
    )

    private fun transfer(from: String, to: String, amount: Long) = """{"program":"system","parsed":{"info":{"source":"$from","destination":"$to","lamports":$amount}}}"""

    @Test
    fun readsTransfers() {
        val sent = checkNotNull(read(keys("me", "you"), "9000000,0", "7995000,1000000", transfer("me", "you", 1_000_000)))
        assertEquals(EntryKind.Sent, sent.kind)
        assertEquals("you", sent.other)
        assertEquals(-1_000_000L, sent.outgoing?.amount?.toLong())
        val received = checkNotNull(read(keys("you", "me"), "9000000,0", "7995000,1000000", transfer("you", "me", 1_000_000)))
        assertEquals(EntryKind.Received, received.kind)
        assertEquals("you", received.other)
    }

    @Test
    fun namesStaking() {
        fun step(type: String) = """{"program":"stake","programId":"${Programs.STAKE}","parsed":{"type":"$type","info":{}}}"""
        val staked = checkNotNull(read(keys("me", "stake"), "9000000000,0", "6999150400,2000844600", step("initialize") + "," + step("delegate")))
        assertEquals(EntryKind.Staked, staked.kind)
        assertEquals(-2_000_844_600L, staked.outgoing?.amount?.toLong())
        assertNull(staked.other)
        val stopped = checkNotNull(read(keys("me", "stake"), "9000000,2000844600", "8995000,2000844600", step("deactivate")))
        assertEquals(EntryKind.Unstaked, stopped.kind)
        assertNull(stopped.outgoing)
        val back = checkNotNull(read(keys("me", "stake"), "9000000,2000844600", "2009839600,0", step("withdraw")))
        assertEquals(EntryKind.Withdrawn, back.kind)
        assertEquals(2_000_844_600L, back.incoming?.amount?.toLong())
        val pooled = checkNotNull(read(keys("me", "mine"), "9000000000,754475", "7999995000,754475", """{"programId":"${Programs.STAKE_POOL}","accounts":[],"data":"x"}""", token(1, "me", 0), token(1, "me", 75)))
        assertEquals(EntryKind.Staked, pooled.kind)
        assertEquals("M", pooled.incoming?.mint)
        assertEquals(-1_000_000_000L, pooled.outgoing?.amount?.toLong())
        assertEquals(EntryKind.Received, checkNotNull(read(keys("you", "me"), "9000000000,0", "6999150400,2000844600", step("delegate"))).kind)
    }

    @Test
    fun aHandedOverAccountIsNotASend() {
        val poisoned = read(keys("thief", "me", "handed", "lookalike"), "9000000,0,2039280,2039280", "8994999,1,2039280,2039280", tokensBefore = token(2, "thief", 100) + "," + token(3, "lookalike", 0), tokensAfter = token(2, "me", 0) + "," + token(3, "lookalike", 100))
        assertNull(poisoned?.other)
        assertTrue(poisoned?.kind != EntryKind.Sent)
        val pulled = checkNotNull(read(keys("thief", "mine", "theirs"), "9000000,0,0", "8995000,0,0", tokensBefore = token(1, "me", 500), tokensAfter = token(1, "me", 300) + "," + token(2, "thief", 200)))
        assertNull(pulled.other)
    }

    @Test
    fun accountCostIsNotPartOfATokenTransfer() {
        val sent = checkNotNull(read(keys("me", "mine", "theirs"), "9000000,754475,0", "8240525,754475,754475", tokensBefore = token(1, "me", 500), tokensAfter = token(1, "me", 300) + "," + token(2, "you", 200)))
        assertEquals(EntryKind.Sent, sent.kind)
        assertEquals("M", sent.outgoing?.mint)
        assertEquals("you", sent.other)
    }

    @Test
    fun recognisesSwapsFailuresAndDust() {
        val swap = checkNotNull(read(keys("me", "mine"), "900000000,0", "100000000,754475", tokensAfter = token(1, "me", 300)))
        assertEquals(EntryKind.Swapped, swap.kind)
        assertEquals(listOf(null, "M"), swap.mints)
        assertEquals(EntryKind.Failed, read(keys("me"), "9000000", "8995000", error = "{}")?.kind)
        assertNull(read(keys("attacker", "me"), "9000000,0", "8994999,1", transfer("attacker", "me", 1)))
        assertNull(read(keys("attacker", "me"), "9000000,0", "8995000,0"))
    }

    @Test
    fun mergesTokenAccountsInOrder() = runBlocking {
        val pages = mapOf("me" to listOf("a" to 9, "c" to 5), "tok" to listOf("b" to 7, "c" to 5, "d" to 1))
        val http = FakeHttp { method, params ->
            if (method == "getSignaturesForAddress") "\"result\":" + pages.getValue(checkNotNull(params.list[0].text)).joinToString(",", "[", "]") { """{"signature":"${it.first}","slot":${it.second}}""" }
            else """"result":{"blockTime":1,"transaction":{"message":{"accountKeys":[${keys("me")}]}},"meta":{"err":null,"fee":0,"preBalances":[5],"postBalances":[1]}}"""
        }
        val history = History(SolanaRpc("", http), "me", listOf("tok"))
        assertEquals(listOf("a", "b", "c"), history.next(3).map { it.signature })
        assertEquals(listOf("d"), history.next(3).map { it.signature })
        assertTrue(history.finished)
    }

    @Test
    fun keepsTransactionsWhenTheNetworkDrops() = runBlocking {
        var broken = true
        val http = FakeHttp { method, params ->
            if (method == "getSignaturesForAddress") """"result":[{"signature":"a","slot":9},{"signature":"b","slot":7}]"""
            else if (broken && params.list[0].text == "b") throw java.io.IOException("Gone")
            else """"result":{"blockTime":1,"transaction":{"message":{"accountKeys":[${keys("me")}]}},"meta":{"err":null,"fee":0,"preBalances":[5],"postBalances":[1]}}"""
        }
        val history = History(SolanaRpc("", http), "me", emptyList())
        try {
            history.next(2)
            throw AssertionError("The network was down")
        } catch (_: java.io.IOException) {
        }
        broken = false
        assertEquals(listOf("a", "b"), history.next(2).map { it.signature })
        assertTrue(history.finished)
    }
}
