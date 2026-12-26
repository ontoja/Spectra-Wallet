package pl.adixlink.spectra.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.math.BigInteger
import java.security.SecureRandom

enum class EthereumMove { Send, Stake, Unstake, Withdraw }

sealed interface EthereumRefusal {
    data object OwnAddress : EthereumRefusal
    data object NobodyHasTheKey : EthereumRefusal
    class CoinContract(val name: String) : EthereumRefusal
    data object NotEnough : EthereumRefusal
    class NeedsEth(val missing: BigInteger) : EthereumRefusal
    data object FeeTooHigh : EthereumRefusal
    data object Waiting : EthereumRefusal
    class TooMuch(val most: BigInteger) : EthereumRefusal
    data object TooSmall : EthereumRefusal
    data object Closed : EthereumRefusal
    data object Unexpected : EthereumRefusal
    class Rejected(val reason: String) : EthereumRefusal
}

class EthereumRefused(val refusal: EthereumRefusal) : Exception(refusal.toString())

class EthereumFees(val base: BigInteger, val slow: BigInteger, val normal: BigInteger, val fast: BigInteger) {
    fun most(tip: BigInteger): BigInteger = base * BigInteger.TWO + tip
}

class WithdrawalPermit(val amount: BigInteger, val nonce: BigInteger)

class EthereumPlan(
    val move: EthereumMove,
    val from: String,
    val tx: EthereumTx,
    val asset: EthereumAsset,
    val amount: BigInteger,
    val arrives: BigInteger,
    val fee: BigInteger,
    val left: BigInteger,
    val recipient: String? = null,
    val contract: Boolean = false,
    val request: BigInteger? = null,
    val permit: WithdrawalPermit? = null,
    val used: Long = 0,
) {
    val feeAtMost: BigInteger get() = tx.limit
}

sealed interface EthereumOutcome {
    data object Confirmed : EthereumOutcome
    data object Waiting : EthereumOutcome
    class Failed(val reason: String, val feePaid: Boolean) : EthereumOutcome
}

class WithdrawalRequest(val id: BigInteger, val amount: BigInteger, val asked: Long, val ready: Boolean)

class EthereumEffects(val worked: Boolean, val error: String?, val gas: Long, private val from: String, private val logs: List<Log>) {
    class Log(val address: String, val topics: List<String>, val data: ByteArray)

    class Moved(val contract: String, val from: String, val to: String, val amount: BigInteger)

    private val transfers = logs.filter { it.topics.size == 3 && it.topics[0] == TRANSFER && it.data.size == 32 }.map { Moved(it.address, address(it.topics[1]), address(it.topics[2]), BigInteger(1, it.data)) }

    val changes: Map<String, BigInteger> = transfers.flatMap { listOf(Triple(it.contract, it.to, it.amount), Triple(it.contract, it.from, it.amount.negate())) }
        .filter { it.second == from }.groupBy({ it.first }, { it.third }).mapValues { (_, list) -> list.sumOf { it } }.filterValues { it.signum() != 0 }

    val arrived: List<BigInteger> = pieces { it.topics[2] }
    val gone: List<BigInteger> = pieces { it.topics[1] }
    val leaving: Int = gone.size + bundles(2)
    val arriving: Int = arrived.size + bundles(3)

    val allowances: Boolean = logs.filter { it.topics.size == 3 && it.topics[0] == APPROVAL && address(it.topics[1]) == from }.groupBy { it.address to it.topics[2] }.values.any { list -> list.last().data.any { it != 0.toByte() } } ||
        logs.any { it.topics.size == 3 && it.topics[0] == APPROVAL_FOR_ALL && address(it.topics[1]) == from } || logs.any { it.topics.size == 4 && it.topics[0] == APPROVAL && address(it.topics[1]) == from && address(it.topics[2]) != EthereumAddress.ZERO } || logs.any { vaulted(it) != null }

    val allowed: List<Allowance> = logs.mapNotNull { log ->
        when {
            vaulted(log) != null -> vaulted(log)
            log.topics.firstOrNull() == APPROVAL && log.topics.size == 3 && log.data.size == 32 && address(log.topics[1]) == from -> Allowance(log.address, address(log.topics[2]), BigInteger(1, log.data), piece = false)
            log.topics.firstOrNull() == APPROVAL && log.topics.size == 4 && address(log.topics[1]) == from -> Allowance(log.address, address(log.topics[2]), BigInteger(log.topics[3].drop(2), 16), piece = true).takeIf { it.spender != EthereumAddress.ZERO }
            log.topics.firstOrNull() == APPROVAL_FOR_ALL && log.topics.size == 3 && address(log.topics[1]) == from -> Allowance(log.address, address(log.topics[2]), if (log.data.any { it != 0.toByte() }) null else BigInteger.ZERO, piece = false)
            else -> null
        }
    }.groupBy { Triple(it.contract, it.spender, it.piece) }.values.map { it.last() }.filter { it.piece || it.amount == null || it.amount.signum() > 0 }

