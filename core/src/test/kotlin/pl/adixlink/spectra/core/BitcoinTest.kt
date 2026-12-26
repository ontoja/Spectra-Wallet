package pl.adixlink.spectra.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.Collections

class BitcoinTest {
    private val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")
    private val seed = Mnemonic.seed(words, "")
    private val node = BitcoinAccount.node(seed, test = false)
    private val account = BitcoinAccount.of(node, test = false)
    private val friend = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"
    private val friendScript = (BitcoinAddress.read(friend, false) as BitcoinTarget.Valid).script

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private class Out(val address: String, val value: Long, val script: String)

    private class Tx(val id: String, val from: List<Triple<String, Int, Out>>, val to: List<Out>, val confirmed: Boolean, val witness: List<Pair<String, String>> = emptyList())

    private class Ledger(var txs: List<Tx> = emptyList()) : Http {
        val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val sent = mutableListOf<String>()
        var down = emptySet<String>()
        @Volatile var stuck = ""
        var reply: (String, String) -> String = { _, _ -> throw IOException("offline") }

        private fun json(tx: Tx): String {
            val ins = tx.from.mapIndexed { i, (id, vout, out) ->
                val witness = tx.witness.getOrNull(i)?.let { "\"${it.first}\",\"${it.second}\"" }.orEmpty()
                """{"txid":"$id","vout":$vout,"sequence":4294967293,"witness":[$witness],"prevout":{"scriptpubkey_address":"${out.address}","scriptpubkey":"${out.script}","value":${out.value}}}"""
            }
            val outs = tx.to.map { """{"scriptpubkey_address":"${it.address}","scriptpubkey":"${it.script}","value":${it.value}}""" }
            val fee = maxOf(0, tx.from.sumOf { it.third.value } - tx.to.sumOf { it.value })
            val status = if (tx.confirmed) """{"confirmed":true,"block_time":1700000000}""" else """{"confirmed":false}"""
            return """{"txid":"${tx.id}","version":2,"locktime":0,"vin":[${ins.joinToString(",")}],"vout":[${outs.joinToString(",")}],"fee":$fee,"status":$status}"""
        }

        private fun stats(address: String, confirmed: Boolean): String {
            val list = txs.filter { it.confirmed == confirmed }
            val got = list.sumOf { tx -> tx.to.filter { it.address == address }.sumOf { it.value } }
            val spent = list.sumOf { tx -> tx.from.filter { it.third.address == address }.sumOf { it.third.value } }
            val count = list.count { tx -> tx.to.any { it.address == address } || tx.from.any { it.third.address == address } }
            return """{"funded_txo_sum":$got,"spent_txo_sum":$spent,"tx_count":$count}"""
        }

        override suspend fun get(url: String): JsonElement {
            asked += url
            if (stuck.isNotEmpty() && stuck in url) delay(60_000)
            if (down.any { it in url }) throw IOException("down")
            val path = url.substringAfter("/api")
            val address = path.substringAfter("/address/").substringBefore('/')
            return Json.parseToJsonElement(
                when {
                    path.endsWith("/utxo") -> {
                        val spent = txs.flatMap { tx -> tx.from.map { it.first to it.second } }.toSet()
                        txs.flatMap { tx -> tx.to.mapIndexedNotNull { i, out -> if (out.address == address && (tx.id to i) !in spent) """{"txid":"${tx.id}","vout":$i,"value":${out.value},"status":{"confirmed":${tx.confirmed}}}""" else null } }.joinToString(",", "[", "]")
                    }
                    path.endsWith("/txs") -> txs.filter { tx -> tx.to.any { it.address == address } || tx.from.any { it.third.address == address } }.joinToString(",", "[", "]", transform = ::json)
                    path.startsWith("/address/") -> """{"address":"$address","chain_stats":${stats(address, true)},"mempool_stats":${stats(address, false)}}"""
                    path.startsWith("/tx/") -> json(txs.firstOrNull { it.id == path.substringAfter("/tx/") } ?: throw HttpFailure(404))
                    path == "/v1/fees/recommended" -> """{"fastestFee":4,"halfHourFee":2.2,"hourFee":0.4,"minimumFee":0.1}"""
                    path == "/fee-estimates" -> """{"1":9.2,"3":5.1,"6":0.8}"""
                    else -> throw IOException(url)
                },
            )
        }

