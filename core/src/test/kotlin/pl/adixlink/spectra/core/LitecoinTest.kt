package pl.adixlink.spectra.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LitecoinTest {
    private val hardened = 0x80000000.toInt()
    private val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun refused(block: () -> Unit): LitecoinRefusal {
        try {
            block()
        } catch (refused: LitecoinRefused) {
            return refused.refusal
        }
        fail("expected a refusal")
        throw AssertionError()
    }

    @Test
    fun derivesTheBip84Vector() {
        val seed = Mnemonic.seed(words, "")
        val key = LitecoinKeys.derive(seed, intArrayOf(84 or hardened, hardened, hardened, 0, 0))
        val public = Secp256k1.publicKey(key)
        assertEquals("0330d54fd0dd420a6e5f8d3624f5f3482cae350f79d5f0753bf5beef9c2d91af3c", hex(public))
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", Bech32.segwit("bc", 0, Hashes.hash160(public)))
        val mine = LitecoinKeys.address(seed, test = false)
        assertTrue(mine.startsWith("ltc1q") && mine.length == 43)
        assertTrue(LitecoinKeys.address(seed, test = true).startsWith("tltc1q"))
        assertTrue(LitecoinAddress.read(mine, test = false) is LitecoinTarget.Valid)
    }

    @Test
    fun readsAddresses() {
        val (version, program) = Bech32.readSegwit("bc", "BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4")!!
        assertEquals(0, version)
        assertEquals("751e76e8199196d454941c45d1b3a323f1433bd6", hex(program))

        val hash = ByteArray(20) { (it * 7).toByte() }
        fun base58(version: Int): String {
            val body = byteArrayOf(version.toByte()) + hash
            return Base58.encode(body + Hashes.double(body).copyOf(4))
        }
        val legacy = base58(0x30)
        assertTrue(legacy.startsWith("L"))
        assertEquals("76a914" + hex(hash) + "88ac", hex((LitecoinAddress.read(legacy, false) as LitecoinTarget.Valid).script))
        assertEquals("a914" + hex(hash) + "87", hex((LitecoinAddress.read(base58(0x32), false) as LitecoinTarget.Valid).script))
        assertEquals(LitecoinTarget.Bitcoin, LitecoinAddress.read(base58(0x05), false))
        assertEquals(LitecoinTarget.Bitcoin, LitecoinAddress.read("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", false))
        assertEquals(LitecoinTarget.Invalid, LitecoinAddress.read(legacy.dropLast(1) + if (legacy.last() == 'a') 'b' else 'a', false))
        val segwit = Bech32.segwit("ltc", 0, hash)
        assertEquals("0014" + hex(hash), hex((LitecoinAddress.read("litecoin:$segwit?amount=1", false) as LitecoinTarget.Valid).script))
        assertEquals(LitecoinTarget.Invalid, LitecoinAddress.read(segwit, true))
        assertTrue(LitecoinAddress.read(Bech32.segwit("tltc", 0, hash), true) is LitecoinTarget.Valid)
        val taproot = Bech32.segwit("ltc", 1, ByteArray(32) { 1 })
        assertEquals("5120" + "01".repeat(32), hex((LitecoinAddress.read(taproot, false) as LitecoinTarget.Valid).script))
    }

    @Test
    fun matchesTheBip143Hash() {
        val points = listOf(hex("fff7f7881a8099afa6940d42d1e7f6362bec38171ea3edf433541db4e4ad969f00000000"), hex("ef51e1b804cc89d182d279655c3aa89e815b1b309fe287d9b2b55d57b90ec68a01000000"))
        val outputs = listOf(
            LitecoinOutput(hex("76a9148280b37df378db99f66f85c95a783a76ac7a6d5988ac"), 112_340_000),
            LitecoinOutput(hex("76a9143bde42dbee7e4dbe6a21b2d50ce2f0167faa815988ac"), 223_450_000),
        )
        val code = hex("1976a9141d0f172a0ecb48aee1be1f2687d2963ae33f71a188ac")
        val hash = LitecoinTx.sighash(1, points, listOf(0xffffffeeL, 0xffffffffL), outputs, 1, code, 600_000_000, 17)
        assertEquals("c37af31116d1b27caf68aae9e3ac82f1477929014d5b917657d0eb49478cb670", hex(hash))
        val key = hex("619c335025c7f4012e556c2a58b2506e30b8511b53ade95ea316fd8c3286feb9")
        assertEquals("1d0f172a0ecb48aee1be1f2687d2963ae33f71a1", hex(Hashes.hash160(Secp256k1.publicKey(key))))
        val signature = Secp256k1.sign(hash, key)
        assertTrue(Secp256k1.verify(hash, signature, Secp256k1.publicKey(key)))
        assertFalse(Secp256k1.verify(hash.reversedArray(), signature, Secp256k1.publicKey(key)))
        assertArrayEquals(signature, Secp256k1.sign(hash, key))
    }

    @Test
    fun plansSpends() {
        val to = ByteArray(22)
        val change = ByteArray(22) { 1 }
        val coins = listOf(LitecoinCoin("a".repeat(64), 0, 50_000, true), LitecoinCoin("b".repeat(64), 1, 100_000, true))

        val split = LitecoinTx.plan(coins, to, 60_000, 1, change, everything = false)
        assertEquals(1, split.inputs.size)
        assertEquals(141, split.fee)
        assertEquals(39_859, split.change)
        assertEquals(listOf(60_000L, 39_859L), split.outputs.map { it.value })

        val all = LitecoinTx.plan(coins, to, 0, 1, change, everything = true)
        assertEquals(178, all.fee)
        assertEquals(149_822, all.amount)
        assertEquals(1, all.outputs.size)

        val whole = LitecoinTx.plan(listOf(LitecoinCoin("c".repeat(64), 0, 65_000, true)), to, 60_000, 1, change, everything = false)
        assertEquals(1, whole.outputs.size)
        assertEquals(5_000, whole.fee)

        assertEquals(LitecoinRefusal.NotEnough, refused { LitecoinTx.plan(coins, to, 200_000, 1, change, false) })
        assertEquals(LitecoinRefusal.TooSmall, refused { LitecoinTx.plan(coins, to, 1_000, 1, change, false) })
        assertEquals(LitecoinRefusal.Pending, refused { LitecoinTx.plan(listOf(LitecoinCoin("d".repeat(64), 0, 90_000, false)), to, 60_000, 1, change, false) })
    }

    @Test
    fun signsAndChecksASpend() {
        val seed = Mnemonic.seed(words, "")
        val key = LitecoinKeys.privateKey(seed, test = false)
        val public = Secp256k1.publicKey(key)
        val mine = LitecoinAddress.script(public)
        val coins = listOf(LitecoinCoin("0123456789abcdef".repeat(4), 3, 400_000, true), LitecoinCoin("fedcba9876543210".repeat(4), 0, 300_000, true))
        val to = (LitecoinAddress.read(Bech32.segwit("ltc", 0, ByteArray(20) { 9 }), false) as LitecoinTarget.Valid).script
        val plan = LitecoinTx.plan(coins, to, 500_000, 2, mine, everything = false)
        val signed = LitecoinTx.sign(plan, key)
        assertTrue(LitecoinTx.check(plan, signed, public))
        assertTrue(signed.vsize * plan.rate <= plan.fee)
        assertEquals("0200000000010", signed.hex.take(13))
        val other = Secp256k1.publicKey(LitecoinKeys.privateKey(seed, test = true))
        assertFalse(LitecoinTx.check(plan, signed, other))
        val bent = LitecoinPlan(plan.inputs, listOf(LitecoinOutput(to, 500_001), plan.outputs[1]), plan.amount, plan.fee, plan.change, plan.rate)
        assertFalse(LitecoinTx.check(bent, signed, public))
    }
}