    fun moved(contract: String, to: String, amount: BigInteger): Boolean = transfers.any { it.contract == contract && it.from == from && it.to == to.lowercase() && it.amount == amount }

    fun nothingElse(vararg contracts: String): Boolean = !allowances && changes.keys.all { it in contracts }

    private fun vaulted(log: Log): Allowance? =
        if (log.topics.size == 4 && log.topics[0] in VAULTED && log.data.size >= 32 && address(log.topics[1]) == from) Allowance(address(log.topics[2]), address(log.topics[3]), BigInteger(1, log.data.copyOf(32)), piece = false) else null

    private fun bundles(side: Int): Int = logs.filter { it.topics.size == 4 && address(it.topics[side]) == from && it.topics[2] != it.topics[3] }.sumOf {
        when (it.topics[0]) {
            BUNDLE -> 1
            BUNDLES -> (it.data.size / 32 - 4).coerceAtLeast(2) / 2
            else -> 0
        }.toInt()
    }

    private fun pieces(side: (Log) -> String) = logs.filter { it.topics.size == 4 && it.topics[0] == TRANSFER && address(side(it)) == from }.map { BigInteger(it.topics[3].drop(2), 16) }

    companion object {
        const val ETH = "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
        val TRANSFER = "0x" + Hex.of(Keccak.hash("Transfer(address,address,uint256)"))
        val BUNDLE = "0x" + Hex.of(Keccak.hash("TransferSingle(address,address,address,uint256,uint256)"))
        val BUNDLES = "0x" + Hex.of(Keccak.hash("TransferBatch(address,address,address,uint256[],uint256[])"))
        val APPROVAL = "0x" + Hex.of(Keccak.hash("Approval(address,address,uint256)"))
        val APPROVAL_FOR_ALL = "0x" + Hex.of(Keccak.hash("ApprovalForAll(address,address,bool)"))

        val VAULT_APPROVAL = "0x" + Hex.of(Keccak.hash("Approval(address,address,address,uint160,uint48)"))
        val VAULT_PERMIT = "0x" + Hex.of(Keccak.hash("Permit(address,address,address,uint160,uint48,uint48)"))
        private val VAULTED = setOf(VAULT_APPROVAL, VAULT_PERMIT)

        private fun address(topic: String) = "0x" + topic.takeLast(40)
    }
}

class Allowance(val contract: String, val spender: String, val amount: BigInteger?, val piece: Boolean) {
    val unlimited: Boolean get() = !piece && (amount == null || amount.bitLength() >= 150)
}

class SiteCoin(val contract: String, val symbol: String, val decimals: Int, val known: EthereumAsset?)

class SiteCall(val from: String, val tx: EthereumTx, val effects: EthereumEffects, val fee: BigInteger, val coins: Map<String, SiteCoin>, val contract: Boolean, val eth: BigInteger, val people: Set<String>) {
    val silent: Boolean get() = contract && tx.data.isNotEmpty() && effects.changes.isEmpty() && effects.allowed.isEmpty() && effects.leaving + effects.arriving == 0
    val lent: Boolean get() = tx.value.signum() > 0 && (effects.changes[EthereumEffects.ETH] ?: BigInteger.ZERO).signum() >= 0
    val out: Map<String, BigInteger> get() = effects.changes.filterValues { it.signum() < 0 }.mapValues { it.value.negate() }

    fun worseThan(now: EthereumEffects): Boolean {
        val spent = now.changes.filterValues { it.signum() < 0 }.mapValues { it.value.negate() }
        val more = spent.any { (coin, amount) -> amount > (out[coin] ?: BigInteger.ZERO).let { it + it / BigInteger.valueOf(50) } }
        val less = effects.changes.any { (coin, amount) -> amount.signum() > 0 && (now.changes[coin] ?: BigInteger.ZERO) < amount - amount / BigInteger.TEN }
        val shown = effects.allowed.map { listOf(it.contract, it.spender, it.amount, it.piece) }
        return more || less || now.allowed.any { listOf(it.contract, it.spender, it.amount, it.piece) !in shown } || now.gone.any { it !in effects.gone } || now.leaving > effects.leaving || now.arriving < effects.arriving
    }
}

class EthereumCall(val to: String, val value: BigInteger, val data: ByteArray)

class EthereumBlock(val base: BigInteger, val tip: BigInteger, val most: BigInteger, val gas: Long)

class EthereumRpc(urls: List<String>, http: Http) {
    private val servers = urls.map { SolanaRpc(it, http) }

    suspend fun call(method: String, vararg params: JsonElement): JsonElement {
        var trouble: IOException? = null
        for (server in servers) {
            try {
                return server.call(method, *params)
            } catch (failure: RpcFailure) {
                if (failure.code == REVERTED || "revert" in failure.message.orEmpty() || method == "eth_sendRawTransaction") throw trouble?.takeIf { method == "eth_sendRawTransaction" && it !is RpcFailure } ?: failure
                trouble = failure
            } catch (failure: IOException) {
                trouble = failure
            }
        }
        throw trouble ?: IOException("No server")
    }

