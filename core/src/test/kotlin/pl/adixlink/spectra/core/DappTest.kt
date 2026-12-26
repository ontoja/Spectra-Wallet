package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.Base64

class DappTest {
    private val key = ByteArray(32) { 3 }
    private val me = Base58.encode(SolanaKeys.publicKey(key))
    private val app = Base58.encode(SolanaKeys.publicKey(ByteArray(32) { 5 }))
    private val friend = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val table = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    private val blockhash = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

    private fun verifies(signature: ByteArray, message: ByteArray, signer: String) = Ed25519Signer().run {
        init(false, Ed25519PublicKeyParameters(Address.bytes(signer), 0))
        update(message, 0, message.size)
        verifySignature(signature)
    }

    private fun transfer(payer: String = me, vararg extra: Instruction) =
        Transaction.compile(payer, extra.toList() + Instructions.transfer(me, friend, 100_000_000)).message(blockhash)

    @Test
    fun readsALegacyTransactionAndSignsIt() {
        val message = transfer(me, Instructions.computeLimit(10_000), Instructions.computePrice(1_000_000))
        val unsigned = Transaction.unsigned(message)
        val envelope = Envelope.read(unsigned)!!
        assertEquals(listOf(me), envelope.signers)
        assertEquals(me, envelope.payer)
        assertTrue(envelope.writable(emptyMap()).containsAll(listOf(me, friend)))
        assertEquals(listOf("System"), ProgramNames.shown(envelope.programs))
        assertEquals(15_000L, envelope.fee)
        val signed = envelope.sign(me, key)
        assertEquals(unsigned.size, signed.size)
        assertArrayEquals(message, signed.copyOfRange(65, signed.size))
        assertTrue(verifies(signed.copyOfRange(1, 65), message, me))
        assertNotNull(Envelope.read(signed))
    }

    @Test
    fun keepsTheAppSignatureAndFillsOnlyOurs() {
        val message = transfer(app)
        val appSignature = ByteArray(64) { 7 }
        val transaction = byteArrayOf(2) + appSignature + ByteArray(64) + message
        val envelope = Envelope.read(transaction)!!
        assertEquals(listOf(app, me), envelope.signers)
        assertEquals(app, envelope.payer)
        assertEquals(10_000L, envelope.fee)
        val signed = envelope.sign(me, key)
        assertArrayEquals(appSignature, signed.copyOfRange(1, 65))
        assertTrue(verifies(signed.copyOfRange(65, 129), message, me))
        assertFalse(friend in envelope.signers)
        assertNull(Envelope.read(byteArrayOf(1) + ByteArray(64) + message))
    }

    @Test
    fun readsVersionedTransactionsWithLookupTables() {
        val compiled = Transaction.compile(me, listOf(Instructions.transfer(me, friend, 1)), mapOf(table to listOf(blockhash, friend)))
        val envelope = Envelope.read(Transaction.unsigned(compiled.message(blockhash)))!!
        assertEquals(table, envelope.lookups.single().table)
        assertEquals(listOf(1), envelope.lookups.single().writable)
        assertFalse(friend in envelope.keys)
        assertTrue(friend in envelope.writable(mapOf(table to listOf(blockhash, friend))))
        try {
            envelope.writable(emptyMap())
            fail()
        } catch (_: IOException) {
        }
    }

    @Test
    fun refusesBrokenOrHiddenPayloads() {
        val message = transfer()
        val unsigned = Transaction.unsigned(message)
        assertNull(Envelope.read(unsigned.copyOf(unsigned.size - 1)))
        assertNull(Envelope.read(unsigned + 0))
        assertNull(Envelope.read(byteArrayOf(0) + message))
        assertNull(Envelope.read(byteArrayOf(0x81.toByte()) + message))
        assertTrue(Envelope.hidden(message))
        assertTrue(Envelope.hidden(unsigned))
        val greedy = Transaction.message(me, listOf(Instruction(Programs.COMPUTE_BUDGET, emptyList(), byteArrayOf(2, -1, -1, -1, -1))), blockhash)
        assertTrue(Envelope.hidden(greedy))
        assertTrue(Envelope.hidden(byteArrayOf(0x81.toByte()) + message, me))
        assertTrue(Envelope.hidden(byteArrayOf(5, 7) + Base58.decode(me)!!, me))
        assertFalse(Envelope.hidden(byteArrayOf(-1) + "solana offchain".toByteArray() + Base58.decode(me)!!, me))
        val text = "Hello from the app.\nNonce: 42".toByteArray()
        assertFalse(Envelope.hidden(text, me))
        assertFalse(Envelope.hidden(text))
        assertEquals("Hello from the app.\nNonce: 42", Messages.text(text))
        assertNull(Messages.text(byteArrayOf(0, 1, 2, -1)))
        assertNull(Messages.text("pay\u202Eme".toByteArray()))
        val signIn = "jup.ag wants you to sign in with your Solana account:\n$me\n\nWelcome"
        assertEquals("jup.ag", Messages.signInDomain(signIn))
        assertEquals(me, Messages.signInAddress(signIn))
        assertNull(Messages.signInDomain("Welcome to jup.ag"))
        val signed = Messages.sign(text, key)
        assertArrayEquals(text, signed.copyOf(text.size))
        assertTrue(verifies(signed.copyOfRange(text.size, signed.size), text, me))
    }

    private fun account(program: String, lamports: Long) = """{"owner":"$program","lamports":$lamports,"data":["","base64"]}"""

