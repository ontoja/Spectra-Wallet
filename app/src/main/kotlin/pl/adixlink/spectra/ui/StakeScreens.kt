package pl.adixlink.spectra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.SendStage
import pl.adixlink.spectra.StakeFlow
import pl.adixlink.spectra.StakeKind
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.StakeAccount
import pl.adixlink.spectra.core.StakeMove
import pl.adixlink.spectra.core.StakeState
import pl.adixlink.spectra.core.Validator
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale

private val ONE: BigInteger = BigInteger.TEN.pow(Holding.SOL_DECIMALS)

private fun sol(lamports: Long) = "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"

private fun about(lamports: Long) = "${Format.amount(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"

private fun usd(lamports: Long, price: Double?): String? = price?.let { Format.usd(lamports / 1e9 * it) }

internal fun rate(yearly: Double) = Format.percent(yearly * 100).removePrefix("+")

internal fun span(millis: Long): String {
    val minutes = millis / 60_000
    val (count, unit) = when {
        minutes < 90 -> maxOf(minutes, 1) to "minute"
        minutes < 48 * 60 -> (minutes + 30) / 60 to "hour"
        else -> (minutes + 720) / 1440 to "day"
    }
    return "$count $unit${if (count == 1L) "" else "s"}"
}

private fun compact(lamports: Long): String {
    val sol = lamports / 1e9
    return when {
        sol >= 1_000_000 -> "%.1fM".format(Locale.US, sol / 1_000_000)
        sol >= 1_000 -> "%.0fK".format(Locale.US, sol / 1_000)
        else -> "%.0f".format(Locale.US, sol)
    }
}

private fun Validator.terms() = "$fee% of rewards"

@Composable
internal fun Fresh(flow: StakeFlow) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(flow) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { flow.keepFresh() }
    }
}

private fun StakeFlow.name(account: StakeAccount): String? = account.vote?.let { validators?.all?.get(it)?.label ?: Address.short(it) }

private fun StakeFlow.status(account: StakeAccount): String {
    val left = epoch?.left?.let(::span)
    return when (account.state) {
        StakeState.Activating -> "Starts earning ${left?.let { "in about $it" } ?: "next epoch"}"
        StakeState.Active -> if (account.vote?.let { validators?.all?.get(it) }?.online == false) "Not earning, the validator is offline" else "Earning"
        StakeState.Deactivating -> "Unstaking, ready ${left?.let { "in about $it" } ?: "next epoch"}"
        StakeState.Inactive, StakeState.Idle -> "Ready to withdraw"
    }
}

private val StakeAccount.idle: Boolean get() = state == StakeState.Inactive || state == StakeState.Idle

@Composable
internal fun SolStakes(model: AppModel, flow: StakeFlow) {
    val stakes = flow.positions.orEmpty()
    if (stakes.isEmpty()) return
    val price = model.feed?.holding(Holding.SOL)?.price
    Column {
        Gap(26)
        Label("Your stakes", Modifier.padding(start = 4.dp), Type.Section)
        Gap(2)
        stakes.forEach { account ->
            StakeRow(
                flow.name(account) ?: "No validator",
                flow.status(account),
                if (model.hidden) HIDDEN else about(account.lamports),
                usd(account.lamports, price)?.takeIf { !model.hidden },
                urgent = account.idle,
                mark = { AddressMark(account.vote ?: account.address, 46) },
            ) { model.openStakeAccount(account) }
        }
    }
}

@Composable
internal fun PoolFacts(flow: StakeFlow, held: Holding, hidden: Boolean) {
    flow.yearly(StakeKind.Liquid)?.let { Fact("Staking rate", "${rate(it)} a year", Tone.Up) }
    val worth = flow.pool?.lamports(held.amount)?.toLong() ?: return
    if (worth > 0) Fact("Worth in SOL", if (hidden) HIDDEN else about(worth)) else flow.pool?.let { Fact("1 JitoSOL", about(it.lamports(ONE).toLong())) }
}