    suspend fun number(method: String, vararg params: JsonElement): BigInteger = Hex.number(call(method, *params).text) ?: throw IOException("Unreadable answer")

    suspend fun read(to: String, data: ByteArray): ByteArray =
        Hex.read(call("eth_call", buildJsonObject { put("to", to); put("data", "0x" + Hex.of(data)) }, LATEST).text)?.takeIf { it.isNotEmpty() } ?: throw IOException("Unreadable answer")

    suspend fun simulate(from: String, calls: List<EthereumCall>, block: EthereumBlock? = null): List<EthereumEffects> {
        val body = buildJsonObject {
            put("traceTransfers", true)
            put("blockStateCalls", buildJsonArray {
                add(buildJsonObject {
                    if (block != null) put("blockOverrides", buildJsonObject {
                        put("baseFeePerGas", Hex.quantity(block.base.min(block.most)))
                        put("prevRandao", "0x" + Hex.of(ByteArray(32).also(RANDOM::nextBytes)))
                    })
                    put("calls", buildJsonArray {
                        calls.forEach { call ->
                            add(buildJsonObject {
                                put("from", from)
                                put("to", call.to)
                                put("value", Hex.quantity(call.value))
                                put("data", "0x" + Hex.of(call.data))
                                if (block != null) {
                                    put("gas", Hex.quantity(BigInteger.valueOf(block.gas)))
                                    put("maxFeePerGas", Hex.quantity(block.most))
                                    put("maxPriorityFeePerGas", Hex.quantity(block.tip))
                                }
                            })
                        }
                    })
                })
            })
        }
        val answers = call("eth_simulateV1", body, LATEST).list.firstOrNull()["calls"].list
        if (answers.size != calls.size) throw IOException("Unreadable answer")
        return answers.map { answer ->
            EthereumEffects(
                worked = Hex.number(answer["status"].text) == BigInteger.ONE,
                error = answer["error"]["message"].text,
                gas = Hex.number(answer["gasUsed"].text)?.toLong() ?: throw IOException("Unreadable answer"),
                from = from.lowercase(),
                logs = answer["logs"].list.map { log ->
                    EthereumEffects.Log(
                        log["address"].text?.lowercase() ?: throw IOException("Unreadable answer"),
                        log["topics"].list.map { it.text?.lowercase() ?: throw IOException("Unreadable answer") },
                        Hex.read(log["data"].text) ?: throw IOException("Unreadable answer"),
                    )
                },
            )
        }
    }

    private companion object {
        const val REVERTED = 3
        val RANDOM = SecureRandom()
        val LATEST = JsonPrimitive("latest")
    }
}

class EthereumClient(http: Http, val test: Boolean) {
    private val rpc = EthereumRpc(if (test) listOf("https://ethereum-hoodi-rpc.publicnode.com", "https://hoodi.drpc.org") else listOf("https://ethereum-rpc.publicnode.com", "https://eth.drpc.org"), http)
    val chainId: Long = if (test) 560048 else 1
    val assets: List<EthereumAsset> = EthereumAsset.all(test)
    private val steth = EthereumAsset.Steth.contract(test)!!
    private val queue = if (test) "0xfe56573178f1bcdf53f01a6e9977670dcbbd9186" else "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"

    fun read(text: String): EthereumTarget = EthereumAddress.read(text, chainId)

    fun explorer(hash: String): String = "${site(test)}/tx/$hash"

    suspend fun balances(address: String): Map<EthereumAsset, BigInteger> = coroutineScope { assets.map { asset -> async { asset to balance(asset, address) } }.awaitAll().toMap() }

    suspend fun ether(address: String): BigInteger = balance(EthereumAsset.Eth, address)

    private suspend fun balance(asset: EthereumAsset, address: String): BigInteger {
        val contract = asset.contract(test) ?: return rpc.number("eth_getBalance", text(address), LATEST)
        return one(rpc.read(contract, Abi.call("balanceOf(address)", Abi.address(address))))
    }

    suspend fun fees(): EthereumFees {
        val answer = rpc.call("eth_feeHistory", text(Hex.quantity(BigInteger.TEN)), LATEST, JsonArray(listOf(10, 50, 90).map { number(it) }))
        val base = Hex.number(answer["baseFeePerGas"].list.lastOrNull().text) ?: throw IOException("Unreadable answer")
        val rewards = answer["reward"].list.map { row -> row.list.map { Hex.number(it.text) ?: throw IOException("Unreadable answer") } }.filter { it.size == 3 }
        if (rewards.isEmpty()) throw IOException("Unreadable answer")
        fun middle(index: Int) = rewards.map { it[index] }.sorted()[rewards.size / 2]
        val slow = middle(0).max(LEAST_TIP)
        val normal = middle(1).max(slow)
        return EthereumFees(base, slow, normal, middle(2).max(normal))
    }

