package pl.adixlink.spectra

import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Allowance
import pl.adixlink.spectra.core.Base58
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.EthereumAddress
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumCall
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.EthereumEffects
import pl.adixlink.spectra.core.EthereumMessage
import pl.adixlink.spectra.core.EthereumRefused
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.SiteCall
import pl.adixlink.spectra.core.TypedData
import pl.adixlink.spectra.core.TypedRisk
import pl.adixlink.spectra.core.DappCheck
import pl.adixlink.spectra.core.Dapps
import pl.adixlink.spectra.core.Danger
import pl.adixlink.spectra.core.Envelope
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.Messages
import pl.adixlink.spectra.core.Names
import pl.adixlink.spectra.core.Prices
import pl.adixlink.spectra.core.ProgramNames
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.core.RpcFailure
import pl.adixlink.spectra.core.SendResult
import pl.adixlink.spectra.core.SolanaRpc
import pl.adixlink.spectra.core.TokenInfo
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer

class Dapp(val name: String, val host: String?, val icon: String?, val from: String?, val verified: Boolean = false, val desk: String? = null) {
    companion object {
        fun of(name: String?, uri: Uri?, icon: Uri?, from: String?, verified: Boolean = false, desk: String? = null): Dapp {
            val origin = try {
                uri?.toString()?.let(::URI)?.takeIf { it.scheme == "https" && it.host != null && it.rawUserInfo == null }
            } catch (_: URISyntaxException) {
                null
            }
            val host = origin?.host?.lowercase()?.removePrefix("www.")
            val picture = try {
                icon?.toString()?.let { origin?.resolve(it) }?.takeIf { it.scheme == "https" && it.host == origin?.host }?.toString()
            } catch (_: IllegalArgumentException) {
                null
            }
            val shown = name?.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }?.trim()?.take(40)?.ifEmpty { null }
            return Dapp(shown ?: host ?: "Unknown app", host, picture, from, verified && host != null, desk)
        }
    }
}

class SendOptions(val skipPreflight: Boolean, val minContextSlot: Int?, val commitment: String?, val waitBetween: Boolean)

sealed interface SignAnswer {
    class Signed(val payloads: List<ByteArray>) : SignAnswer
    class Sent(val signatures: List<ByteArray>) : SignAnswer
    class NotSent(val signatures: List<ByteArray?>) : SignAnswer
    class Invalid(val valid: List<Boolean>) : SignAnswer
    data object Declined : SignAnswer
    data object NotAllowed : SignAnswer
}

sealed interface EtherAnswer {
    class Done(val hex: String) : EtherAnswer
    class NotSent(val reason: String) : EtherAnswer
    data object Declined : EtherAnswer
    data object NotAllowed : EtherAnswer
    class Invalid(val reason: String) : EtherAnswer
}

sealed interface Plea {
    val dapp: Dapp

    class Connect(override val dapp: Dapp, val approve: (String) -> Unit, val decline: () -> Unit) : Plea
    class Guarding(override val dapp: Dapp, val next: Guard, val approve: () -> Unit, val decline: () -> Unit) : Plea
    class Sign(override val dapp: Dapp, val accounts: List<String>, val payloads: List<ByteArray>, val send: SendOptions?, val answer: (SignAnswer) -> Unit) : Plea
    class Message(override val dapp: Dapp, val accounts: List<String>, val payloads: List<ByteArray>, val answer: (SignAnswer) -> Unit) : Plea

    sealed interface Ether : Plea {
        val account: String
        val answer: (EtherAnswer) -> Unit
    }

    class EtherCall(override val dapp: Dapp, override val account: String, val call: EthereumCall, val gas: Long?, override val answer: (EtherAnswer) -> Unit) : Ether
    class EtherMessage(override val dapp: Dapp, override val account: String, val payload: ByteArray, override val answer: (EtherAnswer) -> Unit) : Ether
    class EtherTyped(override val dapp: Dapp, override val account: String, val data: TypedData, override val answer: (EtherAnswer) -> Unit) : Ether
}

class Change(val coin: Holding, val amount: BigInteger)

