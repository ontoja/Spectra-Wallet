package pl.adixlink.spectra.core

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AccountUse(val address: String, val signer: Boolean = false, val writable: Boolean = false)

class Instruction(val program: String, val accounts: List<AccountUse>, val data: ByteArray) {
    fun noting(address: String?) = if (address == null) this else Instruction(program, accounts + AccountUse(address), data)
}

object Instructions {
    fun computeLimit(units: Int) = Instruction(Programs.COMPUTE_BUDGET, emptyList(), data(5) { put(2).putInt(units) })

    fun computePrice(microLamports: Long) = Instruction(Programs.COMPUTE_BUDGET, emptyList(), data(9) { put(3).putLong(microLamports) })

    fun transfer(from: String, to: String, lamports: Long) = Instruction(
        Programs.SYSTEM,
        listOf(AccountUse(from, signer = true, writable = true), AccountUse(to, writable = true)),
        data(12) { putInt(2).putLong(lamports) },
    )

    fun tip(from: String, to: String, lamports: Long, guard: String) = transfer(from, to, lamports).noting(guard)

    fun createTokenAccount(payer: String, account: String, owner: String, mint: String, tokenProgram: String) = Instruction(
        Programs.ASSOCIATED_TOKEN,
        listOf(
            AccountUse(payer, signer = true, writable = true),
            AccountUse(account, writable = true),
            AccountUse(owner),
            AccountUse(mint),
            AccountUse(Programs.SYSTEM),
            AccountUse(tokenProgram),
        ),
        byteArrayOf(1),
    )

    fun transferToken(source: String, mint: String, target: String, owner: String, amount: Long, decimals: Int, tokenProgram: String) = Instruction(
        tokenProgram,
        listOf(AccountUse(source, writable = true), AccountUse(mint), AccountUse(target, writable = true), AccountUse(owner, signer = true)),
        data(10) { put(12).putLong(amount).put(decimals.toByte()) },
    )

    fun createWithSeed(payer: String, account: String, seed: String, lamports: Long, space: Long, program: String): Instruction {
        val name = seed.toByteArray()
        return Instruction(
            Programs.SYSTEM,
            listOf(AccountUse(payer, signer = true, writable = true), AccountUse(account, writable = true)),
            data(92 + name.size) { putInt(3).put(Address.bytes(payer)).putLong(name.size.toLong()).put(name).putLong(lamports).putLong(space).put(Address.bytes(program)) },
        )
    }

    fun initializeStake(account: String, owner: String) = Instruction(
        Programs.STAKE,
        listOf(AccountUse(account, writable = true), AccountUse(Sysvars.RENT)),
        data(116) { putInt(0).put(Address.bytes(owner)).put(Address.bytes(owner)) },
    )

    fun delegateStake(account: String, vote: String, owner: String) = Instruction(
        Programs.STAKE,
        listOf(AccountUse(account, writable = true), AccountUse(vote), AccountUse(Sysvars.CLOCK), AccountUse(Sysvars.STAKE_HISTORY), AccountUse(Sysvars.STAKE_CONFIG), AccountUse(owner, signer = true)),
        data(4) { putInt(2) },
    )

    fun deactivateStake(account: String, owner: String) = Instruction(
        Programs.STAKE,
        listOf(AccountUse(account, writable = true), AccountUse(Sysvars.CLOCK), AccountUse(owner, signer = true)),
        data(4) { putInt(5) },
    )

    fun withdrawStake(account: String, owner: String, lamports: Long) = Instruction(
        Programs.STAKE,
        listOf(AccountUse(account, writable = true), AccountUse(owner, writable = true), AccountUse(Sysvars.CLOCK), AccountUse(Sysvars.STAKE_HISTORY), AccountUse(owner, signer = true)),
        data(12) { putInt(4).putLong(lamports) },
    )

    fun depositSol(pool: Pool, owner: String, target: String, lamports: Long, minimum: Long) = Instruction(
        Programs.STAKE_POOL,
        listOf(
            AccountUse(pool.address, writable = true),
            AccountUse(pool.authority),
            AccountUse(pool.reserve, writable = true),
            AccountUse(owner, signer = true, writable = true),
            AccountUse(target, writable = true),
            AccountUse(pool.feeAccount, writable = true),
            AccountUse(target, writable = true),
            AccountUse(pool.mint, writable = true),
            AccountUse(Programs.SYSTEM),
            AccountUse(Programs.TOKEN),
        ),
        data(17) { put(25).putLong(lamports).putLong(minimum) },
    )

    private fun data(size: Int, fill: ByteBuffer.() -> Unit) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
}

