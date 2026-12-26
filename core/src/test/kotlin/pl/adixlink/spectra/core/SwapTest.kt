package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class SwapTest {
    private val key = ByteArray(32) { 3 }
    private val me = Base58.encode(SolanaKeys.publicKey(key))
    private val thief = Base58.encode(SolanaKeys.publicKey(ByteArray(32) { 4 }))
    private val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    private val usdc = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val bonkAccount = Address.tokenAccount(me, bonk, Programs.TOKEN)
    private val usdcAccount = Address.tokenAccount(me, usdc, Programs.TOKEN)
    private val info = TokenInfo("Bonk", "BONK", 0.00001, null, verified = true)
    private val sol = Holding.sol(BigInteger.valueOf(1_000_000_000))
    private val token = Holding(bonk, Programs.TOKEN, 5, BigInteger.valueOf(900), info = info)
    private val tip = 10_000L
    private val trialFee = FeeRate(1_000).fee(1_400_000)

    private fun state(mint: String, owner: String, amount: Long, delegate: String? = null): String {
        val data = ByteBuffer.allocate(165).order(ByteOrder.LITTLE_ENDIAN)
        data.put(Address.bytes(mint)).put(Address.bytes(owner)).putLong(amount)
        if (delegate != null) data.putInt(1).put(Address.bytes(delegate)).put(1).position(121).putLong(amount) else data.position(108).put(1)
        return account(Programs.TOKEN, 754_475, data.array())
    }

    private fun account(program: String, lamports: Long, data: ByteArray = ByteArray(0)) =
        """{"owner":"$program","lamports":$lamports,"data":["${Base64.getEncoder().encodeToString(data)}","base64"]}"""

    private inner class Net(
        val before: Map<String, String>,
        val after: Map<String, String>,
        val extra: String = "",
        val swapProgram: String = Programs.JUPITER,
        val signer: String = me,
        val input: String = Holding.SOL_MINT,
        val output: String = bonk,
        val amount: Long = 100_000_000,
        val error: String = "null",
        val touched: String = usdcAccount,
        val jito: () -> String = { "\"result\":\"x\"" },
        val status: String = "null",
        val height: Long = 1,
    ) : Http {
        val calls = mutableListOf<String>()
        var sentToPublicNode = false

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            if ("tip_floor" in url) """[{"landed_tips_75th_percentile":0.00000001,"landed_tips_95th_percentile":0.0002}]""" else """
            {"inputMint":"$input","outputMint":"$output","inAmount":"$amount","outAmount":"1000","otherAmountThreshold":"990","priceImpactPct":"0.001",
            "computeBudgetInstructions":[{"programId":"${Programs.COMPUTE_BUDGET}","accounts":[],"data":"AwAAAAAAAAAA"}],
            "setupInstructions":[$extra],"otherInstructions":[],"cleanupInstruction":null,"addressesByLookupTableAddress":{},
            "swapInstruction":{"programId":"$swapProgram","accounts":[{"pubkey":"$signer","isSigner":true,"isWritable":true},{"pubkey":"$bonkAccount","isSigner":false,"isWritable":true},{"pubkey":"$touched","isSigner":false,"isWritable":true}],"data":"AQ=="}}""",
        )

        override suspend fun post(url: String, body: String): JsonElement {
            val request = Json.parseToJsonElement(body)
            val method = checkNotNull(request["method"].text)
            calls += method
            val answer = when (method) {
                "getMultipleAccounts" -> """"result":{"value":[${request["params"].list[0].list.joinToString(",") { before[it.text] ?: "null" }}]}"""
                "simulateTransaction" -> """"result":{"value":{"err":$error,"logs":[],"unitsConsumed":100000,"accounts":[${request["params"].list[1]["accounts"]["addresses"].list.joinToString(",") { after[it.text] ?: "null" }}]}}"""
                "getLatestBlockhash" -> """"result":{"value":{"blockhash":"$bonk","lastValidBlockHeight":100}}"""
                "sendTransaction" -> if ("jito" in url) jito() else "\"result\":\"x\"".also { sentToPublicNode = true }
                "getSignatureStatuses" -> """"result":{"value":[$status]}"""
                "getBlockHeight" -> "\"result\":$height"
                else -> error(method)
            }
            return Json.parseToJsonElement("""{$answer}""")
        }
    }

    private fun wallet(lamports: Long) = account(Programs.SYSTEM, lamports)
    private val start = mapOf(me to wallet(1_000_000_000), usdcAccount to state(usdc, me, 5_000))
    private val paid = 1_000_000_000 - 100_000_000 - 754_475 - tip - trialFee
    private val end = mapOf(me to wallet(paid), bonkAccount to state(bonk, me, 995), usdcAccount to state(usdc, me, 5_000))

    private fun plan(net: Net, from: Holding = sol, to: Holding = token) = runBlocking {
        val swaps = Swaps(SolanaRpc("rpc", net), net)
        swaps.plan(me, swaps.quote(me, from, to, BigInteger.valueOf(net.amount)))
    }

    private fun refusal(net: Net, from: Holding = sol, to: Holding = token): SwapRefusal = try {
        plan(net, from, to)
        error("The swap was allowed")
    } catch (refused: SwapRefused) {
        refused.refusal
    }

    @Test
    fun countsWhatTheSwapReallyDoes() {
        val plan = plan(Net(start, end))
        assertEquals(BigInteger.valueOf(995), plan.arrives)
        assertEquals(tip, plan.tip)
        assertEquals(754_475L, plan.setupCost)
        assertEquals(5_135L, plan.fee)
        assertEquals(1_000_000_000 - 100_000_000 - 754_475 - tip - 5_135, plan.solLeft)
    }

    @Test
    fun countsSellingForSol() {
        val before = start + (bonkAccount to state(bonk, me, 900))
        val after = mapOf(me to wallet(1_000_000_000 + 995 - tip - trialFee), bonkAccount to state(bonk, me, 400), usdcAccount to state(usdc, me, 5_000))
        val plan = plan(Net(before, after, input = bonk, output = Holding.SOL_MINT, amount = 500), token, sol)
        assertEquals(BigInteger.valueOf(995), plan.arrives)
        assertEquals(0L, plan.setupCost)
        val wrapped = Address.tokenAccount(me, Holding.SOL_MINT, Programs.TOKEN)
        val refund = Net(before + (wrapped to state(Holding.SOL_MINT, me, 0)), after + (me to wallet(1_000_000_000 + 995 + 754_475 - tip - trialFee)), input = bonk, output = Holding.SOL_MINT, amount = 500, touched = wrapped)
        assertEquals(BigInteger.valueOf(995), plan(refund, token, sol).arrives)
        assertEquals(SwapRefusal.DoesMore("TakesMore"), refusal(Net(before, after + (bonkAccount to state(bonk, me, 399)), input = bonk, output = Holding.SOL_MINT, amount = 500), token, sol))
    }

    @Test
    fun stopsSwapsThatDoMoreThanSwap() {
        fun does(detail: String) = SwapRefusal.DoesMore(detail)
        assertEquals(does("OtherToken"), refusal(Net(start, end + (usdcAccount to state(usdc, me, 4_999)))))
        assertEquals(does("SpendingApproval"), refusal(Net(start, end + (usdcAccount to state(usdc, me, 5_000, delegate = thief)))))
        assertEquals(does("AccountGivenAway"), refusal(Net(start, end + (usdcAccount to state(usdc, thief, 5_000)))))
        assertEquals(does("WalletTakenOver"), refusal(Net(start, end + (me to account(Programs.TOKEN, paid)))))
        assertEquals(does("BringsLess"), refusal(Net(start, end + (bonkAccount to state(bonk, me, 989)))))
        assertEquals(does("CostsMore"), refusal(Net(start, end + (me to wallet(paid - 20_000_000)))))
        assertEquals(does("Program"), refusal(Net(start, end, swapProgram = thief)))
        assertEquals(does("Program"), refusal(Net(start, end, extra = """{"programId":"$thief","accounts":[],"data":""}""")))
        assertEquals(does("Signer"), refusal(Net(start, end, signer = thief)))
    }

    @Test
    fun explainsFailedSimulations() {
        assertEquals(SwapRefusal.PriceMoved, refusal(Net(start, end, error = """{"InstructionError":[3,{"Custom":6001}]}""")))
        assertEquals(SwapRefusal.NeedsSol, refusal(Net(start, end, error = """{"InsufficientFundsForRent":{"account_index":0}}""")))
    }

    @Test
    fun doesNotTrustAnAnswerAboutAnotherSwap() {
        try {
            plan(Net(start, end, output = usdc))
            fail()
        } catch (_: IOException) {
        }
    }

    private fun send(net: Net) = runBlocking { Swaps(SolanaRpc("rpc", net), net).send(plan(net), key) }

    @Test
    fun sendsOnlyThroughJito() {
        val confirmed = Net(start, end, status = """{"confirmationStatus":"confirmed","err":null}""")
        assertEquals(SendResult.Confirmed, send(confirmed))
        assertTrue("sendTransaction" in confirmed.calls)
        assertFalse(confirmed.sentToPublicNode)
        val expired = Net(start, end, height = 101)
        assertEquals(SendResult.Expired, send(expired))
        assertFalse(expired.sentToPublicNode)
        val refused = send(Net(start, end, jito = { """"error":{"code":-32602,"message":"bad"}""" })) as SendResult.Rejected
        assertFalse(refused.feePaid)
    }

    private fun listing(verified: Boolean, holders: Double? = 10.0, pool: Double = 5e6, age: Long = 400, launches: Long? = 1) =
        Listing(Holding(bonk, Programs.TOKEN, 5, BigInteger.ZERO, info = TokenInfo("A", "A", 1.0, null, verified, pool)), holders, launches, 1_000_000_000_000 - age * 86_400_000)

    private fun level(listing: Listing, rules: MintRules = MintRules(false, false, false, false, false, 0.0)) = RiskReader.judge(listing, rules, 1_000_000_000_000).level

    @Test
    fun ranksTokenRisk() {
        assertEquals(RiskLevel.None, level(listing(false)))
        assertEquals(RiskLevel.High, level(listing(false, holders = 61.0)))
        assertEquals(RiskLevel.High, level(listing(false, launches = 7_421)))
        assertEquals(RiskLevel.High, level(listing(false, age = 0)))
        assertEquals(RiskLevel.Some, level(listing(false, pool = 60_000.0)))
        assertEquals(RiskLevel.High, level(listing(false), MintRules(false, true, false, false, false, 0.0)))
        assertEquals(RiskLevel.High, level(Listing(listing(true).coin, 10.0, 1, 0, flagged = true)))
        assertEquals(RiskLevel.Some, level(listing(true), MintRules(true, true, false, false, false, 0.0)))
        assertEquals(RiskLevel.High, level(listing(false, holders = null, pool = 60_000.0, age = 5)))
    }
}
