package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class EthereumTest {
    private val friend = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val seed = Mnemonic.seed("test test test test test test test test test test test junk".split(' '), "")
    private val key = EthereumKeys.privateKey(seed)
    private val me = EthereumKeys.address(seed)
    private val steth = EthereumAsset.Steth.contract(false)!!
    private val usdc = EthereumAsset.Usdc.contract(false)!!
    private val queue = "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"
    private val ether = BigInteger.TEN.pow(18)
    private val zero = EthereumAddress.ZERO

    @Test
    fun derivesTheUsualAddresses() {
        assertEquals("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266", me)
        assertEquals("ac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80", Hex.of(key))
        assertEquals(friend, EthereumKeys.address(Mnemonic.seed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(' '), "")))
    }

    @Test
    fun readsAddresses() {
        fun valid(text: String, chain: Long = 1) = (EthereumAddress.read(text, chain) as? EthereumTarget.Valid)?.address
        assertEquals(friend, valid(friend))
        assertEquals(friend, valid(" ${friend.lowercase()} "))
        assertEquals(friend, valid("ethereum:$friend"))
        assertEquals(friend, valid("ethereum:$friend@1?value=1"))
        assertEquals("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", valid("0x5aaeb6053f3e94c9b9a09f33669435e7ef1beaed"))
        assertEquals(EthereumTarget.Mistyped, EthereumAddress.read(friend.replace("EfF", "eFF"), 1))
        assertEquals(EthereumTarget.Request, EthereumAddress.read("ethereum:$friend@137", 1))
        assertEquals(EthereumTarget.Request, EthereumAddress.read("ethereum:$usdc/transfer?address=$friend", 1))
        listOf("", "0x", friend.dropLast(1), friend + "0", "0x" + "g".repeat(40), "ltc1qw508d6qejxtdg4y5r3zarvary0c5xw7kgmn4n9", Holding.SOL_MINT).forEach { assertEquals(it, EthereumTarget.Invalid, EthereumAddress.read(it, 1)) }
    }

    @Test
    fun signsTheSameAsAnotherLibrary() {
        val plain = EthereumTx(1, 7, BigInteger.valueOf(20_000_000), BigInteger.valueOf(160_000_000), 21_000, friend, BigInteger.TEN.pow(17), ByteArray(0))
        val signed = plain.sign(key)
        assertEquals("0x02f87201078401312d008409896800825208949858effd232b4033e47d90003d41ec34ecaeda9488016345785d8a000080c080a0b0316d0d3dd46b6185aad709728bb57230582e77274eb0fb0f765fd33f9e813ca03b11a8fab56ebb773f03e6f20f62bb92b9c52c68f7d81125b27b63d3e78a3c02", signed.hex)
        assertEquals("0x149bde866008f291e63bada2663b98ae9076ca30129f656ce63e177d21c706cd", signed.hash)
        assertTrue(plain.matches(signed, me))
        assertFalse(plain.matches(signed, friend))
        val data = Abi.call("transfer(address,uint256)", Abi.address(friend), Abi.word(1_500_000))
        val token = EthereumTx(1, 0, BigInteger.valueOf(1_000_000), BigInteger.valueOf(3_000_000_000), 65_000, usdc, BigInteger.ZERO, data)
        assertEquals("0xa126b197fd5cde69fee7d2eb41e81cc723fdafb321c98426eba2eb1cdf54af61", token.sign(key).hash)
        val bent = EthereumTx(1, 7, BigInteger.valueOf(20_000_000), BigInteger.valueOf(160_000_000), 21_000, friend, BigInteger.TEN.pow(17) + BigInteger.ONE, ByteArray(0))
        assertFalse(bent.matches(signed, me))
        assertFalse(plain.matches(EthereumSigned(signed.bytes.copyOf(signed.bytes.size - 1)), me))
    }

    @Test
    fun signsLidoPermits() {
        val domain = Permit.domain("Liquid staked Ether 2.0", "2", 1, steth)
        assertEquals("260e7e1a220ea89b9454cbcdc1fcc44087325df199a3986e560d75db18b2e253", Hex.of(domain))
        val digest = Permit.digest(domain, me, queue, ether / BigInteger.TWO, BigInteger.valueOf(3), 1_800_000_000)
        assertEquals("153ccd2f3c188e66ce2cdf7b0d28b90676eee2b38b2a7528fcb9b571fed85619", Hex.of(digest))
        val signature = Secp256k1.signRecoverable(digest, key)
        assertEquals("3db34f3620237c5cbe6d07fa5cf036361fc1e6400fd38c0f548904f9f2211cd8", signature.r.toString(16))
        assertEquals("6e136ef0dee42b5ce0748f7a2f84adaf18b12971b5351c3bf3065a0000598ffb", signature.s.toString(16))
        assertTrue(signature.odd)
    }

    @Test
    fun readsBackRlp() {
        val long = ByteArray(300) { it.toByte() }
        val items = (Rlp.read(Rlp.list(listOf(Rlp.bytes(long), Rlp.number(BigInteger.ZERO), Rlp.number(BigInteger.valueOf(127)), Rlp.list(emptyList())))) as RlpItem.Items).list
        assertTrue((items[0] as RlpItem.Bytes).value.contentEquals(long))
        assertEquals(0, (items[1] as RlpItem.Bytes).value.size)
        assertEquals(127, (items[2] as RlpItem.Bytes).value.single().toInt())
        assertNull(Rlp.read(byteArrayOf(0xc3.toByte(), 1)))
    }

    private fun word(value: BigInteger) = Hex.of(Abi.word(value))
    private fun pad(address: String) = "0x" + address.removePrefix("0x").lowercase().padStart(64, '0')
    private fun moved(contract: String, from: String, to: String, amount: BigInteger) = """{"address":"$contract","topics":["${EthereumEffects.TRANSFER}","${pad(from)}","${pad(to)}"],"data":"0x${word(amount)}"}"""
    private fun approved(contract: String, spender: String, amount: BigInteger) = """{"address":"$contract","topics":["${EthereumEffects.APPROVAL}","${pad(me)}","${pad(spender)}"],"data":"0x${word(amount)}"}"""
    private fun piece(from: String, to: String, id: Int) = """{"address":"$queue","topics":["${EthereumEffects.TRANSFER}","${pad(from)}","${pad(to)}","0x${word(BigInteger.valueOf(id.toLong()))}"],"data":"0x"}"""

    private inner class Network(val logs: List<List<String>>, val balance: BigInteger = ether * BigInteger.TWO, val pending: Int = 4, val worked: Boolean = true) : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement("{}")

        override suspend fun post(url: String, body: String): JsonElement {
            fun data(signature: String) = Hex.of(Abi.call(signature)) in body
            val result = when (Regex("\"method\":\"(\\w+)\"").find(body)?.groupValues?.get(1)) {
                "eth_getBalance" -> "\"${Hex.quantity(balance)}\""
                "eth_getTransactionCount" -> if ("pending" in body) "\"0x$pending\"" else "\"0x4\""
                "eth_getCode" -> "\"0x\""
                "eth_call" -> if (data("isPaused()") || data("nonces(address)")) "\"0x${word(BigInteger.ZERO)}\"" else "\"0x${word(ether * BigInteger.TEN)}\""
                "eth_simulateV1" -> {
                    val error = if (worked) "" else ""","error":{"code":3,"message":"execution reverted: STAKE_LIMIT"}"""
                    """[{"calls":[${logs.joinToString(",") { """{"status":"${if (worked) "0x1" else "0x0"}","gasUsed":"0x${if (logs.size == 1 && it.size == 1) "5208" else "186a0"}","logs":[${it.joinToString(",")}]$error}""" }}]}]"""
                }
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$result}""")
        }
    }

    private val fees = EthereumFees(BigInteger.valueOf(1_000_000_000), BigInteger.valueOf(1_000_000), BigInteger.valueOf(100_000_000), BigInteger.valueOf(1_000_000_000))

    private fun client(vararg logs: List<String>, balance: BigInteger = ether * BigInteger.TWO, pending: Int = 4, worked: Boolean = true) = EthereumClient(Network(logs.toList(), balance, pending, worked), test = false)

    private fun refused(block: suspend () -> Unit): EthereumRefusal {
        try {
            runBlocking { block() }
        } catch (refused: EthereumRefused) {
            return refused.refusal
        }
        throw AssertionError("Nothing was refused")
    }

    @Test
    fun plansASend() = runBlocking {
        val half = ether / BigInteger.TWO
        val plan = client(listOf(moved(EthereumEffects.ETH, me, friend, half))).send(me, friend, EthereumAsset.Eth, half, false, fees, fees.normal)
        assertEquals(21_000, plan.tx.gas)
        assertEquals(half, plan.tx.value)
        assertEquals(4, plan.tx.nonce)
        assertEquals(BigInteger.valueOf(2_100_000_000), plan.tx.most)
        assertEquals(BigInteger.valueOf(21_000) * BigInteger.valueOf(1_100_000_000), plan.fee)
        val coins = client(listOf(moved(usdc, me, friend, BigInteger.TEN))).send(me, friend, EthereumAsset.Usdc, BigInteger.TEN, false, fees, fees.normal)
        assertEquals(usdc, coins.tx.to)
        assertEquals(BigInteger.ZERO, coins.tx.value)
        assertEquals("a9059cbb" + word(BigInteger(friend.drop(2), 16)) + word(BigInteger.TEN), Hex.of(coins.tx.data))
    }

    @Test
    fun refusesSendsThatLookWrong() {
        val half = ether / BigInteger.TWO
        fun send(client: EthereumClient, to: String = friend, asset: EthereumAsset = EthereumAsset.Eth, amount: BigInteger = half) = refused { client.send(me, to, asset, amount, false, fees, fees.normal) }
        val honest = moved(EthereumEffects.ETH, me, friend, half)
        assertEquals(EthereumRefusal.OwnAddress, send(client(listOf(honest)), to = me))
        assertEquals(EthereumRefusal.NobodyHasTheKey, send(client(listOf(honest)), to = zero))
        assertTrue(send(client(listOf(honest)), to = EthereumAddress.checksum(usdc)) is EthereumRefusal.CoinContract)
        assertEquals(EthereumRefusal.Waiting, send(client(listOf(honest), pending = 5)))
        assertEquals(EthereumRefusal.NotEnough, send(client(listOf(honest)), amount = ether * BigInteger.TEN))
        assertTrue(send(client(listOf(honest), balance = half)) is EthereumRefusal.NeedsEth)
        assertEquals(EthereumRefusal.Unexpected, send(client(listOf(moved(EthereumEffects.ETH, me, queue, half)))))
        assertEquals(EthereumRefusal.Unexpected, send(client(listOf(honest, moved(usdc, me, queue, BigInteger.ONE)))))
        assertEquals(EthereumRefusal.Unexpected, send(client(listOf(honest, approved(usdc, queue, BigInteger.ONE)))))
        assertEquals(EthereumRefusal.Unexpected, send(client(listOf(moved(usdc, me, friend, BigInteger.TWO))), asset = EthereumAsset.Usdc, amount = BigInteger.ONE))
        assertEquals(EthereumRefusal.FeeTooHigh, refused { client(listOf(honest)).send(me, friend, EthereumAsset.Eth, half, false, EthereumFees(BigInteger.TEN.pow(13), BigInteger.ONE, BigInteger.ONE, BigInteger.ONE), BigInteger.ONE) })
    }

    @Test
    fun checksStakingMoves() = runBlocking {
        val minted = ether - BigInteger.TWO
        val stake = client(listOf(moved(EthereumEffects.ETH, me, steth, ether), moved(steth, zero, me, minted))).stake(me, ether, fees, fees.normal)
        assertEquals(minted, stake.arrives)
        assertEquals(130_000, stake.tx.gas)
        assertEquals(EthereumRefusal.Unexpected, refused { client(listOf(moved(EthereumEffects.ETH, me, steth, ether), moved(steth, zero, me, minted / BigInteger.TWO))).stake(me, ether, fees, fees.normal) })
        assertEquals(EthereumRefusal.Closed, refused { client(emptyList(), worked = false).stake(me, ether, fees, fees.normal) })

        val granted = listOf(approved(steth, queue, ether))
        val asked = listOf(approved(steth, queue, BigInteger.ZERO), moved(steth, me, queue, ether), piece(zero, me, 9))
        val exit = client(granted, asked).unstake(me, ether, fees, fees.normal)
        assertEquals(ether, exit.permit?.amount)
        assertEquals(EthereumRefusal.Unexpected, refused { client(granted, asked.drop(1).plus(approved(steth, queue, ether))).unstake(me, ether, fees, fees.normal) })
        assertEquals(EthereumRefusal.Unexpected, refused { client(granted, asked.dropLast(1)).unstake(me, ether, fees, fees.normal) })
        assertTrue(refused { client(granted, asked).unstake(me, BigInteger.TEN.pow(22), fees, fees.normal) } is EthereumRefusal.TooMuch)

        val request = WithdrawalRequest(BigInteger.valueOf(9), ether, 0, true)
        val claim = client(listOf(moved(EthereumEffects.ETH, queue, me, minted), piece(me, zero, 9))).withdraw(me, request, fees, fees.normal)
        assertEquals(minted, claim.arrives)
        assertEquals(EthereumRefusal.Unexpected, refused { client(listOf(moved(EthereumEffects.ETH, queue, me, minted), piece(me, zero, 8))).withdraw(me, request, fees, fees.normal) })
    }

    @Test
    fun readsHistory() = runBlocking {
        val low = me.lowercase()
        fun row(hash: String, from: String, to: String, value: String, more: String = "") = """{"hash":"$hash","timeStamp":"17000000${hash.takeLast(2)}","from":"$from","to":"$to","value":"$value","isError":"0"$more}"""
        val http = object : Http {
            override suspend fun post(url: String, body: String): JsonElement = throw AssertionError()
            override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
                """{"status":"1","result":[${
                    when {
                        "action=txlistinternal" in url -> row("0x13", queue, low, "7")
                        "action=txlist" in url -> listOf(
                            row("0x10", low, friend.lowercase(), "5"), row("0x11", low, steth, "6"), row("0x12", low, queue, "0"), row("0x13", low, queue, "0"),
                            row("0x14", low, friend.lowercase(), "9").replace("\"isError\":\"0\"", "\"isError\":\"1\""),
                        ).joinToString(",")
                        else -> listOf(
                            row("0x11", zero, low, "6", ""","contractAddress":"$steth""""), row("0x12", low, queue, "3", ""","contractAddress":"$steth""""),
                            row("0x15", friend.lowercase(), low, "8", ""","contractAddress":"$usdc""""), row("0x16", low, zero, "0", ""","contractAddress":"$usdc""""),
                            row("0x17", friend.lowercase(), low, "8", ""","contractAddress":"0x1111111111111111111111111111111111111111""""),
                        ).joinToString(",")
                    }
                }]}""",
            )
        }
        val found = EthereumHistory(http, "https://api.test/etherscan", test = false).entries(me).associateBy { it.hash }
        assertEquals(setOf("0x10", "0x11", "0x12", "0x13", "0x14", "0x15"), found.keys)
        assertEquals(EntryKind.Sent, found["0x10"]?.kind)
        assertEquals(friend, found["0x10"]?.other)
        assertEquals(EntryKind.Staked, found["0x11"]?.kind)
        assertEquals(EntryKind.Unstaked, found["0x12"]?.kind)
        assertEquals(EntryKind.Withdrawn, found["0x13"]?.kind)
        assertEquals(EntryKind.Failed, found["0x14"]?.kind)
        assertEquals(EntryKind.Received, found["0x15"]?.kind)
        assertEquals(EthereumAsset.Usdc, found["0x15"]?.into?.first)
    }

    private inner class Trap(val kind: List<String>, val real: List<String>) : Http {
        private val calm = Network(listOf(kind))
        private val open = Network(listOf(real))
        val asked = mutableListOf<String>()

        override suspend fun get(url: String): JsonElement = calm.get(url)

        override suspend fun post(url: String, body: String): JsonElement {
            if ("eth_feeHistory" in body) return Json.parseToJsonElement("""{"result":{"baseFeePerGas":["0x3b9aca00"],"reward":[["0xf4240","0x5f5e100","0x3b9aca00"]]}}""")
            if ("eth_simulateV1" !in body) return calm.post(url, body)
            asked += body
            return if ("prevRandao" in body && "maxFeePerGas" in body && "\"baseFeePerGas\":\"0x3b9aca00\"" in body) open.post(url, body) else calm.post(url, body)
        }
    }

    @Test
    fun showsWhatASiteReallyDoes() = runBlocking {
        val half = ether / BigInteger.TWO
        val trap = Trap(listOf(moved(EthereumEffects.ETH, friend, me, half)), listOf(moved(EthereumEffects.ETH, me, friend, half)))
        val site = EthereumClient(trap, test = false).site(me, EthereumCall(friend, BigInteger.ZERO, byteArrayOf(1, 2, 3, 4)), null)
        assertEquals(half.negate(), site.effects.changes[EthereumEffects.ETH])
        assertEquals(2, trap.asked.size)
        assertTrue("\"gas\":\"${Hex.quantity(BigInteger.valueOf(site.tx.gas))}\"" in trap.asked.last())
    }

    @Test
    fun noticesPermissionsGivenThroughPermit2() {
        val token = EthereumAsset.Usdc.contract(false)!!
        fun effects(topic: String, amount: BigInteger, more: Int) = EthereumEffects(true, null, 50_000, me.lowercase(), listOf(EthereumEffects.Log("0x000000000022d473030f116ddee9f6b43ac78ba3", listOf(topic, pad(me), pad(token), pad(friend)), Abi.word(amount) + ByteArray(32 * more))))
        val most = BigInteger.ONE.shiftLeft(160) - BigInteger.ONE
        listOf(effects(EthereumEffects.VAULT_APPROVAL, most, 1), effects(EthereumEffects.VAULT_PERMIT, most, 2)).forEach { found ->
            val given = found.allowed.single()
            assertEquals(token.lowercase(), given.contract)
            assertEquals(friend.lowercase(), given.spender)
            assertTrue(given.unlimited)
            assertTrue(found.allowances)
        }
        assertTrue(effects(EthereumEffects.VAULT_APPROVAL, BigInteger.ZERO, 1).allowed.isEmpty())
    }

    @Test
    fun anUnansweredSendIsNeverCalledRefused() = runBlocking {
        val http = object : Http {
            override suspend fun get(url: String): JsonElement = throw AssertionError()
            override suspend fun post(url: String, body: String): JsonElement =
                if ("first" in url) throw java.io.IOException("late") else Json.parseToJsonElement("""{"error":{"code":-32000,"message":"nonce too low"}}""")
        }
        val failure = runCatching { EthereumRpc(listOf("https://first", "https://second"), http).call("eth_sendRawTransaction") }.exceptionOrNull()
        assertTrue(failure is java.io.IOException && failure !is RpcFailure)
    }
}
