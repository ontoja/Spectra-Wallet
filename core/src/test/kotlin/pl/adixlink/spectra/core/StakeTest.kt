package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class StakeTest {
    private val owner = "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM"
    private val vote = "SBLZib4npE7svxFA7AsD3ytdQAfYNb39c8zsU82AA2E"
    private val seat = "8BseXT9EtoEhBTKFFYkwTnjKSUZwhtmdKY2Jrj8j45Rt"
    private val rent = 844_600L
    private val never = -1L

    private fun key(number: Int) = Base58.encode(ByteArray(32) { (number + it).toByte() })

    private fun state(program: String, lamports: Long, data: ByteArray) = """{"owner":"$program","lamports":$lamports,"data":["${Base64.getEncoder().encodeToString(data)}","base64"]}"""

    private fun stake(vote: String?, delegated: Long = 0, starts: Long = 0, ends: Long = never, staker: String = owner, withdrawer: String = owner): ByteArray =
        ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(if (vote == null) 1 else 2).putLong(rent).put(Address.bytes(staker)).put(Address.bytes(withdrawer))
            if (vote != null) {
                position(124)
                put(Address.bytes(vote)).putLong(delegated).putLong(starts).putLong(ends)
            }
        }.array()

    private fun asked(params: JsonElement?, place: Int) = (if (place == 0) params.list[0] else params.list[1]["accounts"]["addresses"]).list.map { checkNotNull(it.text) }

    private fun network(balance: Long, left: Long, before: (String) -> String? = { null }, after: (String) -> String? = { null }, error: String = "null") = FakeHttp { method, params ->
        when (method) {
            "getStakeMinimumDelegation" -> """"result":{"value":1000000000}"""
            "getMinimumBalanceForRentExemption" -> """"result":$rent"""
            "getRecentPrioritizationFees" -> """"result":[]"""
            "getMultipleAccounts" -> """"result":{"value":[${asked(params, 0).joinToString(",") { if (it == owner) state(Programs.SYSTEM, balance, ByteArray(0)) else before(it) ?: "null" }}]}"""
            "simulateTransaction" -> """"result":{"value":{"err":$error,"unitsConsumed":10000,"accounts":[${asked(params, 1).joinToString(",") { if (it == owner) state(Programs.SYSTEM, left, ByteArray(0)) else after(it) ?: "null" }}]}}"""
            else -> error(method)
        }
    }

    private fun refusal(work: suspend () -> Unit): StakeRefusal = assertThrows(StakeRefused::class.java) { runBlocking { work() } }.refusal

    @Test
    fun matchesRewardsToTheirAccounts() {
        val stakes = Stakes(SolanaRpc("http://x", FakeHttp { method, params ->
            assertEquals("getInflationReward", method)
            assertEquals(699L, params.list[1]["epoch"].long)
            """"result":[null,{"epoch":699,"amount":2500}]"""
        }))
        assertEquals(mapOf("b" to 2500L), runBlocking { stakes.rewards(listOf("a", "b"), 699) })
    }

    @Test
    fun readsTheJitoPool() {
        val data = Base64.getDecoder().decode(checkNotNull(javaClass.getResource("/jito-pool.txt")).readText().trim())
        fun read(bytes: ByteArray, program: String = Programs.STAKE_POOL) = Pool.read(Pool.JITO, AccountState(Json.parseToJsonElement(state(program, 2_719_416_388, bytes))))
        val pool = read(data)
        assertEquals("6iQKfEyhr3bZMotVkW6beNZz5CPAkiwvgV2CTje9pVSS", pool.authority)
        assertEquals("BgKUXdS29YcHCFrPm5M8oLHiTzZaMDjsebggjoaQ6KFL", pool.reserve)
        assertEquals("8yoigZfzZ1nNaadumY9uPVD118225UYHTDpmjpr2nrSa", pool.feeAccount)
        assertEquals(Pool.JITOSOL, pool.mint)
        assertTrue(pool.open)
        assertEquals(BigInteger.valueOf(759_019_544), pool.tokens(1_000_000_000))
        assertEquals(BigInteger.valueOf(1_317_489_130), pool.lamports(BigInteger.valueOf(1_000_000_000)))
        assertEquals(0.0497, checkNotNull(pool.yearly(Epoch(1, 0, 93_000_000))), 0.0005)
        assertThrows(IOException::class.java) { read(data, Programs.TOKEN) }
        assertThrows(IOException::class.java) { read(data.copyOf(300)) }
        assertThrows(IOException::class.java) { read(data.copyOf().also { it[170] = 9 }) }
        assertThrows(IOException::class.java) { read(data.copyOf().also { it[0] = 2 }) }
    }

    @Test
    fun derivesStakeAddresses() {
        assertEquals(seat, Address.seeded(owner, "stake:0", Programs.STAKE))
        assertFalse(Address.seeded(owner, "stake:1", Programs.STAKE) == seat)
    }

    @Test
    fun readsStakeStates() = runBlocking {
        val accounts = listOf(
            "new" to stake(vote, 5, starts = 700),
            "earning" to stake(vote, 5, starts = 650),
            "old" to stake(vote, 5, starts = never),
            "stopping" to stake(vote, 5, starts = 650, ends = 700),
            "stopped" to stake(vote, 5, starts = 650, ends = 699),
            "never" to stake(vote, 5, starts = 700, ends = 700),
            "idle" to stake(null),
            "foreign" to stake(vote, 5, starts = 650, staker = vote),
            "empty" to ByteArray(200),
        )
        val http = FakeHttp { method, params ->
            when (method) {
                "getEpochInfo" -> """"result":{"epoch":700,"slotIndex":108000,"slotsInEpoch":432000}"""
                "getRecentPerformanceSamples" -> """"result":[{"numSlots":250,"samplePeriodSecs":60},{"numSlots":350,"samplePeriodSecs":60}]"""
                "getProgramAccounts" -> {
                    val filters = params.list[1]["filters"].list
                    assertEquals("200", filters[0]["dataSize"].text)
                    assertEquals("44", filters[1]["memcmp"]["offset"].text)
                    assertEquals(owner, filters[1]["memcmp"]["bytes"].text)
                    """"result":[${accounts.withIndex().joinToString(",") { (i, entry) -> """{"pubkey":"${entry.first}","account":${state(Programs.STAKE, 1000L - i, entry.second)}}""" }}]"""
                }
                else -> error(method)
            }
        }
        val positions = Stakes(SolanaRpc("x", http), null).positions(owner)
        assertEquals(700, positions.epoch.number)
        assertEquals(64_800_000, positions.epoch.left)
        assertEquals(86_400_000, positions.epoch.length)
        assertEquals(365.25, positions.epoch.perYear, 0.001)
        assertEquals(
            listOf("new" to StakeState.Activating, "earning" to StakeState.Active, "old" to StakeState.Active, "stopping" to StakeState.Deactivating, "stopped" to StakeState.Inactive, "never" to StakeState.Inactive, "idle" to StakeState.Idle),
            positions.accounts.map { it.address to it.state },
        )
        assertEquals(1000L + 999 + 998 + 997 + 996 + 995 + 994, positions.lamports)
        assertNull(positions.accounts.last().vote)
        assertEquals(vote, positions.accounts.first().vote)
    }

    @Test
    fun suggestsValidators() = runBlocking {
        fun entry(number: Int, fee: Int, stake: Long, credits: Long) =
            """{"votePubkey":"${key(number)}","nodePubkey":"${key(number + 100)}","commission":$fee,"activatedStake":$stake,"epochCredits":[[8,${credits * 2},$credits],[9,${credits * 3},${credits * 2}],[10,${credits * 3 + 1},${credits * 3}]]}"""
        val http = FakeHttp { method, _ ->
            when (method) {
                "getInflationRate" -> """"result":{"validator":0.04}"""
                "getSupply" -> """"result":{"value":{"total":2000000}}"""
                "getVoteAccounts" -> """"result":{"current":[${listOf(
                    entry(1, 0, 400_000, 400_000), entry(2, 5, 100_000, 100_000), entry(3, 0, 90_000, 90_000), entry(4, 0, 80_000, 80_000), entry(5, 100, 70_000, 70_000),
                    entry(6, 0, 60_000, 30_000), entry(7, 0, 40, 40), entry(8, 11, 50_000, 50_000), entry(9, 0, 110_000, 110_000),
                ).joinToString(",")},{"votePubkey":"broken","nodePubkey":"x","commission":0,"activatedStake":5,"epochCredits":[]}],"delinquent":[${entry(20, 0, 39_960, 0)}]}"""
                "getProgramAccounts" -> """"result":[{"account":{"data":{"parsed":{"type":"validatorInfo","info":{"keys":[{"pubkey":"V","signer":false},{"pubkey":"${key(104)}","signer":true}],"configData":{"name":" Basalt \uD83D\uDE80  stake\u202Eview "}}}}}},
                    {"account":{"data":{"parsed":{"type":"stakeConfig","info":{}}}}},{"account":{"data":["AA==","base64"]}}]"""
                else -> error(method)
            }
        }
        val stakes = Stakes(SolanaRpc("x", http), null)
        val plain = stakes.validators()
        assertEquals(listOf(9, 3, 4, 2).map(::key), plain.suggested.map { it.vote })
        assertEquals(10, plain.all.size)
        assertFalse(plain.all.getValue(key(20)).online)
        assertEquals(0.08, checkNotNull(plain.yearly(plain.suggested.first())), 0.000001)
        assertEquals(0.076, checkNotNull(plain.yearly(plain.suggested.last())), 0.000001)
        val named = plain.named(stakes.names())
        assertEquals(listOf(4, 9, 3, 2).map(::key), named.suggested.map { it.vote })
        assertEquals("Basalt stake view", named.suggested.first().label)
        assertEquals(Address.short(key(9)), named.suggested[1].label)
        stakes.names()
        assertEquals(1, http.calls.count { it == "getProgramAccounts" })
    }

    @Test
    fun stakesOnlyWhenTheSimulationShowsExactlyThat() = runBlocking {
        val balance = 5_000_000_000L
        val amount = 2_000_000_000L
        val left = balance - amount - rent - 5_140
        val validator = Validator(vote, key(1), 5, 10, true, "Basalt")
        fun made(data: ByteArray, lamports: Long = amount + rent, program: String = Programs.STAKE): (String) -> String? = { if (it == seat) state(program, lamports, data) else null }
        val good = stake(vote, amount, starts = 700)
        val plan = Stakes(SolanaRpc("x", network(balance, left, after = made(good))), null).delegate(owner, validator, amount)
        assertEquals(StakeMove.Delegate, plan.move)
        assertEquals(seat, plan.account)
        assertEquals(5_140, plan.fee)
        assertEquals(rent, plan.deposit)
        assertEquals(left, plan.solLeft)
        assertEquals(validator, plan.validator)
        val second = Address.seeded(owner, "stake:1", Programs.STAKE)
        val moved = Stakes(SolanaRpc("x", network(balance, left, before = { if (it == seat) state(Programs.STAKE, 1, ByteArray(0)) else null }, after = { if (it == second) state(Programs.STAKE, amount + rent, good) else null })), null).delegate(owner, validator, amount)
        assertEquals(second, moved.account)
        val lies = listOf(
            network(balance, left, after = made(stake(owner, amount, starts = 700))),
            network(balance, left, after = made(stake(vote, amount, starts = 700, withdrawer = vote))),
            network(balance, left, after = made(stake(vote, amount, starts = 700, staker = vote))),
            network(balance, left, after = made(stake(vote, amount - 1, starts = 700))),
            network(balance, left, after = made(good, amount)),
            network(balance, left, after = made(good, program = Programs.SYSTEM)),
            network(balance, left, after = made(good.copyOf().also { it[100] = 1 })),
            network(balance, left, after = made(stake(null))),
            network(balance, left - 1, after = made(good)),
            network(balance, left),
        )
        lies.forEach { assertEquals(StakeRefusal.Unexpected, refusal { Stakes(SolanaRpc("x", it), null).delegate(owner, validator, amount) }) }
        assertEquals(StakeRefusal.TooSmall(1_000_000_000), refusal { Stakes(SolanaRpc("x", network(balance, left, after = made(good))), null).delegate(owner, validator, 999_999_999) })
        assertEquals(StakeRefusal.Busy, refusal { Stakes(SolanaRpc("x", network(balance, left, error = """{"InstructionError":[4,{"Custom":16}]}""")), null).delegate(owner, validator, amount) })
        assertEquals(StakeRefusal.NoRoom, refusal { Stakes(SolanaRpc("x", network(balance, left, before = { state(Programs.STAKE, 1, ByteArray(0)) })), null).delegate(owner, validator, amount) })
    }

    @Test
    fun unstakesAndWithdrawsOnlyWhatTheSimulationShows() = runBlocking {
        val balance = 20_000_000L
        val held = 2_000_844_600L
        val active = stake(vote, 2_000_000_000, starts = 650)
        val stopping = stake(vote, 2_000_000_000, starts = 650, ends = 700)
        fun at(data: ByteArray, lamports: Long = held): (String) -> String? = { if (it == seat) state(Programs.STAKE, lamports, data) else null }
        val stop = Stakes(SolanaRpc("x", network(balance, balance - 5_140, at(active), at(stopping))), null).deactivate(owner, seat)
        assertEquals(StakeMove.Deactivate, stop.move)
        assertEquals(held, stop.amount)
        assertEquals(balance - 5_140, stop.solLeft)
        listOf(
            network(balance, balance - 5_140, at(active), at(active)),
            network(balance, balance - 5_140, at(active), at(stopping, held - 1)),
            network(balance, balance - 5_141, at(active), at(stopping)),
            network(balance, balance - 5_140, at(active), at(stake(vote, 2_000_000_000, starts = 650, ends = 700, withdrawer = vote))),
            network(balance, balance - 5_140, at(active)),
        ).forEach { assertEquals(StakeRefusal.Unexpected, refusal { Stakes(SolanaRpc("x", it), null).deactivate(owner, seat) }) }
        assertEquals(StakeRefusal.Gone, refusal { Stakes(SolanaRpc("x", network(balance, balance)), null).deactivate(owner, seat) })
        val out = Stakes(SolanaRpc("x", network(balance, balance + held - 5_140, at(stopping))), null).withdraw(owner, seat)
        assertEquals(StakeMove.Withdraw, out.move)
        assertEquals(BigInteger.valueOf(held), out.arrives)
        assertEquals(balance + held - 5_140, out.solLeft)
        listOf(
            network(balance, balance + held - 5_141, at(stopping)),
            network(balance, balance + held - 5_140, at(stopping), at(stopping, 1)),
        ).forEach { assertEquals(StakeRefusal.Unexpected, refusal { Stakes(SolanaRpc("x", it), null).withdraw(owner, seat) }) }
        assertEquals(StakeRefusal.Locked, refusal { Stakes(SolanaRpc("x", network(balance, balance, at(stopping), error = """{"InstructionError":[2,{"Custom":1}]}""")), null).withdraw(owner, seat) })
        assertEquals(StakeRefusal.NeedsSol, refusal { Stakes(SolanaRpc("x", network(balance, balance, at(stopping), error = "\"InsufficientFundsForFee\"")), null).withdraw(owner, seat) })
    }

    @Test
    fun depositsOnlyWhenJitoSolArrives() = runBlocking {
        val pool = Base64.getDecoder().decode(checkNotNull(javaClass.getResource("/jito-pool.txt")).readText().trim())
        val target = Address.tokenAccount(owner, Pool.JITOSOL, Programs.TOKEN)
        val balance = 3_000_000_000L
        val amount = 1_000_000_000L
        fun token(mint: String, amount: Long) = state(Programs.TOKEN, rent, ByteBuffer.allocate(165).order(ByteOrder.LITTLE_ENDIAN).put(Address.bytes(mint)).put(Address.bytes(owner)).putLong(amount).put(108, 1).array())
        fun before(held: Long?): (String) -> String? = { if (it == Pool.JITO) state(Programs.STAKE_POOL, 1, pool) else if (it == target && held != null) token(Pool.JITOSOL, held) else null }
        fun after(held: Long, mint: String = Pool.JITOSOL): (String) -> String? = { if (it == target) token(mint, held) else null }
        val first = Stakes(SolanaRpc("x", network(balance, balance - amount - rent - 5_140, before(null), after(759_019_544)))).deposit(owner, amount)
        assertEquals(BigInteger.valueOf(759_019_544), first.arrives)
        assertEquals(rent, first.deposit)
        val again = Stakes(SolanaRpc("x", network(balance, balance - amount - 5_140, before(10), after(759_019_554)))).deposit(owner, amount)
        assertEquals(BigInteger.valueOf(759_019_544), again.arrives)
        assertEquals(0, again.deposit)
        assertEquals(balance - amount - 5_140, again.solLeft)
        listOf(
            network(balance, balance - amount - 5_140, before(10), after(758_000_000)),
            network(balance, balance - amount - 5_141, before(10), after(759_019_554)),
            network(balance, balance - amount - 5_140, before(10), after(10)),
            network(balance, balance - amount - 5_140, before(null), after(759_019_544)),
        ).forEach { assertEquals(StakeRefusal.Unexpected, refusal { Stakes(SolanaRpc("x", it)).deposit(owner, amount) }) }
        assertEquals(StakeRefusal.Busy, refusal { Stakes(SolanaRpc("x", network(balance, balance, before(10), error = """{"InstructionError":[2,{"Custom":17}]}"""))).deposit(owner, amount) })
        assertEquals(StakeRefusal.Closed, refusal { Stakes(SolanaRpc("x", network(balance, balance)), null).deposit(owner, amount) })
    }
}