        override suspend fun post(url: String, body: String): JsonElement = throw IOException(url)

        override suspend fun postText(url: String, body: String): String = reply(url, body).also { sent += body }
    }

    private fun out(spot: BitcoinSpot, value: Long) = Out(account.address(spot), value, hex(account.script(spot)))

    private fun deposit(id: String, spot: BitcoinSpot, value: Long, confirmed: Boolean = true) = Tx(id.repeat(32), listOf(Triple("99".repeat(32), 0, Out(friend, value + 100, hex(friendScript)))), listOf(out(spot, value)), confirmed)

    private fun wallet(ledger: Ledger, known: BitcoinKnown = BitcoinKnown()) = BitcoinWallet(account, BitcoinClient(ledger, false), known)

    private fun mined(plan: LitecoinPlan, signed: LitecoinSigned, wallet: BitcoinWallet, confirmed: Boolean): Tx {
        val spots = (0..30).flatMap { listOf(BitcoinSpot(false, it), BitcoinSpot(true, it)) }.associateBy { hex(account.script(it)) }
        return Tx(
            signed.txid,
            plan.inputs.map { Triple(it.txid, it.vout, out(wallet.spot(it), it.value)) },
            plan.outputs.map { o -> spots[hex(o.script)]?.let { out(it, o.value) } ?: Out(friend, o.value, hex(o.script)) },
            confirmed,
            witnesses(signed.hex, plan.inputs.size),
        )
    }

    private fun witnesses(hex: String, count: Int): List<Pair<String, String>> {
        var at = hex.length - 8
        return List(count) {
            val key = hex.substring(at - 66, at)
            at -= 68
            val size = listOf(71, 72, 73).first { hex.substring(at - it * 2 - 4, at - it * 2) == "02%02x".format(it) }
            val signature = hex.substring(at - size * 2, at)
            at -= size * 2 + 4
            signature to key
        }.reversed()
    }

    @Test
    fun derivesTheBip84Addresses() {
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", account.first)
        assertEquals("bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g", account.address(BitcoinSpot(false, 1)))
        assertEquals("bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el", account.address(BitcoinSpot(true, 0)))
        listOf(BitcoinSpot(false, 0), BitcoinSpot(false, 7), BitcoinSpot(true, 3)).forEach { assertEquals(hex(account.publicKey(it)), hex(Secp256k1.publicKey(BitcoinAccount.privateKey(node, it)))) }
        assertTrue(Secret(ByteArray(16)).bitcoin(true).first.startsWith("tb1q"))
    }

    @Test
    fun readsAddresses() {
        fun read(text: String, test: Boolean = false) = BitcoinAddress.read(text, test)
        fun script(text: String, test: Boolean = false) = hex((read(text, test) as BitcoinTarget.Valid).script)
        assertEquals("0014751e76e8199196d454941c45d1b3a323f1433bd6", script("BITCOIN:BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4?amount=1"))
        assertEquals("512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", script("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0"))
        assertEquals("76a91462e907b15cbf27d5425399ebf6f0fb50ebb88f1888ac", script("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"))
        assertEquals("a914b472a266d0bd89c13706a4132ccfb16f7c3b9fcb87", script("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"))
        assertEquals(BitcoinTarget.Litecoin, read(Bech32.segwit("ltc", 0, ByteArray(20))))
        assertEquals(BitcoinTarget.OtherNetwork, read("tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"))
        assertEquals(BitcoinTarget.OtherNetwork, read("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", test = true))
        assertEquals(BitcoinTarget.Invalid, read("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNb"))
        assertEquals(BitcoinTarget.Invalid, read("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t5"))
        assertEquals(BitcoinTarget.Invalid, read(""))
    }

