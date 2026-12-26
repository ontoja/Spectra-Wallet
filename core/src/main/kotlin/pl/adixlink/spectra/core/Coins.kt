package pl.adixlink.spectra.core

import java.io.IOException
import java.math.BigInteger

sealed interface CoinTarget {
    class Valid(val address: String, val script: ByteArray) : CoinTarget
    class Wrong(val complaint: String) : CoinTarget
}

interface CoinNetwork {
    val chain: Chain
    val symbol: String
    val dust: Long
    val site: String
    val rhythm: String
    val patience: String
    val change: ByteArray

    fun read(text: String): CoinTarget
    fun owns(address: String): Boolean
    fun holding(units: BigInteger): Holding
    fun explorer(txid: String): String
    suspend fun fees(): LitecoinFees
    suspend fun coins(): List<LitecoinCoin>
    suspend fun broadcast(signed: LitecoinSigned): String
    fun sign(plan: LitecoinPlan, key: ByteArray): LitecoinSigned?
}

class LitecoinNetwork(private val client: LitecoinClient, private val address: String, private val test: Boolean) : CoinNetwork {
    override val chain = Chain.Litecoin
    override val symbol = Holding.LTC
    override val dust = LitecoinTx.DUST
    override val site = LitecoinClient.site(test)
    override val rhythm = "A Litecoin block comes about every 2.5 minutes."
    override val patience = "a few minutes"
    override val change = (LitecoinAddress.read(address, test) as LitecoinTarget.Valid).script

    override fun read(text: String): CoinTarget {
        val found = LitecoinAddress.read(text, test)
        return when {
            found == LitecoinTarget.Bitcoin || BitcoinAddress.named(text) -> CoinTarget.Wrong("This is a Bitcoin address. Litecoin sent here would be lost.")
            found is LitecoinTarget.Valid -> CoinTarget.Valid(found.address, found.script)
            else -> CoinTarget.Wrong("This isn’t a Litecoin address.")
        }
    }

    override fun owns(address: String) = address == this.address
    override fun holding(units: BigInteger) = Holding.ltc(units)
    override fun explorer(txid: String) = client.explorer(txid)
    override suspend fun fees() = client.fees()
    override suspend fun coins() = client.coins(address)
    override suspend fun broadcast(signed: LitecoinSigned) = client.broadcast(signed)

    override fun sign(plan: LitecoinPlan, key: ByteArray): LitecoinSigned? {
        val public = Secp256k1.publicKey(key)
        val signed = LitecoinTx.sign(plan, key)
        return signed.takeIf { LitecoinAddress.of(public, test) == address && LitecoinTx.check(plan, it, public) }
    }
}

class BitcoinNetwork(private val client: BitcoinClient, val wallet: BitcoinWallet, private val fresh: () -> Boolean) : CoinNetwork {
    private val test = wallet.account.test

    override val chain = Chain.Bitcoin
    override val symbol = Holding.BTC
    override val dust = BitcoinTx.DUST
    override val site = BitcoinClient.SITE
    override val rhythm = "A Bitcoin block comes about every 10 minutes."
    override val patience = "10 to 60 minutes"
    override val change: ByteArray get() = wallet.account.script(wallet.returning(fresh()))

    override fun read(text: String): CoinTarget = when (val found = BitcoinAddress.read(text, test)) {
        is BitcoinTarget.Valid -> CoinTarget.Valid(found.address, found.script)
        BitcoinTarget.Litecoin -> CoinTarget.Wrong("This is a Litecoin address. Bitcoin sent here would be lost.")
        BitcoinTarget.OtherNetwork -> CoinTarget.Wrong(if (test) "This address is on the real Bitcoin network. This version sends only test BTC." else "This address is on a Bitcoin test network.")
        BitcoinTarget.Invalid -> CoinTarget.Wrong("This isn’t a Bitcoin address.")
    }

    override fun owns(address: String) = wallet.owns(address)
    override fun holding(units: BigInteger) = Holding.btc(units)
    override fun explorer(txid: String) = BitcoinClient.transaction(txid, test)
    override suspend fun fees() = client.fees()
    override suspend fun coins() = wallet.coins()
    override suspend fun broadcast(signed: LitecoinSigned) = client.broadcast(signed)

    override fun sign(plan: LitecoinPlan, key: ByteArray): LitecoinSigned? {
        val spots = try {
            plan.inputs.associateWith(wallet::spot)
        } catch (_: IOException) {
            return null
        }
        val account = wallet.account
        val signed = LitecoinTx.sign(plan) { BitcoinAccount.privateKey(key, spots.getValue(it)) }
        return signed.takeIf { LitecoinTx.check(plan, it, dust) { coin -> account.publicKey(spots.getValue(coin)) } }
    }
}
