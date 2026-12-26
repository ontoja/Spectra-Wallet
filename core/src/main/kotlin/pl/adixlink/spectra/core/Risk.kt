package pl.adixlink.spectra.core

import java.io.IOException

enum class RiskLevel { High, Some, None }

enum class Sign { Flagged, Holders, Pool, Age, Launches, Supply, Freeze, Seizure, Frozen, Hook, TransferFee }

class Finding(val sign: Sign, val severity: RiskLevel, val number: Double? = null)

class Risk(val findings: List<Finding>, private val verified: Boolean) {
    val level: RiskLevel
        get() {
            val severe = findings.any { it.severity == RiskLevel.High }
            val mild = findings.count { it.severity == RiskLevel.Some }
            return when {
                severe || (!verified && mild >= 3) -> RiskLevel.High
                mild > 0 -> RiskLevel.Some
                else -> RiskLevel.None
            }
        }
}

class MintRules(val supply: Boolean, val freeze: Boolean, val seizure: Boolean, val frozen: Boolean, val hook: Boolean, val feePercent: Double, val decimals: Int = 0)

class RiskReader(rpc: SolanaRpc) {
    private val simulator = Simulator(rpc)

    suspend fun rules(mint: String): MintRules? {
        val account = simulator.accounts(listOf(mint)).values.first() ?: return null
        if (account.program != Programs.TOKEN && account.program != Programs.TOKEN_2022) return null
        val data = account.data
        if (data.size < MINT_SIZE || (data.size > MINT_SIZE && data.size <= EXTENSIONS)) return null
        if (data.size > MINT_SIZE && data[EXTENSIONS - 1].toInt() != 1) return null
        val extensions = extensions(account)
        fun key(type: Int, at: Int) = extensions[type]?.let { start -> (0 until Address.LENGTH).any { data[start + at + it].toInt() != 0 } } ?: false
        val fee = extensions[TRANSFER_FEE]?.let { maxOf(short(data, it + 88), short(data, it + 106)) } ?: 0
        return MintRules(
            supply = account.int(0) == 1,
            freeze = account.int(46) == 1,
            seizure = key(PERMANENT_DELEGATE, 0),
            frozen = extensions[DEFAULT_STATE]?.let { data[it].toInt() == 2 } ?: false,
            hook = key(TRANSFER_HOOK, 32),
            feePercent = fee / 100.0,
            decimals = data[44].toInt(),
        )
    }

    private fun extensions(account: AccountState): Map<Int, Int> = buildMap {
        var at = EXTENSIONS
        while (at + 4 <= account.data.size) {
            val type = short(account.data, at)
            if (type == 0) break
            val length = short(account.data, at + 2)
            if (at + 4 + length > account.data.size) throw IOException("Unreadable answer")
            put(type, at + 4)
            at += 4 + length
        }
    }

    private fun short(data: ByteArray, at: Int) = (data[at].toInt() and 255) or ((data[at + 1].toInt() and 255) shl 8)

    companion object {
        private const val MINT_SIZE = 82
        private const val EXTENSIONS = 166
        private const val TRANSFER_FEE = 1
        private const val DEFAULT_STATE = 6
        private const val PERMANENT_DELEGATE = 12
        private const val TRANSFER_HOOK = 14
        private const val HOUR = 3_600_000.0

        fun judge(listing: Listing, rules: MintRules, now: Long): Risk {
            val verified = listing.coin.trusted
            val worst = if (verified) RiskLevel.Some else RiskLevel.High
            fun rank(high: Boolean, some: Boolean) = if (high) worst else if (some) RiskLevel.Some else RiskLevel.None
            val age = listing.created?.let { (now - it).coerceAtLeast(0) / HOUR }
            val pool = listing.coin.info?.liquidity ?: 0.0
            return Risk(
                buildList {
                    if (listing.flagged) add(Finding(Sign.Flagged, RiskLevel.High))
                    if (rules.seizure) add(Finding(Sign.Seizure, worst))
                    if (rules.frozen) add(Finding(Sign.Frozen, worst))
                    if (rules.hook) add(Finding(Sign.Hook, worst))
                    if (rules.feePercent > 0) add(Finding(Sign.TransferFee, rank(rules.feePercent >= 5, true), rules.feePercent))
                    add(Finding(Sign.Holders, rank((listing.topHolders ?: 0.0) > 50, listing.topHolders == null || listing.topHolders > 25), listing.topHolders))
                    add(Finding(Sign.Pool, rank(pool < 20_000, pool < 100_000), pool))
                    if ((listing.launches ?: 0) > 20) add(Finding(Sign.Launches, if (verified) RiskLevel.None else RiskLevel.High, listing.launches?.toDouble()))
                    add(Finding(Sign.Age, rank(age == null || age < 24, (age ?: 0.0) < 24 * 14), age))
                    add(Finding(Sign.Supply, rank(rules.supply, rules.supply)))
                    add(Finding(Sign.Freeze, rank(rules.freeze, rules.freeze)))
                }.sortedBy { it.severity },
                verified,
            )
        }
    }
}