class Compiled(val accounts: Int, val writable: List<String>, private val head: ByteArray, private val tail: ByteArray) {
    val size: Int get() = 1 + 64 + head.size + Address.LENGTH + tail.size

    fun message(blockhash: String): ByteArray = head + Address.bytes(blockhash) + tail
}

object Transaction {
    const val MAX_SIZE = 1232
    const val MAX_ACCOUNTS = 64
    private const val SIGNATURE = 64
    private const val VERSION_0 = 0x80
    private const val MAX_PLACE = 256

    private class Lookup(val table: String, val writable: List<AccountUse>, val readable: List<AccountUse>, val places: Map<String, Int>)

    fun message(payer: String, instructions: List<Instruction>, blockhash: String): ByteArray = compile(payer, instructions).message(blockhash)

    fun compile(payer: String, instructions: List<Instruction>, tables: Map<String, List<String>> = emptyMap()): Compiled {
        val uses = LinkedHashMap<String, AccountUse>()
        fun add(use: AccountUse) {
            val known = uses[use.address]
            uses[use.address] = AccountUse(use.address, use.signer || known?.signer == true, use.writable || known?.writable == true)
        }
        add(AccountUse(payer, signer = true, writable = true))
        instructions.forEach { instruction ->
            instruction.accounts.forEach(::add)
            add(AccountUse(instruction.program))
        }
        val programs = instructions.map { it.program }.toSet()
        val sorted = uses.values.sortedWith(
            compareBy<AccountUse> { it.address != payer }
                .thenBy { !it.signer }
                .thenBy { !it.writable }
                .thenComparing({ it.address }, { a, b -> compareKeys(Address.bytes(a), Address.bytes(b)) }),
        )
        val looked = mutableSetOf<String>()
        val lookups = tables.mapNotNull { (table, addresses) ->
            val places = addresses.withIndex().reversed().associate { (place, address) -> address to place }
            val found = sorted.filter { !it.signer && it.address !in programs && it.address !in looked && (places[it.address] ?: MAX_PLACE) < MAX_PLACE }
            looked += found.map { it.address }
            if (found.isEmpty()) null else Lookup(table, found.filter { it.writable }, found.filter { !it.writable }, places)
        }
        val fixed = sorted.filter { it.address !in looked }
        val all = fixed + lookups.flatMap { it.writable } + lookups.flatMap { it.readable }
        val index = all.withIndex().associate { (position, use) -> use.address to position }
        val head = bytes {
            if (tables.isNotEmpty()) write(VERSION_0)
            write(fixed.count { it.signer })
            write(fixed.count { it.signer && !it.writable })
            write(fixed.count { !it.signer && !it.writable })
            writeLength(fixed.size)
            fixed.forEach { write(Address.bytes(it.address)) }
        }
        val tail = bytes {
            writeLength(instructions.size)
            instructions.forEach { instruction ->
                write(index.getValue(instruction.program))
                writeLength(instruction.accounts.size)
                instruction.accounts.forEach { write(index.getValue(it.address)) }
                writeLength(instruction.data.size)
                write(instruction.data)
            }
            if (tables.isNotEmpty()) {
                writeLength(lookups.size)
                lookups.forEach { lookup ->
                    write(Address.bytes(lookup.table))
                    listOf(lookup.writable, lookup.readable).forEach { part ->
                        writeLength(part.size)
                        part.forEach { write(lookup.places.getValue(it.address)) }
                    }
                }
            }
        }
        return Compiled(all.size, all.filter { it.writable }.map { it.address }, head, tail)
    }

    fun unsigned(message: ByteArray): ByteArray = byteArrayOf(1) + ByteArray(SIGNATURE) + message

    fun signed(message: ByteArray, privateKey: ByteArray): ByteArray = byteArrayOf(1) + sign(message, privateKey) + message

    fun sign(message: ByteArray, privateKey: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, Ed25519PrivateKeyParameters(privateKey, 0))
        update(message, 0, message.size)
        generateSignature()
    }

    fun signature(transaction: ByteArray): String = Base58.encode(transaction.copyOfRange(1, 1 + SIGNATURE))

    private fun compareKeys(a: ByteArray, b: ByteArray): Int {
        for (i in a.indices) if (a[i] != b[i]) return (a[i].toInt() and 255) - (b[i].toInt() and 255)
        return 0
    }

    private fun bytes(fill: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(fill).toByteArray()

    private fun ByteArrayOutputStream.writeLength(length: Int) {
        var rest = length
        while (rest >= 0x80) {
            write(rest and 0x7f or 0x80)
            rest = rest shr 7
        }
        write(rest)
    }
}
