package pl.adixlink.spectra

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Change
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.EntryKind
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.StakeState
import java.math.BigInteger

internal class DeskData(private val feed: Feed, private val stakes: StakeFlow?, private val lido: EtherStakeFlow?, private val nick: (String?) -> String?, private val test: Boolean) {
    fun wallet(address: (Chain) -> String?, slippage: Int?, cash: Boolean): JsonObject? {
        val coins = feed.assets ?: return null
        return buildJsonObject {
            feed.total?.let { put("total", it) }
            putJsonObject("accounts") { Chain.entries.forEach { chain -> address(chain)?.let { put(chain.name.lowercase(), it) } } }
            putJsonArray("coins") { coins.filter { it.mint == null || it.amount.signum() > 0 }.take(MOST_COINS).forEach { coin -> addJsonObject { coin(coin) } } }
            slippage?.let { put("slippage", it) }
            if (cash) cash()
            staking()
        }
    }

    private fun JsonObjectBuilder.coin(coin: Holding) {
        put("id", coin.id)
        put("chain", coin.chain.name.lowercase())
        put("symbol", coin.symbol)
        put("name", coin.name)
        put("amount", coin.amount.toString())
        put("decimals", coin.decimals)
        put("trusted", coin.trusted)
        coin.price?.let { put("price", it) }
        coin.info?.change?.let { put("change", it) }
        coin.value?.let { put("value", it) }
        coin.info?.icon?.takeIf { coin.trusted }?.let { put("icon", it) }
        if (coin.solana) put("free", coin.spendable(feed.address).toString())
    }

    private fun JsonObjectBuilder.cash() = putJsonObject("cash") {
        put("total", (feed.cash ?: BigInteger.ZERO).toString())
        put("idle", feed.idle.toString())
        put("earning", feed.earning.toString())
        put("dollars", feed.dollars.id)
        put("lent", Dollars.LENT)
        feed.rate?.let { put("yearly", it.yearly) }
        feed.earned?.let { put("earned", it.toString()) }
    }

    private fun JsonObjectBuilder.staking() = putJsonObject("staking") {
        if (stakes != null) putJsonObject("solana") {
            put("free", stakes.available.toString())
            put("liquid", stakes.liquid)
            stakes.yearly(StakeKind.Liquid)?.let { put("liquidYearly", it) }
            stakes.yearly(StakeKind.Native)?.let { put("nativeYearly", it) }
            stakes.minimum?.let { put("least", it.toString()) }
            putJsonArray("stakes") {
                stakes.positions.orEmpty().take(MOST_STAKES).forEach { account ->
                    addJsonObject {
                        put("id", account.address)
                        put("amount", account.lamports.toString())
                        put("state", account.state.name.lowercase())
                        account.vote?.let { stakes.validators?.all?.get(it)?.name }?.let { put("name", it) }
                        put("action", if (account.state == StakeState.Inactive || account.state == StakeState.Idle) "withdraw" else if (account.state == StakeState.Deactivating) "wait" else "unstake")
                    }
                }
            }
        }
        if (lido != null) putJsonObject("ethereum") {
            put("free", lido.available(leaving = false).toString())
            put("held", (lido.liquid ?: BigInteger.ZERO).toString())
            lido.yearly?.let { put("yearly", it) }
            put("token", EthereumAsset.Steth.contract(test))
            putJsonArray("stakes") {
                lido.requests.orEmpty().take(MOST_STAKES).forEach { request ->
                    addJsonObject {
                        put("id", request.id.toString())
                        put("amount", request.amount.toString())
                        put("action", if (request.ready) "withdraw" else "wait")
                    }
                }
            }
        }
    }

    private class Line(val time: Long?, val body: JsonObject)

    fun activity(): JsonArray? {
        if (feed.entries == null && feed.bitcoinEntries == null && feed.litecoinEntries == null && feed.ethereumEntries == null) return null
        val solana = feed.entries.orEmpty().take(MOST_LINES).map { entry ->
            line(entry.signature, Chain.Solana, entry.time, entry.kind, entry.outgoing?.let { moved(it, entry.time) }, entry.incoming?.let { moved(it, entry.time) }, entry.other)
        }
        val ethereum = feed.ethereumEntries.orEmpty().take(MOST_LINES).map { entry -> line(entry.hash, Chain.Ethereum, entry.time, entry.kind, entry.out?.let(::moved), entry.into?.let(::moved), entry.other) }
        val bitcoin = feed.bitcoinEntries.orEmpty().take(MOST_LINES).map { plain(it.txid, Chain.Bitcoin, it.time, it.change, it.other) }
        val litecoin = feed.litecoinEntries.orEmpty().take(MOST_LINES).map { plain(it.txid, Chain.Litecoin, it.time, it.change, it.other) }
        val all = (solana + ethereum + bitcoin + litecoin).sortedByDescending { it.time ?: Long.MAX_VALUE }.take(MOST_LINES)
        return buildJsonArray { all.forEach { add(it.body) } }
    }

    private fun plain(id: String, chain: Chain, time: Long?, change: Long, other: String?): Line {
        val coin = if (chain == Chain.Bitcoin) Holding.btc(BigInteger.ZERO) else Holding.ltc(BigInteger.ZERO)
        val part = part(coin, BigInteger.valueOf(change), coin.decimals)
        return line(id, chain, time, if (change < 0) EntryKind.Sent else EntryKind.Received, part.takeIf { change < 0 }, part.takeIf { change >= 0 }, other)
    }

    private fun line(id: String, chain: Chain, time: Long?, kind: EntryKind, out: JsonObject?, into: JsonObject?, other: String?) = Line(
        time,
        buildJsonObject {
            put("id", id)
            put("chain", chain.name.lowercase())
            put("kind", kind.name.lowercase())
            time?.let { put("time", it) }
            out?.let { put("out", it) }
            into?.let { put("into", it) }
            other?.let { put("other", it) }
            nick(other)?.let { put("nick", it) }
        },
    )

    private fun moved(change: Change, time: Long?): JsonObject = part(feed.described(change.mint), change.amount, change.decimals, if (feed.isCash(change.mint)) feed.inDollars(change.mint, change.amount.abs(), time) else null)

    private fun moved(part: Pair<EthereumAsset, BigInteger>): JsonObject = part(Holding.eth(part.first, BigInteger.ZERO, test), part.second, part.first.decimals)

    private fun part(coin: Holding, amount: BigInteger, decimals: Int, dollars: BigInteger? = null): JsonObject = buildJsonObject {
        put("id", coin.id)
        put("symbol", coin.symbol)
        put("name", coin.name)
        put("trusted", coin.trusted)
        put("amount", amount.abs().toString())
        put("decimals", decimals)
        coin.info?.icon?.takeIf { coin.trusted }?.let { put("icon", it) }
        dollars?.let { put("dollars", it.toString()) }
    }

    private companion object {
        const val MOST_COINS = 100
        const val MOST_STAKES = 20
        const val MOST_LINES = 80
    }
}