    fun judge(from: String, to: String): EthereumRefusal? {
        val known = EthereumAsset.entries.firstOrNull { it != EthereumAsset.Eth && it.contract(test) == to.lowercase() }
        return when {
            to == from -> EthereumRefusal.OwnAddress
            EthereumAddress.lost(to) -> EthereumRefusal.NobodyHasTheKey
            known != null -> EthereumRefusal.CoinContract(known.symbol)
            to.lowercase() == queue -> EthereumRefusal.CoinContract("Lido")
            else -> null
        }
    }

    suspend fun send(from: String, to: String, asset: EthereumAsset, amount: BigInteger, everything: Boolean, fees: EthereumFees, tip: BigInteger): EthereumPlan {
        judge(from, to)?.let { throw EthereumRefused(it) }
        val code = Hex.read(rpc.call("eth_getCode", text(to), LATEST).text) ?: throw IOException("Unreadable answer")
        val contract = asset.contract(test)
        val state = state(from)
        fun call(units: BigInteger) = if (contract == null) EthereumCall(to, units, ByteArray(0)) else EthereumCall(contract, BigInteger.ZERO, Abi.call("transfer(address,uint256)", Abi.address(to), Abi.word(units)))
        fun limit(effects: EthereumEffects) = if (contract == null && code.isEmpty()) PLAIN else roomy(effects.gas)
        if (amount.signum() <= 0) throw EthereumRefused(EthereumRefusal.TooSmall)
        var units = amount
        if (everything && contract == null) {
            val guess = run(from, call(state.eth - fees.most(tip) * BigInteger.valueOf(PLAIN))) ?: throw EthereumRefused(EthereumRefusal.NotEnough)
            units = state.eth - fees.most(tip) * BigInteger.valueOf(limit(guess))
            if (units.signum() <= 0) throw EthereumRefused(EthereumRefusal.NotEnough)
        } else if (everything) units = balance(asset, from)
        if (units > if (contract == null) state.eth else balance(asset, from)) throw EthereumRefused(EthereumRefusal.NotEnough)
        val call = call(units)
        val effects = run(from, call) ?: throw EthereumRefused(EthereumRefusal.NotEnough)
        val plan = plan(EthereumMove.Send, from, call, asset, units, units, effects.gas, limit(effects), state, fees, tip, recipient = to, contract = code.isNotEmpty())
        verify(plan, effects)
        return plan
    }

    suspend fun stake(from: String, amount: BigInteger, fees: EthereumFees, tip: BigInteger): EthereumPlan {
        val state = state(from)
        if (amount < LEAST_STAKE) throw EthereumRefused(EthereumRefusal.TooSmall)
        if (amount > state.eth) throw EthereumRefused(EthereumRefusal.NotEnough)
        val room = one(rpc.read(steth, Abi.call("getCurrentStakeLimit()")))
        if (room < amount) throw EthereumRefused(EthereumRefusal.Closed)
        val call = EthereumCall(steth, amount, Abi.call("submit(address)", Abi.address(EthereumAddress.ZERO)))
        val effects = run(from, call) ?: throw EthereumRefused(EthereumRefusal.NotEnough)
        val plan = plan(EthereumMove.Stake, from, call, EthereumAsset.Eth, amount, effects.changes[steth] ?: BigInteger.ZERO, effects.gas, roomy(effects.gas), state, fees, tip)
        verify(plan, effects)
        return plan
    }

    suspend fun unstake(from: String, amount: BigInteger, fees: EthereumFees, tip: BigInteger): EthereumPlan {
        val state = state(from)
        if (amount < LEAST_EXIT) throw EthereumRefused(EthereumRefusal.TooSmall)
        if (amount > MOST_EXIT) throw EthereumRefused(EthereumRefusal.TooMuch(MOST_EXIT))
        if (amount > balance(EthereumAsset.Steth, from)) throw EthereumRefused(EthereumRefusal.NotEnough)
        val paused = one(rpc.read(queue, Abi.call("isPaused()")))
        if (paused.signum() != 0) throw EthereumRefused(EthereumRefusal.Closed)
        val nonce = one(rpc.read(steth, Abi.call("nonces(address)", Abi.address(from))))
        val steps = rpc.simulate(
            from,
            listOf(
                EthereumCall(steth, BigInteger.ZERO, Abi.call("approve(address,uint256)", Abi.address(queue), Abi.word(amount))),
                EthereumCall(queue, BigInteger.ZERO, Abi.call("requestWithdrawals(uint256[],address)", Abi.word(64), Abi.address(from), Abi.word(1), Abi.word(amount))),
            ),
        )
        steps.firstOrNull { !it.worked }?.let { throw EthereumRefused(refusal(it.error)) }
        val gas = steps.sumOf { it.gas }
        val plan = plan(EthereumMove.Unstake, from, EthereumCall(queue, BigInteger.ZERO, ByteArray(0)), EthereumAsset.Steth, amount, amount, gas, roomy(gas), state, fees, tip, permit = WithdrawalPermit(amount, nonce))
        verify(plan, steps.last())
        return plan
    }