    @Test
    fun findsMoneyOnEveryAddress() = runBlocking {
        val far = BitcoinSpot(false, 19)
        val ledger = Ledger(listOf(deposit("a1", BitcoinSpot.First, 50_000), deposit("a2", far, 7_000), deposit("a3", BitcoinSpot(false, 25), 900, confirmed = false)))
        val known = BitcoinKnown()
        val wallet = wallet(ledger, known)
        assertTrue(wallet.refresh())
        assertEquals(57_000, wallet.balance.confirmed)
        assertEquals(900, wallet.balance.pending)
        assertEquals(account.first, wallet.receiving(fresh = false))
        assertEquals(account.address(BitcoinSpot(false, 26)), wallet.receiving(fresh = true))
        assertEquals(listOf(true, true, false), wallet.coins().map { it.confirmed }.sortedDescending())
        assertEquals(3, wallet.history().size)
        assertTrue(ledger.asked.none { account.address(BitcoinSpot(true, 5)) in it })

        ledger.asked.clear()
        assertTrue(wallet(ledger, known).also { it.refresh() }.balance.confirmed == 57_000L)
        assertTrue(ledger.asked.size < 8)
    }

    @Test
    fun staysOnOneAddressOrMovesOn() = runBlocking {
        val wallet = wallet(Ledger())
        wallet.refresh()
        assertEquals(account.first, wallet.receiving(true))
        assertEquals(0, wallet.balance.total)
        assertEquals(BitcoinSpot.First, wallet.returning(false))
        assertEquals(BitcoinSpot(true, 0), wallet.returning(true))
    }

    @Test
    fun fallsBackToTheSecondServer() = runBlocking {
        val ledger = Ledger(listOf(deposit("a1", BitcoinSpot.First, 50_000))).apply { down = setOf("mempool.space") }
        val wallet = wallet(ledger)
        wallet.refresh()
        assertEquals(50_000, wallet.balance.total)
        val fees = BitcoinClient(ledger, false).fees()
        assertEquals(listOf(1L, 6L, 10L), listOf(fees.slow, fees.normal, fees.fast))
        ledger.down = emptySet()
        val main = BitcoinClient(ledger, false).fees()
        assertEquals(listOf(1L, 3L, 4L), listOf(main.slow, main.normal, main.fast))
        ledger.down = setOf("mempool.space", "blockstream.info")
        try {
            wallet(ledger).refresh()
            fail("expected a failure")
        } catch (_: IOException) {
        }
    }

    @Test
    fun doesNotWaitForAStuckServer() = runBlocking {
        val ledger = Ledger(listOf(deposit("a1", BitcoinSpot.First, 50_000))).apply { stuck = "mempool.space" }
        val client = BitcoinClient(ledger, false)
        val wallet = BitcoinWallet(account, client)
        val start = System.currentTimeMillis()
        wallet.refresh()
        assertEquals(50_000, wallet.balance.total)
        assertEquals(10, client.fees().fast)
        assertTrue(System.currentTimeMillis() - start < 4_000)
    }

    @Test
    fun sendsFromSeveralAddressesAndSpeedsUp() = runBlocking {
        val ledger = Ledger(listOf(deposit("a1", BitcoinSpot.First, 40_000), deposit("a2", BitcoinSpot(false, 1), 30_000), deposit("a3", BitcoinSpot(false, 2), 20_000)))
        val wallet = wallet(ledger)
        wallet.refresh()
        val network = BitcoinNetwork(BitcoinClient(ledger, false), wallet) { true }
        val plan = LitecoinTx.plan(wallet.coins(), friendScript, 60_000, 2, network.change, false, BitcoinTx.DUST)
        assertEquals(2, plan.inputs.size)
        assertEquals(hex(account.script(BitcoinSpot(true, 0))), hex(plan.outputs[1].script))
        val signed = network.sign(plan, node)!!
        assertTrue(signed.vsize * 2L <= plan.fee && plan.fee <= signed.vsize * 2L + 6)

        val first = mined(plan, signed, wallet, confirmed = false)
        ledger.txs += first
        assertTrue(wallet.refresh())
        assertEquals(90_000 - 60_000 - plan.fee, wallet.balance.total)
        val entry = wallet.history().first()
        assertEquals(-60_000 - plan.fee, entry.change)
        assertEquals(friend, entry.other)
        assertTrue(entry.replaceable)
        assertFalse(wallet.history().last().replaceable)

        val sent = wallet.sent(signed.txid)!!
        assertEquals(plan.fee, sent.fee)
        assertEquals(60_000, sent.pay.value)
        val faster = BitcoinTx.faster(sent, wallet.coins(), 10, network.change)
        assertEquals(plan.inputs.map { it.txid }, faster.inputs.map { it.txid })
        assertEquals(60_000, faster.outputs[0].value)
        assertEquals(hex(friendScript), hex(faster.outputs[0].script))
        assertTrue(faster.fee >= sent.fee + sent.vsize && faster.change < plan.change)
        val again = network.sign(faster, node)!!
        assertTrue(again.txid != signed.txid)

        ledger.txs = ledger.txs - first + mined(faster, again, wallet, confirmed = false)
        assertTrue(wallet.refresh())
        assertEquals(listOf(again.txid), wallet.history().filter { it.change < 0 }.map { it.txid })

        val steep = BitcoinTx.faster(sent, wallet.coins(), 60, network.change)
        assertEquals(3, steep.inputs.size)
        assertNotNull(network.sign(steep, node))
        try {
            BitcoinTx.faster(sent, wallet.coins(), 400, network.change)
            fail("expected a refusal")
        } catch (refused: LitecoinRefused) {
            assertEquals(LitecoinRefusal.NotEnough, refused.refusal)
        }
    }

