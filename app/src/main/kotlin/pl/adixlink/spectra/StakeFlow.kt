package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import pl.adixlink.spectra.core.Epoch
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Pool
import pl.adixlink.spectra.core.SendResult
import pl.adixlink.spectra.core.StakeAccount
import pl.adixlink.spectra.core.StakePlan
import pl.adixlink.spectra.core.StakeRefusal
import pl.adixlink.spectra.core.StakeRefused
import pl.adixlink.spectra.core.StakeState
import pl.adixlink.spectra.core.Stakes
import pl.adixlink.spectra.core.Validator
import pl.adixlink.spectra.core.Validators
import java.io.IOException
import java.math.BigInteger

enum class StakeKind { Liquid, Native }

class StakeFlow(private val stakes: Stakes, private val owner: String, parent: CoroutineScope, private val current: (String) -> Holding?) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private var names: Map<String, String>? = null
    private var validatorsAt = 0L
    private var rewarded: Pair<Long, Set<String>>? = null
    private var picked by mutableStateOf<String?>(null)

    val liquid: Boolean = stakes.liquid
    var kind by mutableStateOf(if (liquid) StakeKind.Liquid else StakeKind.Native)
        private set
    var typed by mutableStateOf("0")
        private set
    var epoch by mutableStateOf<Epoch?>(null)
        private set
    var pool by mutableStateOf<Pool?>(null)
        private set
    var positions by mutableStateOf<List<StakeAccount>?>(null)
        private set
    var rewards by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    var validators by mutableStateOf<Validators?>(null)
        private set
    var minimum by mutableStateOf<Long?>(null)
        private set
    var offline by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf<String?>(null)
        private set
    var plan by mutableStateOf<StakePlan?>(null)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set

    val validator: Validator? get() = validators?.let { known -> picked?.let { known.all[it] } ?: known.suggested.firstOrNull() }
    val amount: Long get() = Format.parse(typed, Holding.SOL_DECIMALS).min(MOST).toLong()
    val part: Float get() = if (available == 0L) 0f else (amount.toDouble() / available).coerceIn(0.0, 1.0).toFloat()
    val available: Long get() = ((current(Holding.SOL)?.amount ?: BigInteger.ZERO) - RESERVE).max(BigInteger.ZERO).toLong()
    val smallest: Long get() = if (kind == StakeKind.Native) minimum ?: 0 else LEAST
    val yearly: Double? get() = yearly(kind)
    val ready: Boolean get() = positions != null && (kind == StakeKind.Liquid && pool != null || kind == StakeKind.Native && validator != null && minimum != null)

    fun open(next: StakeKind): Boolean {
        if (next == StakeKind.Liquid && !liquid || stage == SendStage.Sending) return false
        if (next != kind) typed = "0"
        kind = next
        problem = null
        return true
    }

    fun yearly(of: StakeKind): Double? = if (of == StakeKind.Liquid) epoch?.let { pool?.yearly(it) } else validator?.let { validators?.yearly(it) }

    fun yearly(account: StakeAccount): Double? = account.vote?.let { validators?.all?.get(it) }?.takeIf { account.state == StakeState.Active || account.state == StakeState.Activating }?.let { validators?.yearly(it) }

    fun choose(next: Validator) {
        picked = next.vote
        problem = null
    }

    fun press(key: Char) {
        val decimals = typed.substringAfter('.', "").length
        typed = when {
            key == '.' -> if ('.' in typed) typed else "$typed."
            typed == "0" -> key.toString()
            '.' in typed && decimals >= Holding.SOL_DECIMALS || '.' !in typed && typed.length >= 9 -> typed
            else -> typed + key
        }
        problem = null
    }

    fun erase() {
        typed = typed.dropLast(1).ifEmpty { "0" }
        problem = null
    }

    fun useMax() {
        typed = Format.typed(BigInteger.valueOf(available), Holding.SOL_DECIMALS)
        problem = null
    }

    fun share(part: Float) {
        if (part >= 0.98f) return useMax()
        typed = Format.share(BigInteger.valueOf(available), Holding.SOL_DECIMALS, if (part < 0.02f) 0f else part)
        problem = null
    }

    fun set(lamports: BigInteger) {
        typed = Format.typed(lamports.min(MOST), Holding.SOL_DECIMALS)
        problem = null
    }

    suspend fun visit() {
        while (true) {
            load()
            delay(if (offline) RETRY else VISIT)
        }
    }

    suspend fun keepFresh() {
        while (true) {
            load()
            delay(if (offline) RETRY else REFRESH)
        }
    }

    private suspend fun load() {
        try {
            coroutineScope {
                val held = async { stakes.positions(owner) }
                val fund = async { stakes.pool() }
                val least = async { minimum ?: stakes.minimum() }
                val found = held.await()
                pool = fund.await()
                minimum = least.await()
                epoch = found.epoch
                positions = found.accounts
            }
            loadValidators()
            loadRewards()
            offline = false
        } catch (_: IOException) {
            offline = true
        }
    }

    private suspend fun loadRewards() {
        val now = epoch?.number ?: return
        val accounts = positions.orEmpty().filter { it.state == StakeState.Active || it.state == StakeState.Deactivating }.map { it.address }.toSet()
        if (rewarded == now to accounts) return
        rewards = if (accounts.isEmpty()) emptyMap() else stakes.rewards(accounts.toList(), now - 1) ?: return
        rewarded = now to accounts
    }

    fun forget() {
        problem = null
    }

    private suspend fun loadValidators() {
        if (validators == null || System.currentTimeMillis() - validatorsAt > VALIDATOR_AGE) {
            val plain = stakes.validators()
            validators = names?.let(plain::named) ?: plain
            validatorsAt = System.currentTimeMillis()
        }
        if (names == null) try {
            val known = stakes.names()
            names = known
            validators = validators?.named(known)
        } catch (_: IOException) {
        }
    }

    fun check(ready: () -> Unit) {
        val lamports = amount
        val target = validator
        val native = kind == StakeKind.Native
        if (lamports <= 0 || lamports > available || native && target == null) return
        prepare(NEW, ready) { if (native && target != null) stakes.delegate(owner, target, lamports) else stakes.deposit(owner, lamports) }
    }

    fun release(account: StakeAccount, ready: () -> Unit) = prepare(account.address, ready) {
        if (account.state == StakeState.Inactive || account.state == StakeState.Idle) stakes.withdraw(owner, account.address) else stakes.deactivate(owner, account.address)
    }

    private fun prepare(mark: String, ready: () -> Unit, work: suspend () -> StakePlan) {
        if (checking != null || stage == SendStage.Sending) return
        checking = mark
        problem = null
        scope.launch {
            try {
                plan = work()
                stage = null
                ready()
            } catch (_: IOException) {
                problem = "Can’t reach Solana right now. Try again in a moment."
            } catch (refused: StakeRefused) {
                problem = explain(refused.refusal)
            } finally {
                checking = null
            }
        }
    }

    fun start(): Boolean {
        if (plan == null || stage != null || checking != null) return false
        stage = SendStage.Sending
        return true
    }

    suspend fun submit(privateKey: ByteArray) {
        val ready = plan ?: return
        stage = try {
            when (val result = stakes.send(ready, privateKey)) {
                SendResult.Confirmed -> SendStage.Sent
                SendResult.Expired -> SendStage.NotSent("Solana didn’t pick it up in time. Nothing left your wallet.")
                is SendResult.Unknown -> SendStage.Unclear
                is SendResult.Rejected -> SendStage.NotSent(if (result.feePaid) "${result.reason} Only the network fee was taken." else "Solana rejected it: ${result.reason} Nothing left your wallet.")
            }
        } catch (_: IOException) {
            SendStage.NotSent("Can’t reach Solana right now. Nothing left your wallet.")
        }
    }

    suspend fun settle() {
        delay(SETTLES)
        load()
    }

    fun finish() {
        if (stage == SendStage.Sending) return
        if (stage == SendStage.Sent) typed = "0"
        plan = null
        stage = null
    }

    fun close() = scope.cancel()

    private fun explain(refusal: StakeRefusal): String = when (refusal) {
        is StakeRefusal.TooSmall -> if (kind == StakeKind.Native) "A validator stake has to be at least ${sol(refusal.minimum)}." else "That’s too little to stake. Try a larger amount."
        StakeRefusal.NeedsSol -> "You don’t have enough SOL for this and the network fee."
        StakeRefusal.Busy -> "Staking is being updated for the new epoch. Try again in a few minutes."
        StakeRefusal.Closed -> "Jito isn’t taking new stakes right now. You can still stake with a validator."
        StakeRefusal.Locked -> "This stake is locked and can’t be withdrawn yet."
        StakeRefusal.NoRoom -> "You have too many stake accounts. Withdraw one of them first."
        StakeRefusal.Gone -> "This stake account no longer exists."
        StakeRefusal.Unexpected -> "Spectra stopped this. The simulation showed something other than what you asked for."
        is StakeRefusal.Rejected -> "Solana would reject this: ${refusal.reason}"
    }

    private fun sol(lamports: Long) = "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"

    companion object {
        const val NEW = ""
        const val LEAST = 1_000_000L
        private val RESERVE: BigInteger = BigInteger.valueOf(15_000_000)
        private val MOST: BigInteger = BigInteger.valueOf(Long.MAX_VALUE / 4)
        private const val REFRESH = 60_000L
        private const val RETRY = 8_000L
        private const val VISIT = 300_000L
        private const val SETTLES = 1_500L
        private const val VALIDATOR_AGE = 600_000L
    }
}