    suspend fun withdraw(from: String, request: WithdrawalRequest, fees: EthereumFees, tip: BigInteger): EthereumPlan {
        val state = state(from)
        val call = EthereumCall(queue, BigInteger.ZERO, Abi.call("claimWithdrawal(uint256)", Abi.word(request.id)))
        val effects = run(from, call) ?: throw EthereumRefused(EthereumRefusal.NotEnough)
        val arrives = effects.changes[EthereumEffects.ETH] ?: BigInteger.ZERO
        val plan = plan(EthereumMove.Withdraw, from, call, EthereumAsset.Eth, arrives, arrives, effects.gas, roomy(effects.gas), state, fees, tip, request = request.id)
        verify(plan, effects)
        return plan
    }

    suspend fun requests(owner: String): List<WithdrawalRequest> {
        val ids = Abi.list(rpc.read(queue, Abi.call("getWithdrawalRequests(address)", Abi.address(owner)))).take(MOST_REQUESTS)
        if (ids.isEmpty()) return emptyList()
        val words = Abi.numbers(rpc.read(queue, Abi.call("getWithdrawalStatus(uint256[])", Abi.word(32), Abi.word(ids.size.toLong()), *ids.map { Abi.word(it) }.toTypedArray()))).drop(2)
        if (words.size < ids.size * 6) throw IOException("Unreadable answer")
        return ids.mapIndexedNotNull { index, id ->
            val row = words.subList(index * 6, index * 6 + 6)
            if (row[5].signum() != 0) null else WithdrawalRequest(id, row[0], row[3].toLong(), row[4].signum() != 0)
        }.sortedBy { it.id }
    }

    suspend fun submit(plan: EthereumPlan, privateKey: ByteArray): Pair<String, suspend () -> EthereumOutcome> {
        val state = state(plan.from)
        if (state.nonce != plan.tx.nonce) throw EthereumRefused(EthereumRefusal.Waiting)
        val tx = if (plan.permit == null) plan.tx else plan.tx.with(permitted(plan.from, plan.permit, privateKey))
        val effects = run(plan.from, EthereumCall(tx.to, tx.value, tx.data)) ?: throw EthereumRefused(EthereumRefusal.Unexpected)
        if (effects.gas > tx.gas) throw EthereumRefused(EthereumRefusal.Unexpected)
        verify(plan, effects)
        val signed = tx.sign(privateKey)
        if (!tx.matches(signed, plan.from)) throw EthereumRefused(EthereumRefusal.Unexpected)
        return signed.hash to { broadcast(signed) }
    }

    suspend fun site(from: String, call: EthereumCall, gas: Long?): SiteCall = coroutineScope {
        val state = async { state(from) }
        val fees = async { fees() }
        val code = async { Hex.read(rpc.call("eth_getCode", text(call.to), LATEST).text) ?: throw IOException("Unreadable answer") }
        val now = state.await()
        if (call.value > now.eth) throw EthereumRefused(EthereumRefusal.NotEnough)
        val guess = run(from, call) ?: throw EthereumRefused(EthereumRefusal.NotEnough)
        val price = fees.await()
        val room = if (code.await().isEmpty() && call.data.isEmpty()) PLAIN else maxOf(roomy(guess.gas), (gas ?: 0).coerceAtMost(guess.gas * 3))
        val tx = EthereumTx(chainId, now.nonce, price.normal, price.most(price.normal), room, call.to, call.value, call.data)
        if (tx.limit > MOST_FEE) throw EthereumRefused(EthereumRefusal.FeeTooHigh)
        val spare = now.eth - call.value - tx.limit
        if (spare.signum() < 0) throw EthereumRefused(EthereumRefusal.NeedsEth(spare.negate()))
        val effects = run(from, call, tx.within(price.base)) ?: throw EthereumRefused(EthereumRefusal.NotEnough)
        val named = (effects.changes.keys + effects.allowed.filter { !it.piece && it.amount != null }.map { it.contract }).filter { it != EthereumEffects.ETH }.distinct().take(MOST_COINS)
        val people = effects.allowed.map { it.spender }.distinct().take(MOST_COINS).map { async { it to person(it) } }.awaitAll().filter { it.second }.map { it.first }.toSet()
        SiteCall(from, tx, effects, (price.base + price.normal) * BigInteger.valueOf(effects.gas), named.map { async { coin(it) } }.awaitAll().associateBy { it.contract }, code.await().isNotEmpty(), now.eth, people)
    }

    suspend fun person(address: String): Boolean {
        val code = Hex.read(rpc.call("eth_getCode", text(address), LATEST).text) ?: throw IOException("Unreadable answer")
        return code.isEmpty() || code.size == 23 && code[0] == 0xef.toByte() && code[1] == 1.toByte() && code[2] == 0.toByte()
    }