    @Test
    fun neverSpeedsUpWhatTheWalletDidNotSign() = runBlocking {
        val ledger = Ledger(listOf(deposit("a1", BitcoinSpot.First, 40_000)))
        val wallet = wallet(ledger)
        wallet.refresh()
        val network = BitcoinNetwork(BitcoinClient(ledger, false), wallet) { false }
        val plan = LitecoinTx.plan(wallet.coins(), friendScript, 10_000, 2, network.change, false, BitcoinTx.DUST)
        val signed = network.sign(plan, node)!!
        val real = mined(plan, signed, wallet, confirmed = false)
        val thief = Out("bc1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qccfmv3", 10_000, "00201863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262")
        ledger.txs += real
        assertNotNull(wallet.sent(signed.txid))
        ledger.txs = ledger.txs.dropLast(1) + Tx(real.id, real.from, listOf(thief, real.to[1]), false, real.witness)
        assertNull(wallet.sent(signed.txid))
        val coin = plan.inputs.single()
        val fake = LitecoinTx.assemble(2, listOf(LitecoinTx.outpoint(coin.txid, coin.vout)), listOf(BitcoinTx.REPLACEABLE), listOf(LitecoinOutput(ByteArray(34) { i -> thief.script.substring(i * 2, i * 2 + 2).toInt(16).toByte() }, 10_000)), listOf(emptyList()), 0)
        ledger.txs = ledger.txs.dropLast(1) + Tx(fake.txid, real.from, listOf(thief), false, real.witness)
        assertNull(wallet.sent(fake.txid))
    }

    @Test
    fun broadcastsThroughEitherServer() = runBlocking {
        val ledger = Ledger(listOf(deposit("a1", BitcoinSpot.First, 40_000)))
        val wallet = wallet(ledger)
        wallet.refresh()
        val client = BitcoinClient(ledger, false)
        val network = BitcoinNetwork(client, wallet) { false }
        val plan = LitecoinTx.plan(wallet.coins(), friendScript, 0, 1, network.change, true, BitcoinTx.DUST)
        assertEquals(40_000 - plan.fee, plan.amount)
        val signed = network.sign(plan, node)!!
        ledger.reply = { url, _ -> if ("mempool.space" in url) throw IOException("timeout") else signed.txid }
        assertEquals(signed.txid, client.broadcast(signed))
        ledger.reply = { _, _ -> throw HttpFailure(400) }
        try {
            client.broadcast(signed)
            fail("expected a refusal")
        } catch (failure: HttpFailure) {
            assertEquals(400, failure.status)
        }
        ledger.reply = { url, _ -> if ("mempool.space" in url) throw IOException("timeout") else throw HttpFailure(400) }
        try {
            client.broadcast(signed)
            fail("expected an unclear answer")
        } catch (failure: IOException) {
            assertFalse(failure is HttpFailure)
        }
        ledger.reply = { url, _ -> if ("mempool.space" in url) throw IOException("timeout") else throw HttpFailure(429) }
        try {
            client.broadcast(signed)
            fail("expected an unclear answer")
        } catch (failure: IOException) {
            assertFalse(failure is HttpFailure)
        }
        ledger.txs += mined(plan, signed, wallet, confirmed = false)
        assertEquals(signed.txid, client.broadcast(signed))
        ledger.reply = { _, _ -> throw HttpFailure(400) }
        assertEquals(signed.txid, client.broadcast(signed))
    }
}
