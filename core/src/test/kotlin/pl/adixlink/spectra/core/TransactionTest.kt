package pl.adixlink.spectra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class TransactionTest {
    private val rows = checkNotNull(javaClass.getResource("/transaction-vectors.tsv")).readText().lines().filter { it.isNotEmpty() }.map { it.split('\t') }

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun signsTheSameBytesAsTheSolanaSdk() {
        val cases = rows.filter { it[0] == "tx" }
        assertEquals(10, cases.size)
        cases.forEach { row ->
            val key = hex(row[2])
            val me = Base58.encode(SolanaKeys.publicKey(key))
            val (to, mint, program) = row.slice(3..5)
            val amount = row[9].toLong()
            val reference = row.getOrNull(14)
            val instructions = buildList {
                add(Instructions.computeLimit(row[11].toInt()))
                add(Instructions.computePrice(row[12].toLong()))
                if (mint.isEmpty()) add(Instructions.transfer(me, to, amount).noting(reference)) else {
                    val target = Address.tokenAccount(to, mint, program)
                    if (row[8] == "1") add(Instructions.createTokenAccount(me, target, to, mint, program))
                    var rest = amount
                    row[7].split(',').map { it.split(':') }.forEach { (account, held) ->
                        val part = minOf(rest, held.toLong())
                        if (part > 0) add(Instructions.transferToken(account, mint, target, me, part, row[6].toInt(), program).noting(reference))
                        rest -= part
                    }
                }
            }
            val signed = Transaction.signed(Transaction.message(me, instructions, row[10]), key)
            assertEquals(row[1], row[13], Base64.getEncoder().encodeToString(signed))
        }
    }

    @Test
    fun compilesLookupTablesLikeTheSolanaSdk() {
        val cases = rows.filter { it[0] == "v0" }
        assertEquals(12, cases.size)
        cases.forEach { row ->
            val instructions = row[2].split(';').map { part ->
                val (program, accounts, data) = part.split('|')
                Instruction(program, accounts.split(',').filter { it.isNotEmpty() }.map { AccountUse(it.substringBefore(':'), it.endsWith("10") || it.endsWith("11"), it.endsWith("1")) }, hex(data))
            }
            val tables = row[3].split(';').associate { it.substringBefore('|') to it.substringAfter('|').split(',').filter { key -> key.isNotEmpty() } }
            val compiled = Transaction.compile(row[1], instructions, tables)
            val message = compiled.message(row[4])
            assertEquals(row[5], Base64.getEncoder().encodeToString(message))
            assertEquals(message.size + 65, compiled.size)
        }
    }

    @Test
    fun knowsWhichAddressesHaveKeysAndTokenAccounts() {
        rows.filter { it[0] == "curve" }.forEach { assertEquals(it[2] == "1", Address.hasPrivateKey(it[1])) }
        rows.filter { it[0] == "ata" }.forEach { assertEquals(it[4], Address.tokenAccount(it[1], it[2], it[3])) }
    }

    @Test
    fun readsPastedAddresses() {
        val address = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
        assertEquals(address, Address.read(" $address\n"))
        assertEquals(address, Address.read("solana:$address?amount=1"))
        assertEquals(Programs.SYSTEM, Address.read(Programs.SYSTEM))
        listOf("", address.dropLast(4), address + "1", address.replace('H', '0'), "0x52908400098527886E0F7030069857D2E4169EE7").forEach { assertNull(it, Address.read(it)) }
    }
}