@Composable
internal fun StakeRow(name: String, status: String, amount: String, worth: String?, urgent: Boolean = false, enabled: Boolean = true, mark: @Composable () -> Unit, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().press(enabled, onClick = onClick).defaultMinSize(minHeight = 72.dp).padding(vertical = 10.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    mark()
    Column(Modifier.weight(1f)) {
        BasicText(name, style = Type.Strong.copy(fontSize = 17.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Label(status, style = Type.Small, color = if (urgent) Tone.Accent else Tone.Mute)
    }
    Column(horizontalAlignment = Alignment.End) {
        Label(amount, style = Type.Strong)
        if (worth != null) Label(worth, style = Type.Small)
    }
}

@Composable
fun StakeScreen(model: AppModel, address: String) = Page {
    val flow = model.earning ?: return@Page
    val account = flow.positions?.firstOrNull { it.address == address }
    val price = model.feed?.holding(Holding.SOL)?.price
    val epoch = flow.epoch
    Fresh(flow)
    TopBar("Your stake", model::back)
    if (account == null) return@Page Label(if (flow.positions == null) "Loading" else "This stake is closed.", Modifier.padding(top = 16.dp), color = Tone.Mute)
    val name = flow.name(account)
    val validator = account.vote?.let { flow.validators?.all?.get(it) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(24)
        AddressMark(account.vote ?: account.address, 56)
        Gap(16)
        BasicText(
            if (model.hidden) HIDDEN else about(account.lamports),
            style = Type.Total,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(24.sp, Type.Total.fontSize, 1.sp),
        )
        Label(if (model.hidden) " " else usd(account.lamports, price) ?: " ", style = Type.Body.copy(fontSize = 18.sp), color = Tone.Mute)
        Gap(22)
        Details {
            Fact("Status", flow.status(account), if (account.state == StakeState.Active && validator?.online != false) Tone.Up else if (account.idle) Tone.Accent else Tone.Ink)
            if (name != null) Fact("Validator", name)
            if (validator != null) Fact("Validator keeps", validator.terms())
            flow.yearly(account)?.let { Fact("Rate", "${rate(it)} a year") }
            flow.rewards[account.address]?.takeIf { it > 0 }?.let { Fact("Last reward", if (model.hidden) HIDDEN else "+${about(it)}", Tone.Up) }
            Fact("Stake account", Address.short(account.address))
        }
        Gap(4)
        ExplorerLink("Solscan", "https://solscan.io/account/${account.address}" + if (model.testNetwork) "?cluster=devnet" else "")
        Gap(8)
    }
    Label(
        flow.problem ?: when (account.state) {
            StakeState.Activating, StakeState.Active -> "Unstaking takes ${epoch?.let { "about ${span(it.left)}" } ?: "until the epoch ends"}. Then you withdraw the SOL here."
            StakeState.Deactivating -> "It unlocks when this epoch ends. Then you withdraw the SOL here."
            StakeState.Inactive, StakeState.Idle -> "This SOL no longer earns. Withdraw it to your wallet."
        },
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Type.Small,
        if (flow.problem != null) Tone.Down else Tone.Mute,
        TextAlign.Center,
    )
    Gap(14)
    Pill(
        if (flow.checking == address) "Checking" else if (account.idle) "Withdraw" else if (account.state == StakeState.Deactivating) "Unstaking" else "Unstake",
        { model.releaseStake(account) },
        enabled = flow.checking == null && account.state != StakeState.Deactivating,
    )
}

@Composable
fun StakeAmountScreen(model: AppModel) = Page {
    val flow = model.earning ?: return@Page
    val price = model.feed?.holding(Holding.SOL)?.price
    val native = flow.kind == StakeKind.Native
    val short = flow.amount > flow.available
    val small = flow.amount in 1 until flow.smallest
    val yearly = flow.yearly
    Fresh(flow)
    TopBar(if (native) "Stake SOL" else "Stake for JitoSOL", model::back)
    Gap(12)
    if (native) ChosenValidator(flow.validator, flow.offline, model::openValidators)
    else ChosenWay({ JitoMark(40) }, "Jito", flow.pool?.let { "1 JitoSOL = ${Format.amount(it.lamports(ONE), Holding.SOL_DECIMALS)} SOL" } ?: if (flow.offline) "No connection" else "Loading")
    AmountEntry(
        text = "${flow.typed} SOL",
        worth = usd(flow.amount, price),
        over = short,
        part = flow.part,
        free = if (model.hidden) " " else "${about(flow.available)} available to stake",
        point = true,
        note = flow.problem ?: if (flow.offline) "Can’t reach Solana. Spectra keeps trying." else null,
        quiet = when {
            yearly != null && flow.amount > 0 -> "Earns about ${about(BigDecimal(flow.amount).multiply(BigDecimal(yearly)).toLong())} a year, at ${rate(yearly)}."
            else -> "Spectra leaves 0.015 SOL in your wallet for fees."
        },
        onShare = flow::share,
        onMax = flow::useMax,
        onKey = flow::press,
        onErase = flow::erase,
    )
    Gap(8)
    Pill(
        when {
            flow.checking != null -> "Checking"
            flow.stage == SendStage.Sending -> "Sending"
            !flow.ready -> if (flow.offline) "No connection" else "Loading"
            flow.amount == 0L -> "Enter an amount"
            short -> "Not enough SOL"
            small -> "At least ${sol(flow.smallest)}"
            else -> "Review stake"
        },
        model::reviewStake,
        enabled = flow.ready && flow.checking == null && flow.stage != SendStage.Sending && flow.amount > 0 && !short && !small,
    )
}

@Composable
private fun JitoMark(size: Int) = Mark("J", size)

@Composable
private fun ChosenWay(mark: @Composable () -> Unit, title: String, text: String, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().press(onClick != null) { onClick?.invoke() }.panel(TileShape).height(68.dp).padding(horizontal = 14.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    mark()
    Column(Modifier.weight(1f)) {
        BasicText(title, style = Type.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(text, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (onClick != null) Label("Change", style = Type.Strong.copy(fontSize = 15.sp), color = Tone.Accent)
}

@Composable
private fun ChosenValidator(validator: Validator?, offline: Boolean, onClick: () -> Unit) =
    if (validator != null) ChosenWay({ AddressMark(validator.vote, 40) }, validator.label, "Validator, keeps ${validator.terms()}", onClick)
    else Row(Modifier.fillMaxWidth().panel(TileShape).height(68.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(if (offline) "Validators aren’t available right now" else "Loading validators", color = Tone.Mute)
    }

@Composable
fun PickValidatorScreen(model: AppModel) = Page {
    val flow = model.earning ?: return@Page
    val known = flow.validators
    var typed by remember { mutableStateOf("") }
    val pasted = Address.read(typed)?.let { known?.all?.get(it) }
    TopBar("Validator", model::back)
    Gap(8)
    Field(typed, { typed = it.trim().take(60) }, "Paste a vote account address")
    if (typed.length > 31 && pasted == null) Label("No validator has this vote account.", Modifier.padding(start = 18.dp, top = 8.dp), Type.Small, Tone.Down)
    Gap(12)
    if (known == null) return@Page Label("Loading validators", color = Tone.Mute)
    LazyColumn(Modifier.weight(1f)) {
        if (pasted != null) item { ValidatorRow(pasted, known.yearly(pasted), pasted.vote == flow.validator?.vote) { model.pickValidator(pasted) } }
        else {
            item { Label("These charge low fees, vote reliably and aren’t among the largest, so your stake helps keep Solana spread out.", Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), Type.Small) }
            items(known.suggested, key = { it.vote }) { one -> ValidatorRow(one, known.yearly(one), one.vote == flow.validator?.vote) { model.pickValidator(one) } }
        }
    }
}

@Composable
private fun ValidatorRow(validator: Validator, yearly: Double?, chosen: Boolean, onClick: () -> Unit) =
    PlaceRow({ AddressMark(validator.vote, 40) }, validator.label, if (validator.online) "${validator.fee}% fee, ${compact(validator.stake)} SOL staked" else "Offline, your stake wouldn’t earn", yearly, chosen, validator.online, onClick)

@Composable
private fun PlaceRow(mark: @Composable () -> Unit, name: String, text: String, yearly: Double?, chosen: Boolean, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.padding(vertical = 4.dp).fillMaxWidth().press(enabled, onClick = onClick).frost(enabled, 18.dp, 0.5f).clip(TileShape).background(if (chosen) Tone.Glass else Tone.Surface).height(72.dp).padding(horizontal = 14.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    mark()
    Column(Modifier.weight(1f)) {
        BasicText(name, style = Type.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(text, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (yearly != null && enabled) Label(rate(yearly), style = Type.Strong, color = if (chosen) Tone.Accent else Tone.Up)
    if (chosen) Glyph(Icons.Check, 20.dp, Tone.Accent, "Chosen")
}

@Composable
private fun Mark(letter: String, size: Int = 40) = Box(Modifier.size(size.dp).clip(CircleShape).background(if (letter == "S") Tone.Accent else Tone.Glass), Alignment.Center) {
    Label(letter, style = Type.Strong.copy(fontSize = (size * 0.4f).sp, lineHeight = (size * 0.5f).sp), color = if (letter == "S") Tone.OnAccent else Tone.Accent)
}

@Composable
private fun StakeMark(vote: String?, size: Int = 40) = if (vote != null) AddressMark(vote, size) else Box(Modifier.size(size.dp).clip(CircleShape).background(Tone.Glass), Alignment.Center) { Glyph(Icons.Earn, (size * 0.45f).dp, Tone.Accent) }

@Composable
fun ReviewStakeScreen(model: AppModel) = Page {
    val flow = model.earning ?: return@Page
    val plan = flow.plan ?: return@Page
    val price = model.feed?.holding(Holding.SOL)?.price
    val epoch = flow.epoch
    val amount = sol(plan.amount)
    val validator = plan.validator
    val name = validator?.label ?: "a validator"
    val soon = epoch?.let { "In about ${span(it.left)}" } ?: "When this epoch ends"
    val vote = validator?.vote ?: flow.positions?.firstOrNull { it.address == plan.account }?.vote
    val yearly = when (plan.move) {
        StakeMove.Deposit -> epoch?.let { flow.pool?.yearly(it) }
        StakeMove.Delegate -> validator?.let { flow.validators?.yearly(it) }
        StakeMove.Deactivate, StakeMove.Withdraw -> null
    }
    TopBar(
        when (plan.move) {
            StakeMove.Deposit, StakeMove.Delegate -> "Review stake"
            StakeMove.Deactivate -> "Review unstake"
            StakeMove.Withdraw -> "Review withdrawal"
        },
        model::back,
    )
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(24)
        when (plan.move) {
            StakeMove.Deposit -> Hero("Stake for JitoSOL", amount, usd(plan.amount, price), { Mark("S", 44) }, { Mark("J", 44) })
            StakeMove.Delegate -> Hero("Stake with $name", amount, usd(plan.amount, price), { Mark("S", 44) }, { StakeMark(vote, 44) })
            StakeMove.Deactivate -> Hero("Unstake from $name", amount, usd(plan.amount, price), { StakeMark(vote, 44) }, { StakeMark(null, 44) })
            StakeMove.Withdraw -> Hero("Withdraw to your wallet", amount, usd(plan.amount, price), { StakeMark(null, 44) }, { Mark("S", 44) })
        }
        Gap(24)
        Details {
            when (plan.move) {
                StakeMove.Deposit -> {
                    Fact("You pay", Format.MINUS + amount)
                    Fact("You get", "+${Format.exact(plan.arrives, Holding.SOL_DECIMALS)} JitoSOL", Tone.Up)
                }
                StakeMove.Delegate -> {
                    Fact("Leaves your wallet", Format.MINUS + sol(plan.amount + plan.deposit))
                    Fact("Goes to", "Your stake account")
                    Fact("Who can unstake it", "Only you")
                }
                StakeMove.Deactivate -> {
                    Fact("Stops earning", epoch?.let { "In about ${span(it.left)}" } ?: "When this epoch ends")
                    Fact("Then", "Waits in your stake account")
                }
                StakeMove.Withdraw -> {
                    Fact("Leaves", "Your stake account")
                    Fact("Arrives in your wallet", "+$amount", Tone.Up)
                }
            }
        }
        Gap(8)
        Column(Modifier.fillMaxWidth().panel(CardShape).padding(18.dp)) {
            Label("What happens next", style = Type.Strong)
            Gap(14)
            when (plan.move) {
                StakeMove.Deposit -> {
                    Moment("Now", "You get JitoSOL at today’s rate.", first = true)
                    Moment("Every epoch", "Each JitoSOL becomes worth more SOL${yearly?.let { ", about ${rate(it)} a year" }.orEmpty()}.")
                    Moment("Whenever you want", "Swap JitoSOL back to SOL in seconds.", last = true)
                }
                StakeMove.Delegate -> {
                    Moment("Now", "Your SOL moves to a stake account that only you control.", first = true)
                    Moment(soon, "It starts earning${yearly?.let { ", about ${rate(it)} a year" }.orEmpty()}.")
                    Moment("Whenever you want", "Unstaking takes ${epoch?.let { "up to ${span(it.length)}" } ?: "a few days"}, then you withdraw.", last = true)
                }
                StakeMove.Deactivate -> {
                    Moment("Now", "Unstaking starts.", first = true)
                    Moment(soon, "It stops earning and unlocks.")
                    Moment("After that", "Withdraw it to your wallet from the SOL page.", last = true)
                }
                StakeMove.Withdraw -> Moment("Now", "The SOL lands in your wallet and the stake account closes.", first = true, last = true)
            }
        }
        Gap(8)
        Details {
            when (plan.move) {
                StakeMove.Deposit -> if (plan.deposit > 0) Fact("Opens your JitoSOL account", sol(plan.deposit))
                StakeMove.Delegate -> {
                    if (validator != null) Fact("Validator keeps", validator.terms())
                    Fact("Deposit you get back", sol(plan.deposit))
                }
                StakeMove.Deactivate, StakeMove.Withdraw -> Unit
            }
            Fact("Network fee", sol(plan.fee))
            Fact("SOL left in your wallet", sol(plan.solLeft))
        }
        Gap(16)
    }
    Label(
        when (plan.move) {
            StakeMove.Deposit -> "Simulated on the current state of Solana. If the rate moves by more than 0.1%, nothing is staked."
            StakeMove.Delegate -> "Simulated on the current state of Solana. The validator can’t move or spend your SOL."
            StakeMove.Deactivate -> "Simulated on the current state of Solana. Your SOL stays yours the whole time."
            StakeMove.Withdraw -> "Simulated on the current state of Solana."
        },
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        Type.Small,
        align = TextAlign.Center,
    )
    Gap(16)
    HoldButton(
        when (plan.move) {
            StakeMove.Deposit, StakeMove.Delegate -> "Hold to stake"
            StakeMove.Deactivate -> "Hold to unstake"
            StakeMove.Withdraw -> "Hold to withdraw"
        },
        onDone = model::confirmStake,
    )
}

@Composable
fun StakeResultScreen(model: AppModel) = Page {
    val flow = model.earning ?: return@Page
    val plan = remember { flow.plan } ?: return@Page
    var seen by remember { mutableStateOf(flow.stage) }
    val stage = flow.stage ?: seen
    SideEffect { flow.stage?.let { seen = it } }
    val amount = sol(plan.amount)
    val token = "${Format.amount(plan.arrives, Holding.SOL_DECIMALS)} JitoSOL"
    val soon = flow.epoch?.let { ", in about ${span(it.left)}" }.orEmpty()
    val (doing, done, failed) = when (plan.move) {
        StakeMove.Deposit -> Triple("Staking" to "$amount for about $token. It usually takes a few seconds.", "Staked" to "$token is in your wallet and earning.", "Not staked")
        StakeMove.Delegate -> Triple(
            "Staking" to "$amount with ${plan.validator?.label ?: "a validator"}. It usually takes a few seconds.",
            "Staked" to "$amount starts earning when the next epoch begins$soon.",
            "Not staked",
        )
        StakeMove.Deactivate -> Triple("Unstaking" to "$amount. It usually takes a few seconds.", "Unstake started" to "$amount stops earning when this epoch ends$soon. Then you can withdraw it from the SOL page.", "Not unstaked")
        StakeMove.Withdraw -> Triple("Withdrawing" to "$amount is on its way to your wallet.", "Withdrawn" to "$amount is back in your wallet.", "Not withdrawn")
    }
    Result(stage, doing, done, failed, "The connection dropped while sending this. Check your activity before you try again.")
    if (Glassy.on) ResultButtons(stage, null, model::back) else Pill("Done", model::back)
}