    private fun network(after: String) = FakeHttp { method: String, _: JsonElement? ->
        when (method) {
            "getMultipleAccounts" -> """"result":{"value":[${account(Programs.SYSTEM, 1_000_000_000)},null]}"""
            "simulateTransaction" -> """"result":{"value":{"err":null,"unitsConsumed":300,"accounts":[$after,${account(Programs.SYSTEM, 100_000_000)}]}}"""
            else -> error(method)
        }
    }

    @Test
    fun checksWhatATransactionDoes() = runBlocking {
        val unsigned = Transaction.unsigned(transfer())
        val net = network(account(Programs.SYSTEM, 1_000_000_000 - 100_000_000 - 5_000))
        val check = Dapps(SolanaRpc("https://rpc", net)).check(me, listOf(unsigned)).single()
        assertNull(check.failure)
        assertTrue(check.payer)
        assertEquals(5_000L, check.fee)
        assertEquals(-100_000_000L, check.sol)
        assertTrue(check.tokens.isEmpty())
        assertFalse(check.blocked)
        assertEquals(listOf("getMultipleAccounts", "simulateTransaction"), net.calls)
        val sent = Base64.getDecoder().decode(Base64.getEncoder().encodeToString(unsigned))
        assertArrayEquals(unsigned, sent)
    }

    @Test
    fun blocksTransactionsThatTakeOverTheWallet() = runBlocking {
        val unsigned = Transaction.unsigned(transfer())
        val check = Dapps(SolanaRpc("https://rpc", network(account(friend, 899_995_000)))).check(me, listOf(unsigned)).single()
        assertTrue(Danger.WalletTakenOver in check.outcome.dangers)
        assertTrue(check.blocked)
    }

    private val holdingStake = "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn"

    private fun stake(lamports: Long, staker: String, withdrawer: String): String {
        val data = ByteArray(200)
        data[0] = 2
        Address.bytes(staker).copyInto(data, 12)
        Address.bytes(withdrawer).copyInto(data, 44)
        return """{"owner":"${Programs.STAKE}","lamports":$lamports,"data":["${Base64.getEncoder().encodeToString(data)}","base64"]}"""
    }

    private fun stakeCheck(after: String, sol: Long = 999_995_000): DappCheck = runBlocking {
        val move = Transaction.compile(me, listOf(Instruction(Programs.STAKE, listOf(AccountUse(holdingStake, writable = true), AccountUse(me, signer = true)), byteArrayOf(1, 0, 0, 0))))
        val order = Envelope.read(Transaction.unsigned(move.message(blockhash)))!!.writable(emptyMap())
        fun rows(wallet: String, held: String) = order.joinToString(",") { if (it == me) wallet else held }
        val net = FakeHttp { method, _ ->
            when (method) {
                "getMultipleAccounts" -> """"result":{"value":[${rows(account(Programs.SYSTEM, 1_000_000_000), stake(5_000_000_000, me, me))}]}"""
                else -> """"result":{"value":{"err":null,"unitsConsumed":300,"accounts":[${rows(account(Programs.SYSTEM, sol), after)}]}}"""
            }
        }
        Dapps(SolanaRpc("https://rpc", net)).check(me, listOf(Transaction.unsigned(move.message(blockhash)))).single()
    }

    @Test
    fun blocksTransactionsThatGiveAwayStakedSol() {
        val whole = stakeCheck(stake(5_000_000_000, app, app))
        assertTrue(whole.blocked)
        assertEquals(-5_000_000_000L, whole.staked)
        assertTrue(stakeCheck(stake(5_000_000_000, app, me)).blocked)
        assertTrue(stakeCheck(stake(5_000_000_000, me, app)).blocked)
    }

    @Test
    fun showsStakedSolThatLeaves() {
        val part = stakeCheck(stake(2_000_000_000, me, me))
        assertFalse(part.blocked)
        assertEquals(-3_000_000_000L, part.staked)
        assertEquals(0L, part.sol)
        val home = stakeCheck("null", sol = 5_999_995_000)
        assertFalse(home.blocked)
        assertEquals(-5_000_000_000L, home.staked)
        assertEquals(5_000_000_000L, home.sol)
        val still = stakeCheck(stake(5_000_000_000, me, me))
        assertEquals(0L, still.staked)
        assertFalse(still.blocked)
    }

    @Test
    fun noticesWhenATransactionGetsWorse() {
        val calm = stakeCheck(stake(5_000_000_000, me, me))
        assertFalse(calm.worsens(calm))
        assertFalse(calm.worsens(stakeCheck(stake(5_000_000_000, me, me), sol = 999_990_000)))
        assertTrue(calm.worsens(stakeCheck(stake(5_000_000_000, me, me), sol = 900_000_000)))
        assertTrue(calm.worsens(stakeCheck(stake(4_000_000_000, me, me))))
        assertTrue(calm.worsens(stakeCheck(stake(5_000_000_000, app, app))))
        assertFalse(stakeCheck(stake(5_000_000_000, me, me), sol = 900_000_000).worsens(calm))
    }

    @Test
    fun noticesApprovalsThatNeverExpire() {
        val advance = Instruction(Programs.SYSTEM, listOf(AccountUse(table, writable = true), AccountUse(me, signer = true)), byteArrayOf(4, 0, 0, 0))
        fun lasting(vararg parts: Instruction) = Envelope.read(Transaction.unsigned(Transaction.message(me, parts.toList(), blockhash)))!!.lasting
        assertTrue(lasting(advance, Instructions.transfer(me, friend, 1)))
        assertTrue(lasting(Instruction(advance.program, advance.accounts, byteArrayOf(4, 0, 0, 0, 0)), Instructions.transfer(me, friend, 1)))
        assertFalse(lasting(Instructions.transfer(me, friend, 1), advance))
        assertFalse(lasting(Instructions.transfer(me, friend, 1)))
    }
}