    suspend fun coin(contract: String): SiteCoin {
        val place = contract.lowercase()
        assets.firstOrNull { it.contract(test) == place }?.let { return SiteCoin(place, it.symbol, it.decimals, it) }
        val decimals = try {
            one(rpc.read(place, Abi.call("decimals()"))).takeIf { it.bitLength() <= 6 }?.toInt()
        } catch (_: IOException) {
            null
        }
        val symbol = try {
            Abi.words(rpc.read(place, Abi.call("symbol()")))
        } catch (_: IOException) {
            null
        }
        return SiteCoin(place, clean(symbol, 12) ?: Address.short(EthereumAddress.checksum(place)), decimals ?: 0, null)
    }

    suspend fun submit(asked: SiteCall, privateKey: ByteArray): EthereumSigned {
        if (state(asked.from).nonce != asked.tx.nonce) throw EthereumRefused(EthereumRefusal.Waiting)
        val effects = run(asked.from, EthereumCall(asked.tx.to, asked.tx.value, asked.tx.data), asked.tx.within(fees().base)) ?: throw EthereumRefused(EthereumRefusal.Unexpected)
        if (effects.gas > asked.tx.gas || asked.worseThan(effects)) throw EthereumRefused(EthereumRefusal.Unexpected)
        val signed = asked.tx.sign(privateKey)
        if (!asked.tx.matches(signed, asked.from)) throw EthereumRefused(EthereumRefusal.Unexpected)
        val refused = try {
            rpc.call("eth_sendRawTransaction", text(signed.hex))
            return signed
        } catch (failure: RpcFailure) {
            failure.message.orEmpty().lowercase()
        } catch (_: IOException) {
            ""
        }
        if (refused.isEmpty() || KNOWN.any { it in refused }) return signed
        delay(POLL)
        if (known(signed.hash)) return signed
        throw EthereumRefused(EthereumRefusal.Rejected(explain(refused)))
    }

    internal suspend fun permitted(from: String, permit: WithdrawalPermit, privateKey: ByteArray): ByteArray {
        val domain = Permit.domain("Liquid staked Ether 2.0", "2", chainId, steth)
        if (!rpc.read(steth, Abi.call("DOMAIN_SEPARATOR()")).contentEquals(domain)) throw EthereumRefused(EthereumRefusal.Unexpected)
        val now = Hex.number(rpc.call("eth_getBlockByNumber", LATEST, JsonPrimitive(false))["timestamp"].text)?.toLong() ?: throw IOException("Unreadable answer")
        val deadline = now + PERMIT_LIFE
        val signature = Secp256k1.signRecoverable(Permit.digest(domain, from, queue, permit.amount, permit.nonce, deadline), privateKey)
        return Abi.call(
            "requestWithdrawalsWithPermit(uint256[],address,(uint256,uint256,uint8,bytes32,bytes32))",
            Abi.word(224), Abi.address(from), Abi.word(permit.amount), Abi.word(deadline), Abi.word(if (signature.odd) 28 else 27), Abi.word(signature.r), Abi.word(signature.s), Abi.word(1), Abi.word(permit.amount),
        )
    }

    private suspend fun broadcast(signed: EthereumSigned): EthereumOutcome {
        val refused = try {
            rpc.call("eth_sendRawTransaction", text(signed.hex))
            null
        } catch (failure: RpcFailure) {
            failure.message.orEmpty().lowercase()
        } catch (_: IOException) {
            ""
        }
        if (!refused.isNullOrEmpty() && KNOWN.none { it in refused }) {
            delay(POLL)
            if (!known(signed.hash)) return EthereumOutcome.Failed(explain(refused), feePaid = false)
        }
        repeat(POLLS) {
            delay(POLL)
            when (mined(signed.hash)) {
                true -> return EthereumOutcome.Confirmed
                false -> return EthereumOutcome.Failed("Ethereum couldn’t complete it.", feePaid = true)
                null -> Unit
            }
        }
        return EthereumOutcome.Waiting
    }

    private suspend fun known(hash: String): Boolean = try {
        rpc.call("eth_getTransactionByHash", text(hash)) !is JsonNull
    } catch (_: IOException) {
        true
    }

    private suspend fun mined(hash: String): Boolean? = try {
        Hex.number(rpc.call("eth_getTransactionReceipt", text(hash))["status"].text)?.let { it == BigInteger.ONE }
    } catch (_: IOException) {
        null
    }

    private class State(val eth: BigInteger, val nonce: Long)

    private suspend fun state(from: String): State = coroutineScope {
        val eth = async { rpc.number("eth_getBalance", text(from), LATEST) }
        val done = async { rpc.number("eth_getTransactionCount", text(from), LATEST) }
        val sent = async { rpc.number("eth_getTransactionCount", text(from), text("pending")) }
        if (sent.await() > done.await()) throw EthereumRefused(EthereumRefusal.Waiting)
        State(eth.await(), done.await().toLong())
    }