class Look(val check: DappCheck, val changes: List<Change>, val programs: List<String>) {
    val approval: Boolean get() = Danger.SpendingApproval in check.outcome.dangers
    val lasting: Boolean get() = check.envelope.lasting
}

class Allowed(val spender: String, val what: String)

sealed interface Stage {
    data object Idle : Stage
    data object Starting : Stage
    data object Unlock : Stage
    data object Checking : Stage
    class Connect(val plea: Plea.Connect) : Stage
    class Guarding(val plea: Plea.Guarding) : Stage
    class Review(val plea: Plea.Sign, val looks: List<Look>, val changed: Boolean = false) : Stage {
        val allowed: Boolean get() = looks.none { it.check.blocked } && looks.first().check.failure == null
        val fee: Long get() = looks.sumOf { it.check.fee }
    }
    class EtherReview(val plea: Plea.EtherCall, val site: SiteCall, val changes: List<Change>, val allowed: List<Allowed>) : Stage {
        val blocked: Boolean get() = site.people.isNotEmpty()
    }
    class EtherTyped(val plea: Plea.EtherTyped, val what: String, val blocked: String?) : Stage
    class Message(val plea: Plea, val text: String?, val hex: String, val signIn: String?, val warning: String?) : Stage
    data object Sending : Stage
    class Done(val text: String) : Stage
    class Problem(val text: String, val retry: Boolean = false) : Stage
}

