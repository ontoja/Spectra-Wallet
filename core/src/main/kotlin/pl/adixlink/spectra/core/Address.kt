package pl.adixlink.spectra.core

import org.bouncycastle.math.ec.rfc8032.Ed25519
import java.security.MessageDigest

object Programs {
    const val SYSTEM = "11111111111111111111111111111111"
    const val TOKEN = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022 = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    const val ASSOCIATED_TOKEN = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"
    const val LOOKUP_TABLE = "AddressLookupTab1e1111111111111111111111111"
    const val JUPITER = "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4"
    const val STAKE = "Stake11111111111111111111111111111111111111"
    const val STAKE_POOL = "SPoo1Ku8WFXoNDMHPsrGSTSG1Y47rzgn41SLUNakuHy"
    const val CONFIG = "Config1111111111111111111111111111111111111"
}

object Sysvars {
    const val RENT = "SysvarRent111111111111111111111111111111111"
    const val CLOCK = "SysvarC1ock11111111111111111111111111111111"
    const val STAKE_HISTORY = "SysvarStakeHistory1111111111111111111111111"
    const val STAKE_CONFIG = "StakeConfig11111111111111111111111111111111"
}

object Address {
    const val LENGTH = 32

    fun bytes(address: String): ByteArray = requireNotNull(Base58.decode(address)?.takeIf { it.size == LENGTH })

    fun read(text: String): String? {
        val address = text.trim().removePrefix("solana:").substringBefore('?')
        return address.takeIf { Base58.decode(it)?.size == LENGTH }
    }

    fun hasPrivateKey(address: String): Boolean = onCurve(bytes(address))

    fun short(address: String): String = "${address.take(if (address.startsWith("0x")) 6 else 4)}…${address.takeLast(4)}"

    fun tokenAccount(owner: String, mint: String, tokenProgram: String): String = derived(Programs.ASSOCIATED_TOKEN, bytes(owner), bytes(tokenProgram), bytes(mint))

    fun derived(program: String, vararg seeds: ByteArray): String {
        val owner = bytes(program)
        for (bump in 255 downTo 0) {
            val digest = MessageDigest.getInstance("SHA-256").run {
                seeds.forEach { update(it) }
                update(bump.toByte())
                update(owner)
                digest("ProgramDerivedAddress".toByteArray())
            }
            if (!onCurve(digest)) return Base58.encode(digest)
        }
        error("No derived address")
    }

    fun seeded(base: String, seed: String, program: String): String = Base58.encode(
        MessageDigest.getInstance("SHA-256").run {
            update(bytes(base))
            update(seed.toByteArray())
            digest(bytes(program))
        },
    )

    private fun onCurve(key: ByteArray) = Ed25519.validatePublicKeyPartial(key, 0)
}