    private suspend fun run(from: String, call: EthereumCall, block: EthereumBlock? = null): EthereumEffects? {
        if (call.value.signum() < 0) return null
        val effects = rpc.simulate(from, listOf(call), block).single()
        if (!effects.worked) throw EthereumRefused(refusal(effects.error))
        return effects
    }

    private fun plan(
        move: EthereumMove, from: String, call: EthereumCall, asset: EthereumAsset, amount: BigInteger, arrives: BigInteger, used: Long, limit: Long, state: State, fees: EthereumFees, tip: BigInteger,
        recipient: String? = null, contract: Boolean = false, request: BigInteger? = null, permit: WithdrawalPermit? = null,
    ): EthereumPlan {
        val tx = EthereumTx(chainId, state.nonce, tip, fees.most(tip), limit, call.to, call.value, call.data)
        if (tx.limit > MOST_FEE) throw EthereumRefused(EthereumRefusal.FeeTooHigh)
        val spare = state.eth - call.value - tx.limit
        if (spare.signum() < 0) throw EthereumRefused(EthereumRefusal.NeedsEth(spare.negate()))
        val fee = (fees.base + tip) * BigInteger.valueOf(used)
        val left = state.eth - call.value - fee + if (move == EthereumMove.Withdraw) arrives else BigInteger.ZERO
        return EthereumPlan(move, from, tx, asset, amount, arrives, fee, left, recipient, contract, request, permit, used)
    }

    private fun verify(plan: EthereumPlan, effects: EthereumEffects) {
        val eth = effects.changes[EthereumEffects.ETH] ?: BigInteger.ZERO
        val liquid = effects.changes[steth] ?: BigInteger.ZERO
        val pieces = effects.arrived.size to effects.gone.size
        val right = when (plan.move) {
            EthereumMove.Send -> {
                val contract = plan.asset.contract(test) ?: EthereumEffects.ETH
                val change = effects.changes[contract] ?: BigInteger.ZERO
                effects.moved(contract, plan.recipient.orEmpty(), plan.amount) && close(change.negate(), plan.amount) && effects.nothingElse(contract) && pieces == 0 to 0
            }
            EthereumMove.Stake -> eth.negate() == plan.amount && close(liquid, plan.amount) && effects.nothingElse(EthereumEffects.ETH, steth) && pieces == 0 to 0
            EthereumMove.Unstake -> close(liquid.negate(), plan.amount) && effects.nothingElse(steth) && pieces == 1 to 0
            EthereumMove.Withdraw -> eth.signum() > 0 && eth == plan.arrives && effects.nothingElse(EthereumEffects.ETH) && effects.gone == listOf(plan.request) && effects.arrived.isEmpty()
        }
        if (!right) throw EthereumRefused(EthereumRefusal.Unexpected)
    }

    private fun close(one: BigInteger, other: BigInteger) = (one - other).abs() <= ROUNDING

    private fun one(answer: ByteArray): BigInteger = Abi.numbers(answer).firstOrNull() ?: throw IOException("Unreadable answer")

    private fun roomy(gas: Long): Long = gas * 13 / 10

    private fun refusal(error: String?): EthereumRefusal {
        val reason = clean(error?.substringAfter("execution reverted")?.removePrefix(":"), 120)
        return when {
            reason != null && ("STAKE_LIMIT" in reason || "PAUSED" in reason) -> EthereumRefusal.Closed
            error != null && "insufficient" in error.lowercase() -> EthereumRefusal.NotEnough
            else -> EthereumRefusal.Rejected(reason ?: "the contract refused it.")
        }
    }

    private fun explain(refused: String): String = when {
        "underpriced" in refused || "fee too low" in refused -> "The network fee was too low. Try again with a faster speed."
        "nonce" in refused -> "Another transaction from this wallet went first. Try again."
        "insufficient" in refused -> "There isn’t enough ETH for the network fee."
        else -> "The Ethereum network rejected it."
    }

    companion object {
        const val PLAIN = 21_000L
        const val STAKE_GAS = 125_000L
        const val EXIT_GAS = 550_000L
        val MOST_EXIT: BigInteger = BigInteger.TEN.pow(21)
        private val LEAST_EXIT: BigInteger = BigInteger.TEN.pow(12)
        private val LEAST_STAKE: BigInteger = BigInteger.TEN.pow(12)
        private val LEAST_TIP: BigInteger = BigInteger.TEN.pow(6)
        private val MOST_FEE: BigInteger = BigInteger.TEN.pow(17)
        private val ROUNDING: BigInteger = BigInteger.TEN
        private const val MOST_REQUESTS = 50
        private const val MOST_COINS = 12
        private const val PERMIT_LIFE = 3_600L
        private const val POLL = 3_000L
        private const val POLLS = 40
        private val LATEST = JsonPrimitive("latest")
        private val KNOWN = listOf("already known", "already imported", "known transaction")

        fun site(test: Boolean): String = if (test) "https://hoodi.etherscan.io" else "https://etherscan.io"
    }
}