class Approvals(
    private val scope: CoroutineScope,
    private val http: Http,
    val testNetwork: Boolean,
    private val inApp: Boolean,
    private val ethereum: EthereumClient? = null,
    private val etherPrice: (EthereumAsset) -> Double? = { null },
    private val session: () -> Session?,
) {
    private val dapps = Dapps(solana(testNetwork, http))
    private val prices = Prices(http)

    var stage by mutableStateOf<Stage>(if (inApp) Stage.Idle else Stage.Starting)
        internal set
    var dapp by mutableStateOf<Dapp?>(null)
        private set
    var icon by mutableStateOf<ImageBitmap?>(null)
        internal set
    val address: String? get() = session()?.address
    var onEther by mutableStateOf(false)
        private set
    val account: String? get() = if (onEther) session()?.ethereum else address

    var pending: Plea? = null
        private set
    private var iconFor: String? = null
    internal var claimed: () -> Unit = {}

    fun hold(plea: Plea) {
        pending?.let(::refuse)
        pending = plea
        dapp = plea.dapp
        onEther = plea is Plea.Ether
        loadIcon(plea.dapp)
    }

    fun handle() {
        val plea = pending ?: return
        val owner = session()?.address ?: return
        when (plea) {
            is Plea.Connect -> stage = Stage.Connect(plea)
            is Plea.Guarding -> stage = Stage.Guarding(plea)
            is Plea.Sign -> {
                if (owner !in plea.accounts) return fail(plea, SignAnswer.NotAllowed, "This app needs to connect again.")
                val readable = plea.payloads.map { payload -> Envelope.read(payload)?.takeIf { owner in it.signers } != null }
                if (false in readable) return fail(plea, SignAnswer.Invalid(readable), "Spectra can’t read what this app asked you to sign, so it refused.")
                check(plea)
            }
            is Plea.Message -> {
                if (owner !in plea.accounts) return fail(plea, SignAnswer.NotAllowed, "This app needs to connect again.")
                if (plea.payloads.any { Envelope.hidden(it, owner) }) return fail(plea, SignAnswer.Declined, "This message is really a transaction. Spectra refused to sign it.")
                val texts = plea.payloads.map(Messages::text)
                if (texts.any { it != null && it.trimStart().startsWith(Names.HEADER) }) return fail(plea, SignAnswer.Declined, "This message would change your nick. Only Spectra can do that, so it refused.")
                if (texts.size > 1 && (null in texts || texts.count { Messages.signInDomain(it.orEmpty()) != null } > 1)) return fail(plea, SignAnswer.Declined, "This app asked for several signatures at once and hid some of them. Spectra refused.")
                val text = if (null in texts) null else texts.filterNotNull().joinToString("\n\n")
                val domain = texts.firstNotNullOfOrNull { it?.let(Messages::signInDomain) }
                val signed = texts.firstOrNull { it?.let(Messages::signInDomain) != null }?.let(Messages::signInAddress)
                val warning = when {
                    domain != null && domain.substringBefore(':').removePrefix("www.") != plea.dapp.host -> "This sign-in is for $domain, but the app says it’s ${plea.dapp.host ?: "unknown"}. Don’t sign if you didn’t start this."
                    signed != null && signed != owner -> "This sign-in is for a different wallet."
                    text == null -> "This message isn’t readable text. Only sign it if you trust the app."
                    else -> null
                }
                stage = Stage.Message(plea, text, Messages.hex(plea.payloads.first()), domain, warning)
            }
            is Plea.Ether -> {
                val mine = session()?.ethereum
                if (mine == null || !plea.account.equals(mine, ignoreCase = true)) return fail(plea, EtherAnswer.NotAllowed, "This app needs to connect again.")
                when (plea) {
                    is Plea.EtherCall -> review(plea, mine)
                    is Plea.EtherTyped -> review(plea)
                    is Plea.EtherMessage -> read(plea, mine)
                }
            }
        }
    }

    private fun check(plea: Plea.Sign) {
        val owner = session()?.address ?: return
        stage = Stage.Checking
        scope.launch {
            try {
                val looks = looks(dapps.check(owner, plea.payloads))
                if (pending === plea) stage = Stage.Review(plea, looks)
            } catch (_: IOException) {
                if (pending === plea) stage = Stage.Problem("Spectra can’t reach Solana to check this transaction.", retry = true)
            }
        }
    }

    private fun recheck(shown: Stage.Review, owner: String) {
        val plea = shown.plea
        if (pending !== plea) return
        stage = Stage.Checking
        scope.launch {
            try {
                val checks = dapps.check(owner, plea.payloads)
                if (shown.looks.zip(checks).any { (look, now) -> look.check.worsens(now) }) {
                    val looks = looks(checks)
                    if (pending === plea) stage = Stage.Review(plea, looks, changed = true)
                } else if (session()?.address == owner && claim(plea)) sign(plea, owner)
            } catch (_: IOException) {
                if (pending === plea) stage = Stage.Problem("Spectra can’t reach Solana to check this transaction.", retry = true)
            }
        }
    }

    private suspend fun looks(checks: List<DappCheck>): List<Look> {
        val infos = try {
            prices.tokens(checks.flatMap { it.tokens.keys }.distinct() + Holding.SOL_MINT)
        } catch (_: IOException) {
            emptyMap()
        }
        return checks.map { look(it, infos) }
    }

    private fun look(check: DappCheck, infos: Map<String, TokenInfo>): Look {
        val changes = buildList {
            if (check.sol != 0L) add(Change(Holding.sol(BigInteger.valueOf(check.sol).abs(), infos[Holding.SOL_MINT]), BigInteger.valueOf(check.sol)))
            if (check.staked != 0L) add(Change(staked(BigInteger.valueOf(check.staked).abs(), infos[Holding.SOL_MINT]), BigInteger.valueOf(check.staked)))
            check.tokens.forEach { (mint, amount) -> add(Change(Holding(mint, Programs.TOKEN, check.decimals[mint] ?: 0, amount.abs(), info = infos[mint]), amount)) }
        }
        return Look(check, changes, ProgramNames.shown(check.envelope.programs))
    }

    private fun staked(lamports: BigInteger, sol: TokenInfo?) =
        Holding(Programs.STAKE, Programs.SYSTEM, Holding.SOL_DECIMALS, lamports, info = TokenInfo("Staked with a validator", "Staked SOL", sol?.price, null, verified = true))

    private fun read(plea: Plea.EtherMessage, owner: String) {
        val text = Messages.text(plea.payload)
        val domain = text?.let(EthereumMessage::signInDomain)
        val signed = text?.let(EthereumMessage::signInAddress)?.takeIf { domain != null }
        val warning = when {
            domain != null && domain.substringBefore(':').removePrefix("www.") != plea.dapp.host -> "This sign-in is for $domain, but the app says it’s ${plea.dapp.host ?: "unknown"}. Don’t sign if you didn’t start this."
            signed != null && !signed.equals(owner, ignoreCase = true) -> "This sign-in is for a different wallet."
            text == null -> "This message isn’t readable text. Only sign it if you trust the app."
            else -> null
        }
        stage = Stage.Message(plea, text, Messages.hex(plea.payload), domain, warning)
    }

    private fun review(plea: Plea.EtherCall, owner: String) {
        val client = ethereum ?: return fail(plea, EtherAnswer.Invalid("Ethereum isn’t available."), "Spectra can’t use Ethereum here.")
        stage = Stage.Checking
        scope.launch {
            try {
                val site = client.site(owner, plea.call, plea.gas)
                val changes = site.effects.changes.entries.sortedBy { it.value.signum() }.map { (contract, amount) -> Change(holding(contract, amount, site, client), amount) }
                val allowed = site.effects.allowed.map { Allowed(it.spender, describe(it, site)) }
                if (pending === plea) stage = Stage.EtherReview(plea, site, changes, allowed)
            } catch (refused: EthereumRefused) {
                val reason = refused.refusal.explain()
                if (pending === plea) fail(plea, EtherAnswer.NotSent(reason), "$reason Nothing left your wallet.")
            } catch (_: IOException) {
                if (pending === plea) stage = Stage.Problem("Spectra can’t reach Ethereum to check this transaction.", retry = true)
            }
        }
    }

    private fun holding(contract: String, amount: BigInteger, site: SiteCall, client: EthereumClient): Holding {
        val coin = site.coins[contract]
        val asset = if (contract == EthereumEffects.ETH) EthereumAsset.Eth else coin?.known
        if (asset != null) return Holding.eth(asset, amount.abs(), client.test, etherPrice(asset))
        val name = coin?.symbol ?: Address.short(EthereumAddress.checksum(contract))
        return Holding(contract, "", coin?.decimals ?: 0, amount.abs(), info = TokenInfo("Token on Ethereum", name, null, null, verified = false), chain = Chain.Ethereum)
    }

    private fun describe(allowance: Allowance, site: SiteCall): String {
        val coin = site.coins[allowance.contract]
        val name = coin?.symbol ?: Address.short(EthereumAddress.checksum(allowance.contract))
        val amount = allowance.amount
        return when {
            allowance.piece -> "one of your NFTs from $name"
            amount == null -> "every NFT you have from $name"
            allowance.unlimited || coin == null -> "all your $name"
            else -> "up to ${Format.amount(amount, coin.decimals)} $name"
        }
    }

    private fun review(plea: Plea.EtherTyped) {
        val client = ethereum ?: return fail(plea, EtherAnswer.Invalid("Ethereum isn’t available."), "Spectra can’t use Ethereum here.")
        val chain = plea.data.chainId
        if (chain != null && chain != BigInteger.valueOf(client.chainId)) return fail(plea, EtherAnswer.Invalid("This message is for another network."), "This message is for another network, so Spectra refused to sign it.")
        (plea.data.risk as? TypedRisk.Payment)?.let { return pay(plea, it, client) }
        val spending = plea.data.risk as? TypedRisk.Spending
        if (spending == null) {
            stage = Stage.EtherTyped(plea, "", null)
            return
        }
        stage = Stage.Checking
        scope.launch {
            try {
                val spender = spending.spender
                val person = spender == null || client.person(spender)
                val coins = spending.tokens.take(MOST_TOKENS).map { client.coin(it) }
                val names = coins.joinToString(", ") { it.symbol }.ifEmpty { "tokens" }
                val amount = spending.amount
                val single = coins.singleOrNull()
                val what = if (spending.unlimited) "all your $names" else if (single != null && amount != null) "up to ${Format.amount(amount, single.decimals)} $names" else "the $names listed below"
                if (pending === plea) stage = Stage.EtherTyped(plea, what, if (person) "Spectra blocked this. It would let a private wallet, not an app, take your tokens. Fake sites steal this way." else null)
            } catch (_: IOException) {
                if (pending === plea) stage = Stage.Problem("Spectra can’t reach Ethereum to check this message.", retry = true)
            }
        }
    }

    private fun pay(plea: Plea.EtherTyped, payment: TypedRisk.Payment, client: EthereumClient) {
        stage = Stage.Checking
        scope.launch {
            try {
                val coin = client.coin(payment.token)
                if (pending === plea) stage = Stage.EtherTyped(plea, "${Format.amount(payment.amount, coin.decimals)} ${coin.symbol}", null)
            } catch (_: IOException) {
                if (pending === plea) stage = Stage.Problem("Spectra can’t reach Ethereum to check this message.", retry = true)
            }
        }
    }

    fun retry() {
        when (val plea = pending) {
            is Plea.Sign -> check(plea)
            is Plea.Ether -> handle()
            else -> Unit
        }
    }

    fun approve(shown: Stage = stage) {
        val owner = session()?.address ?: return
        if (shown !== stage) return
        if (pending?.let(::owned) == false) return handle()
        when (shown) {
            is Stage.Connect -> if (claim(shown.plea)) {
                shown.plea.approve(owner)
                finish("Connected. Go back to ${shown.plea.dapp.name} to continue.")
            }
            is Stage.Guarding -> if (claim(shown.plea)) {
                shown.plea.approve()
                finish("Changed.")
            }
            is Stage.Review -> if (shown.allowed) recheck(shown, owner)
            is Stage.EtherReview -> if (!shown.blocked && claim(shown.plea)) send(shown)
            is Stage.EtherTyped -> if (shown.blocked == null && claim(shown.plea)) signEther(shown.plea, shown.plea.data.digest)
            is Stage.Message -> if (claim(shown.plea)) when (val plea = shown.plea) {
                is Plea.Message -> signMessages(plea)
                is Plea.EtherMessage -> signEther(plea, EthereumMessage.digest(plea.payload))
                else -> Unit
            }
            else -> Unit
        }
    }

    private fun owned(plea: Plea): Boolean = when (plea) {
        is Plea.Connect, is Plea.Guarding -> true
        is Plea.Sign -> session()?.address in plea.accounts
        is Plea.Message -> session()?.address in plea.accounts
        is Plea.Ether -> plea.account.equals(session()?.ethereum, ignoreCase = true)
    }

    fun reject() {
        val plea = pending ?: return dismiss()
        pending = null
        refuse(plea)
        finish(if (plea is Plea.Connect) "Not connected. ${plea.dapp.name} can’t see your wallet." else "Rejected. Nothing was signed.")
    }

    fun cancel() {
        pending?.let(::refuse)
        pending = null
        if (inApp) stage = Stage.Idle
    }

    fun dismiss() {
        if (inApp && pending == null) stage = Stage.Idle
    }

    private fun finish(text: String) {
        stage = if (inApp) Stage.Idle else Stage.Done(text)
    }

    private fun claim(plea: Plea): Boolean {
        if (pending !== plea) return false
        pending = null
        claimed()
        return true
    }

    private fun sign(plea: Plea.Sign, owner: String) {
        val secret = session()?.secret?.copy() ?: return
        val options = plea.send
        stage = if (options != null) Stage.Sending else Stage.Checking
        scope.launch {
            val signed = withContext(Dispatchers.Default) {
                val key = secret.privateKey().also { secret.wipe() }
                try {
                    plea.payloads.map { requireNotNull(Envelope.read(it)).sign(owner, key) }
                } finally {
                    key.fill(0)
                }
            }
            if (options == null) {
                plea.answer(SignAnswer.Signed(signed))
                finish("Signed. Go back to ${plea.dapp.name} to continue.")
                return@launch
            }
            val sent = arrayOfNulls<ByteArray>(signed.size)
            var trouble: String? = null
            for ((index, transaction) in signed.withIndex()) {
                try {
                    val signature = dapps.send(transaction, options.skipPreflight, options.minContextSlot, options.commitment)
                    sent[index] = Base58.decode(signature)
                    if (options.waitBetween && index < signed.lastIndex && dapps.settle(signature) != SendResult.Confirmed) {
                        trouble = "An earlier transaction didn’t go through, so Spectra stopped."
                        break
                    }
                } catch (failure: RpcFailure) {
                    trouble = "Solana rejected it: ${failure.message.orEmpty().take(140)}"
                    break
                } catch (_: IOException) {
                    trouble = "Spectra can’t reach Solana right now."
                    break
                }
            }
            if (trouble == null) {
                plea.answer(SignAnswer.Sent(sent.map { requireNotNull(it) }))
                finish("Sent. Go back to ${plea.dapp.name} to see it.")
            } else {
                plea.answer(SignAnswer.NotSent(sent.toList()))
                stage = Stage.Problem(trouble)
            }
        }
    }

    private fun signMessages(plea: Plea.Message) {
        val secret = session()?.secret?.copy() ?: return
        stage = Stage.Checking
        scope.launch {
            val signed = withContext(Dispatchers.Default) {
                val key = secret.privateKey().also { secret.wipe() }
                try {
                    plea.payloads.map { Messages.sign(it, key) }
                } finally {
                    key.fill(0)
                }
            }
            plea.answer(SignAnswer.Signed(signed))
            finish("Signed. Go back to ${plea.dapp.name} to continue.")
        }
    }

    private fun send(shown: Stage.EtherReview) {
        val plea = shown.plea
        val client = ethereum ?: return
        val secret = session()?.secret?.copy() ?: return
        stage = Stage.Sending
        scope.launch {
            val key = withContext(Dispatchers.Default) { secret.ethereumKey().also { secret.wipe() } }
            val trouble = try {
                val sent = client.submit(shown.site, key)
                plea.answer(EtherAnswer.Done(sent.hash))
                null
            } catch (refused: EthereumRefused) {
                refused.refusal.explain()
            } catch (_: IOException) {
                "Spectra can’t reach Ethereum right now."
            } finally {
                key.fill(0)
            }
            if (trouble == null) return@launch finish("Sent. Go back to ${plea.dapp.name} to see it.")
            plea.answer(EtherAnswer.NotSent(trouble))
            stage = Stage.Problem("$trouble Nothing left your wallet.")
        }
    }

    private fun signEther(plea: Plea.Ether, digest: ByteArray) {
        val secret = session()?.secret?.copy() ?: return
        stage = Stage.Checking
        scope.launch {
            val signature = withContext(Dispatchers.Default) {
                val key = secret.ethereumKey().also { secret.wipe() }
                try {
                    EthereumMessage.sign(digest, key)
                } finally {
                    key.fill(0)
                }
            }
            plea.answer(EtherAnswer.Done(signature))
            finish("Signed. Go back to ${plea.dapp.name} to continue.")
        }
    }

    private fun fail(plea: Plea.Ether, answer: EtherAnswer, text: String) {
        if (pending === plea) pending = null
        plea.answer(answer)
        stage = Stage.Problem(text)
    }

    fun fail(plea: Plea, answer: SignAnswer, text: String) {
        if (pending === plea) pending = null
        when (plea) {
            is Plea.Connect -> plea.decline()
            is Plea.Guarding -> plea.decline()
            is Plea.Sign -> plea.answer(answer)
            is Plea.Message -> plea.answer(answer)
            is Plea.Ether -> plea.answer(EtherAnswer.Declined)
        }
        stage = Stage.Problem(text)
    }

    private fun refuse(plea: Plea) = when (plea) {
        is Plea.Connect -> plea.decline()
        is Plea.Guarding -> plea.decline()
        is Plea.Sign -> plea.answer(SignAnswer.Declined)
        is Plea.Message -> plea.answer(SignAnswer.Declined)
        is Plea.Ether -> plea.answer(EtherAnswer.Declined)
    }

    private fun loadIcon(shown: Dapp) {
        val url = shown.icon
        if (url == null) {
            iconFor = null
            icon = null
            return
        }
        if (iconFor == url) return
        iconFor = url
        icon = null
        scope.launch {
            val picture = try {
                http.bytes(url, ICON_BYTES).let { bytes -> withContext(Dispatchers.Default) { picture(bytes) } }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            if (iconFor == url) icon = picture
        }
    }

    private fun picture(bytes: ByteArray): ImageBitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        val scale = ICON_SIZE.toFloat() / maxOf(info.size.width, info.size.height, ICON_SIZE)
        decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.asImageBitmap()

    private companion object {
        const val ICON_BYTES = 300_000
        const val ICON_SIZE = 128
        const val MOST_TOKENS = 5
    }
}
