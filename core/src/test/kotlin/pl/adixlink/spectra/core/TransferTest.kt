package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class TransferTest {
    private val key = ByteArray(32) { 3 }
    private val me = Base58.encode(SolanaKeys.publicKey(key))
    private val friend = Base58.encode(SolanaKeys.publicKey(ByteArray(32) { 4 }))
    private val mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val rate = FeeRate(10_000)

    private fun network(owner: String? = null, lamports: Long = 0, after: Long = 0, send: String = "\"result\":\"x\"", status: String = "null", height: Long = 1) = FakeHttp { method, _ ->
        when (method) {
            "getAccountInfo" -> """"result":{"value":${if (owner == null) "null" else """{"owner":"$owner","lamports":$lamports}"""}}"""
            "getMinimumBalanceForRentExemption" -> "\"result\":329600"
            "simulateTransaction" -> """"result":{"value":{"err":null,"unitsConsumed":450,"accounts":[{"lamports":$after}]}}"""
            "getLatestBlockhash" -> """"result":{"value":{"blockhash":"$mint","lastValidBlockHeight":100}}"""
            "sendTransaction" -> send
            "getSignatureStatuses" -> """"result":{"value":[$status]}"""
            "getBlockHeight" -> "\"result\":$height"
            else -> error(method)
        }
    }

    private fun plan(http: FakeHttp, amount: Long, balance: Long, to: String = friend) = runBlocking {
        Transfers(SolanaRpc("", http)).plan(me, to, Holding.sol(BigInteger.valueOf(balance)), BigInteger.valueOf(amount), balance, rate)
    }

    private fun refusal(result: PlanResult) = (result as PlanResult.Refused).refusal

    @Test
    fun plansAnOrdinaryTransfer() {
        val ready = (plan(network(Programs.SYSTEM, 1_000_000, 501_000_000), 500_000_000, 1_000_000_000) as PlanResult.Ready).plan
        assertEquals(5_005L, ready.fee)
        assertEquals(499_994_995L, ready.solLeft)
        assertEquals(BigInteger.valueOf(500_000_000), ready.arrives)
    }

    @Test
    fun sendingEverythingLeavesExactlyNothing() {
        val balance = 1_000_000_000L
        val ready = (plan(network(after = balance - rate.transferFee), balance - rate.transferFee, balance) as PlanResult.Ready).plan
        assertEquals(0L, ready.solLeft)
        assertTrue(ready.newRecipient)
    }

    @Test
    fun refusesTransfersThatWouldLoseMoneyOrFail() {
        val rich = 1_000_000_000L
        assertEquals(Refusal.OwnAddress, refusal(plan(network(), 1_000_000, rich, me)))
        assertEquals(Refusal.NotAWallet, refusal(plan(network(Programs.TOKEN, 2_000_000), 1_000_000, rich)))
        assertEquals(Refusal.NobodyHasTheKey, refusal(plan(network(), 1_000_000, rich, Address.tokenAccount(friend, mint, Programs.TOKEN))))
        assertEquals(Refusal.TooSmall(329_600), refusal(plan(network(), 1_000, rich)))
        assertEquals(Refusal.NeedsSol(5_005), refusal(plan(network(), rich, rich)))
        assertEquals(Refusal.LeavesTooLittle(329_600), refusal(plan(network(), rich - 10_000, rich)))
    }

    @Test
    fun pricesSpeedsAndPushesThroughJito() = runBlocking {
        val busy = FakeHttp { method, _ -> if (method == "getRecentPrioritizationFees") """"result":[{"prioritizationFee":0},{"prioritizationFee":90000},{"prioritizationFee":100000},{"prioritizationFee":120000},{"prioritizationFee":900000000}]""" else error(method) }
        assertEquals(listOf(120_000L, 600_000L, 3_000_000L), Transfers(SolanaRpc("", busy)).feeRates(me).let { rates -> Speed.entries.map { rates.getValue(it).price } })
        val calm = FakeHttp { _, _ -> """"result":[]""" }
        assertEquals(listOf(10_000L, 200_000L, 2_000_000L), Transfers(SolanaRpc("", calm)).feeRates(me).let { rates -> Speed.entries.map { rates.getValue(it).price } })
        assertEquals(2_000_000L, Transfers(SolanaRpc("", calm)).feeRate(me, Speed.Turbo).price)

        val asked = mutableListOf<String>()
        val tips = object : Http {
            override suspend fun get(url: String) = kotlinx.serialization.json.Json.parseToJsonElement("""[{"landed_tips_75th_percentile":0.00003,"landed_tips_95th_percentile":0.0004}]""")
            override suspend fun post(url: String, body: String) = kotlinx.serialization.json.Json.parseToJsonElement("""{"result":"x"}""").also { asked += url }
        }
        val http = network(Programs.SYSTEM, 1_000_000, 501_000_000, status = """{"confirmationStatus":"confirmed","err":null}""")
        val pushing = Transfers(SolanaRpc("", http), Jito(tips))
        assertEquals(30_000L, pushing.tip(Speed.Fast))
        assertEquals(400_000L, pushing.tip(Speed.Turbo))
        assertEquals(0L, Transfers(SolanaRpc("", http)).tip(Speed.Turbo))
        val balance = 1_000_000_000L
        val ready = (pushing.plan(me, friend, Holding.sol(BigInteger.valueOf(balance)), BigInteger.valueOf(500_000_000), balance, rate, tip = 30_000) as PlanResult.Ready).plan
        assertEquals(30_000L, ready.tip)
        assertEquals(5_007L, ready.fee)
        assertEquals(balance - 500_000_000 - 5_007 - 30_000, ready.solLeft)
        val tipped = ready.instructions.last()
        assertEquals(Programs.SYSTEM, tipped.program)
        assertTrue(tipped.accounts.last().address in Jito.TIP_ACCOUNTS)
        assertEquals(SendResult.Confirmed, pushing.send(ready, key))
        assertEquals(1, asked.count { "jito" in it })
        assertEquals(0, http.calls.count { it == "sendTransaction" })
        val plain = (Transfers(SolanaRpc("", http)).plan(me, friend, Holding.sol(BigInteger.valueOf(balance)), BigInteger.valueOf(500_000_000), balance, rate, tip = 30_000) as PlanResult.Ready).plan
        assertEquals(0L, plain.tip)
        assertEquals(5_005L, plain.fee)
        assertEquals(null, pushing.judge(me, friend))
        assertEquals(Refusal.OwnAddress, pushing.judge(me, me))
        assertEquals(Refusal.NotAWallet, Transfers(SolanaRpc("", network(Programs.TOKEN, 2_000_000))).judge(me, friend))
        assertEquals(Refusal.NobodyHasTheKey, Transfers(SolanaRpc("", network())).judge(me, Address.tokenAccount(friend, mint, Programs.TOKEN)))
    }

    private fun send(http: FakeHttp) = runBlocking {
        val ready = (plan(http, 500_000_000, 1_000_000_000) as PlanResult.Ready).plan
        Transfers(SolanaRpc("", http)).send(ready, key)
    }

    @Test
    fun reportsWhatReallyHappened() {
        assertEquals(SendResult.Confirmed, send(network(status = """{"confirmationStatus":"confirmed","err":null}""")))
        assertEquals(SendResult.Expired, send(network(height = 101)))
        val failed = send(network(send = """"error":{"code":-32002,"message":"m","data":{"err":"AccountNotFound","logs":[]}}"""))
        assertEquals("AccountNotFound", (failed as SendResult.Rejected).reason)
        val repeated = """"error":{"code":-32002,"message":"m","data":{"err":"AlreadyProcessed","logs":[]}}"""
        assertEquals(SendResult.Confirmed, send(network(send = repeated, status = """{"confirmationStatus":"finalized","err":null}""")))
    }
}