class LidoStats(private val http: Http) {
    suspend fun yearly(): Double? = http.get("https://eth-api.lido.fi/v1/protocol/steth/apr/sma")["data"]["smaApr"].double?.takeIf { it > 0 && it < 50 }?.div(100)

    suspend fun wait(): Long? = http.get("https://wq-api.lido.fi/v2/request-time/calculate?amount=1")["requestInfo"]["finalizationIn"].long?.takeIf { it > 0 }

    suspend fun waits(ids: List<BigInteger>): Map<BigInteger, Long> = http.get("https://wq-api.lido.fi/v2/request-time?${ids.joinToString("&") { "ids=$it" }}").list.mapNotNull { row ->
        val id = row["requestInfo"]["requestId"].text?.toBigIntegerOrNull() ?: return@mapNotNull null
        val left = row["requestInfo"]["finalizationIn"].long?.takeIf { it > 0 } ?: return@mapNotNull null
        id to left
    }.toMap()
}

class EthereumEntry(val hash: String, val kind: EntryKind, val time: Long?, val out: Pair<EthereumAsset, BigInteger>?, val into: Pair<EthereumAsset, BigInteger>?, val other: String?) {
    fun touches(asset: EthereumAsset): Boolean = out?.first == asset || into?.first == asset || out == null && into == null && asset == EthereumAsset.Eth
}

class EthereumHistory(private val http: Http, private val server: String, private val test: Boolean) {
    private val chain = if (test) 560048 else 1
    private val steth = EthereumAsset.Steth.contract(test)
    private val queue = if (test) "0xfe56573178f1bcdf53f01a6e9977670dcbbd9186" else "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"

    private class Row(val hash: String, val time: Long, val from: String, val to: String, val asset: EthereumAsset, val value: BigInteger)

    suspend fun entries(address: String): List<EthereumEntry> {
        val me = address.lowercase()
        val own = rows("txlist", me)
        delay(GAP)
        val inner = rows("txlistinternal", me)
        delay(GAP)
        val tokens = rows("tokentx", me)
        val failed = own.filter { it["isError"].text == "1" }.mapNotNull { it["hash"].text }.toSet()
        val signed = own.filter { it["from"].text?.lowercase() == me }.associateBy { it["hash"].text }
        val moves = (own.filter { it["isError"].text != "1" } + inner.filter { it["isError"].text != "1" }).mapNotNull { row(it, EthereumAsset.Eth) } + tokens.mapNotNull { raw ->
            val contract = raw["contractAddress"].text?.lowercase()
            EthereumAsset.entries.firstOrNull { it != EthereumAsset.Eth && it.contract(test) == contract }?.let { row(raw, it) }
        }
        val grouped = moves.filter { it.value.signum() > 0 && (it.from == me) != (it.to == me) }.groupBy { it.hash }
        val hashes = grouped.keys + signed.keys.filterNotNull()
        return hashes.map { hash ->
            val list = grouped[hash].orEmpty()
            val mine = signed[hash]
            val time = list.firstOrNull()?.time ?: mine["timeStamp"].text?.toLongOrNull()
            val out = list.firstOrNull { it.from == me }
            val into = list.firstOrNull { it.to == me }
            val target = mine["to"].text?.lowercase()
            val kind = when {
                hash in failed -> EntryKind.Failed
                mine != null && target == steth && out?.asset == EthereumAsset.Eth -> EntryKind.Staked
                mine != null && target == queue && out?.asset == EthereumAsset.Steth -> EntryKind.Unstaked
                mine != null && target == queue && into?.asset == EthereumAsset.Eth -> EntryKind.Withdrawn
                out != null && into != null -> EntryKind.Swapped
                out != null -> EntryKind.Sent
                into != null -> EntryKind.Received
                else -> EntryKind.Other
            }
            val other = when (kind) {
                EntryKind.Sent -> out?.to
                EntryKind.Received -> into?.from
                else -> null
            }
            EthereumEntry(hash, kind, time, out?.let { it.asset to it.value }, into?.let { it.asset to it.value }, other?.let(EthereumAddress::checksum))
        }.sortedByDescending { it.time ?: Long.MAX_VALUE }
    }

    private fun row(raw: JsonElement, asset: EthereumAsset): Row? {
        val from = raw["from"].text?.lowercase() ?: return null
        val to = raw["to"].text?.lowercase()?.takeIf { it.length == 42 } ?: return null
        return Row(raw["hash"].text ?: return null, raw["timeStamp"].text?.toLongOrNull() ?: return null, from, to, asset, raw["value"].text?.toBigIntegerOrNull() ?: return null)
    }

    private suspend fun rows(action: String, address: String): List<JsonElement> {
        val answer = http.get("$server?chainid=$chain&module=account&action=$action&address=$address&page=1&offset=$COUNT&sort=desc")
        return (answer["result"] as? JsonArray) ?: throw IOException("Unreadable answer")
    }

    private companion object {
        const val COUNT = 60
        const val GAP = 400L
    }
}
