package pl.adixlink.spectra.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.EtherStakeFlow
import pl.adixlink.spectra.SendStage
import pl.adixlink.spectra.complaint
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.EntryKind
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumMove
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.eth
import java.math.BigDecimal
import java.math.BigInteger

private fun steth(wei: BigInteger) = "${Format.close(wei, Holding.ETH_DECIMALS)} stETH"

private fun about(wei: BigInteger) = "${Format.amount(wei, Holding.ETH_DECIMALS)} ETH"

internal fun ether(wei: BigInteger): Double = BigDecimal(wei, Holding.ETH_DECIMALS).toDouble()

private fun usd(wei: BigInteger, price: Double?): String? = price?.let { Format.usd(ether(wei) * it) }

@Composable
private fun Coin(asset: EthereumAsset, size: Int = 44) = CoinMark(Holding.eth(asset, BigInteger.ZERO, test = false), size)

@Composable
fun EthereumSendScreen(model: AppModel) = Page {
    val flow = model.ethereumSending ?: return@Page
    val recipient = flow.recipient
    val sent = model.feed?.ethereumEntries.orEmpty().filter { it.kind == EntryKind.Sent }.mapNotNull { it.other }.distinct()
    SideBar("Send ${flow.holding.symbol}", model::back)
    RecipientPage(
        text = flow.to,
        recipient = recipient,
        coin = Holding.eth(EthereumAsset.Eth, BigInteger.ZERO, model.testNetwork),
        recent = sent.take(6),
        description = "Ethereum address",
        note = when {
            flow.problem != null -> flow.problem
            flow.to.isEmpty() -> null
            recipient == null -> flow.target.complaint("This isn’t an Ethereum address.")
            recipient in sent -> "You sent to this address before."
            else -> "Check the whole address, and that the other side expects ${flow.holding.symbol} on Ethereum."
        },
        problem = flow.problem != null,
        busy = flow.checking,
        onChange = { flow.address(it) },
        onScan = model::openScan,
        read = flow::read,
        onRecent = { address ->
            flow.address(address)
            model.continueEthereum()
        },
        onContinue = model::continueEthereum,
        hint = if (recipient in sent) null else "Make sure the other side expects ${flow.holding.symbol} on Ethereum.",
        at = { model.feed?.sentAt(Chain.Ethereum, it) },
        name = flow.name,
    )
}

@Composable
fun EthereumAmountScreen(model: AppModel) = Page {
    val flow = model.ethereumSending ?: return@Page
    val holding = flow.holding
    val recipient = flow.recipient ?: return@Page
    val over = flow.amount > flow.available
    SideBar("Send", model::back, flow.called) { SpeedButton(model) }
    SendPad(
        input = flow.input,
        coin = holding,
        available = flow.available,
        over = over,
        hidden = model.hidden,
        note = flow.problem,
        quiet = if (flow.broke) "You need a little ETH in this wallet to pay the network fee." else null,
        several = model.feed?.assets.orEmpty().count { it.amount.signum() > 0 } > 1,
        onCoin = model::changeAsset,
        onKey = flow::press,
        onErase = flow::erase,
        onShare = flow::share,
        onMax = flow::useMax,
        onToggle = flow::toggle,
        to = recipient,
        named = flow.name.found,
    )
    Gap(8)
    Pill(
        if (Glassy.on) sendAction(flow.checking, flow.amount, over, holding) else when {
            flow.checking -> "Checking"
            over -> "Not enough ${holding.symbol}"
            flow.amount.signum() == 0 -> "Enter an amount"
            else -> "Review"
        },
        model::reviewEthereum,
        enabled = flow.amount.signum() > 0 && !over && !flow.checking,
    )
}

@Composable
fun EthereumReviewScreen(model: AppModel) = Page {
    val flow = model.ethereumSending ?: return@Page
    val plan = flow.plan ?: return@Page
    val holding = flow.holding
    val to = flow.recipient ?: return@Page
    val price = model.feed?.etherPrice
    val amount = "${Format.close(plan.amount, holding.decimals)} ${holding.symbol}"
    if (Glassy.on) {
        SideBar("Review", model::back)
        val left = if (holding.mint == null) plan.left else holding.amount - plan.amount
        return@Page CalmReview(
            holding,
            holding.usd(plan.amount),
            amount,
            to,
            model.feed?.sentAt(Chain.Ethereum, to) != null,
            flow.pace.label,
            model::openSpeed,
            listOf(
                "Network fee" to cost(price?.let { it * ether(plan.fee) }, eth(plan.fee)),
                "Left in ${holding.name}" to if (model.hidden) HIDDEN else holding.usd(left) ?: "${Format.close(left, holding.decimals)} ${holding.symbol}",
            ),
            if (plan.contract) "This address is a smart contract, not a plain wallet. Make sure it can receive ${holding.symbol}." else null,
            flow.checking,
            model::confirmEthereum,
            flow.problem,
            flow.name.found,
            model.fromComputer,
        )
    }
    SideBar("Review send", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        BigWorth(holding.price?.let { Format.usd(BigDecimal(plan.amount, holding.decimals).toDouble() * it) }, amount)
        ReviewRow("Recipient", recipientLine(to, flow.name.found)) {
            Label(to, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium))
            Gap(6)
            Label(if (model.testNetwork) "On Ethereum’s Hoodi test network." else "On the Ethereum network.", style = Type.Small, color = Tone.Mute)
        }
        Line()
        if (plan.contract) {
            Label("This address is a smart contract, not a plain wallet. Make sure it can receive ${holding.symbol}.", Modifier.padding(vertical = 13.dp), Type.Small, Tone.Down)
            Line()
        }
        ReviewRow("Speed", "${flow.pace.label}, ${flow.pace.note.lowercase()}", description = "Speed, ${flow.pace.label}", onClick = model::openSpeed)
        Line()
        ReviewRow("Network fee", "ETH • " + feeWorth(price?.let { it * ether(plan.fee) }, eth(plan.fee))) {
            Fact("Network fee, about", eth(plan.fee))
            Fact("Never more than", eth(plan.feeAtMost))
            Fact("ETH left in your wallet", if (model.hidden) HIDDEN else eth(plan.left))
        }
        Line()
        ReviewRow("Sending", amount)
        Gap(12)
    }
    Label("Simulated on the current state of Ethereum. You can’t undo a transaction once it’s sent.", Modifier.fillMaxWidth().padding(horizontal = 8.dp), Type.Small, align = TextAlign.Center)
    Gap(12)
    HoldButton(if (flow.checking) "Checking" else "Hold to send", !flow.checking, model::confirmEthereum)
}

@Composable
private fun OnEtherscan(link: String?, stage: SendStage?) {
    val context = LocalContext.current
    if (link == null || stage != SendStage.Sent && stage != SendStage.Unclear) return
    Row(
        Modifier.fillMaxWidth().press { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }.padding(vertical = 12.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        Label("View on Etherscan", style = Type.Body.copy(fontSize = 17.sp), color = Tone.Accent)
        Glyph(Icons.Forward, 16.dp, Tone.Accent)
    }
}

@Composable
fun EthereumResultScreen(model: AppModel) = Page {
    val flow = model.ethereumSending ?: return@Page
    val plan = flow.plan ?: return@Page
    val to = flow.called ?: return@Page
    val what = "${Format.close(plan.amount, flow.holding.decimals)} ${flow.holding.symbol}"
    if (Glassy.on) {
        val short = round(flow.holding.usd(plan.amount) ?: what)
        Result(
            flow.stage,
            doing = "Sending $short" to "$what to $to",
            done = "$short sent" to "$what to $to",
            failed = "Not sent",
            unclear = "$what is still waiting on Ethereum. Check it on Etherscan before you send again.",
            coin = flow.holding,
        )
        return@Page ResultButtons(flow.stage, flow.explorer(), model::back)
    }
    Result(
        flow.stage,
        doing = "Sending" to "$what is on its way to $to. It usually takes under a minute.",
        done = "Sent" to "$what arrived at $to.",
        failed = "Not sent",
        unclear = "$what is still waiting on Ethereum. Check it on Etherscan before you send again.",
    )
    OnEtherscan(flow.explorer(), flow.stage)
    Pill("Back to wallet", model::back)
}

@Composable
internal fun Fresh(flow: EtherStakeFlow) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(flow) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { flow.keepFresh() }
    }
}

private fun EtherStakeFlow.exit(): String = wait?.let { "about ${span(it)} right now" } ?: "days, or weeks when many people leave"

@Composable
internal fun EtherWithdrawals(model: AppModel, flow: EtherStakeFlow) {
    val requests = flow.requests.orEmpty()
    if (requests.isEmpty()) return
    val price = model.feed?.etherPrice
    Column {
        Gap(26)
        Label("Coming back from Lido", Modifier.padding(start = 4.dp), Type.Section)
        Gap(2)
        requests.forEach { request ->
            StakeRow(
                "Lido withdrawal",
                if (flow.checking == request.id) "Checking" else if (request.ready) "Ready to withdraw" else "Unstaking, ready ${flow.waits[request.id]?.let { "in about ${span(it)}" } ?: "when Lido’s queue gets to it"}",
                if (model.hidden) HIDDEN else about(request.amount),
                usd(request.amount, price)?.takeIf { !model.hidden },
                urgent = request.ready,
                enabled = request.ready && flow.checking == null,
                mark = { Coin(EthereumAsset.Eth, 46) },
            ) { model.withdrawEther(request) }
        }
        flow.problem?.let { Label(it, Modifier.padding(start = 4.dp, top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, Tone.Down) }
    }
}

@Composable
fun EtherStakeAmountScreen(model: AppModel) = Page {
    val flow = model.etherEarning ?: return@Page
    val price = model.feed?.etherPrice
    val leaving = flow.leaving
    val unit = if (leaving) "stETH" else "ETH"
    val short = flow.amount > flow.available
    val yearly = flow.yearly
    Fresh(flow)
    TopBar(if (leaving) "Unstake from Lido" else "Stake with Lido", model::back)
    Gap(12)
    Row(Modifier.fillMaxWidth().panel(TileShape).height(68.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Coin(EthereumAsset.Steth, 40)
        Column(Modifier.weight(1f)) {
            Label("Lido", style = Type.Strong)
            Label(if (leaving) "Getting out takes ${flow.exit()}" else "1 ETH gets you 1 stETH", style = Type.Small)
        }
    }
    AmountEntry(
        text = "${flow.input.typed} $unit",
        worth = usd(flow.amount, price),
        over = short,
        part = flow.input.part,
        free = if (model.hidden) " " else "${Format.amount(flow.available, Holding.ETH_DECIMALS)} $unit available to ${if (leaving) "unstake" else "stake"}",
        point = true,
        note = flow.problem ?: if (flow.offline) "Can’t reach Ethereum. Spectra keeps trying." else null,
        quiet = when {
            leaving -> "It stops earning as soon as it joins the queue."
            yearly != null && flow.amount.signum() > 0 -> "Earns about ${about(BigDecimal(flow.amount).multiply(BigDecimal(yearly)).toBigInteger())} a year, at ${rate(yearly)}."
            else -> "Spectra leaves some ETH in your wallet for the fees of getting out."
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
            flow.amount.signum() == 0 -> "Enter an amount"
            short -> "Not enough $unit"
            leaving -> "Review unstake"
            else -> "Review stake"
        },
        model::reviewEtherStake,
        enabled = flow.ready && flow.checking == null && flow.stage != SendStage.Sending && flow.amount.signum() > 0 && !short,
    )
}

@Composable
fun EtherStakeReviewScreen(model: AppModel) = Page {
    val flow = model.etherEarning ?: return@Page
    val plan = flow.plan ?: return@Page
    val price = model.feed?.etherPrice
    val soon = flow.wait?.let { "In about ${span(it)}" } ?: "When Lido’s queue gets to it"
    TopBar(
        when (plan.move) {
            EthereumMove.Unstake -> "Review unstake"
            EthereumMove.Withdraw -> "Review withdrawal"
            else -> "Review stake"
        },
        model::back,
    )
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(24)
        when (plan.move) {
            EthereumMove.Unstake -> Hero("Unstake from Lido", steth(plan.amount), usd(plan.amount, price), { Coin(EthereumAsset.Steth) }, { Coin(EthereumAsset.Eth) })
            EthereumMove.Withdraw -> Hero("Withdraw to your wallet", eth(plan.amount), usd(plan.amount, price), { Coin(EthereumAsset.Steth) }, { Coin(EthereumAsset.Eth) })
            else -> Hero("Stake with Lido", eth(plan.amount), usd(plan.amount, price), { Coin(EthereumAsset.Eth) }, { Coin(EthereumAsset.Steth) })
        }
        Gap(24)
        Details {
            when (plan.move) {
                EthereumMove.Unstake -> {
                    Fact("Leaves your wallet", Format.MINUS + steth(plan.amount))
                    Fact("You can withdraw", "Up to ${eth(plan.amount)}")
                    Fact("Who can withdraw it", "Only you")
                }
                EthereumMove.Withdraw -> Fact("Arrives in your wallet", "+${eth(plan.arrives)}", Tone.Up)
                else -> {
                    Fact("You pay", Format.MINUS + eth(plan.amount))
                    Fact("You get", "+${steth(plan.arrives)}", Tone.Up)
                    Fact("Lido keeps", "10% of rewards")
                }
            }
        }
        Gap(8)
        Column(Modifier.fillMaxWidth().panel(CardShape).padding(18.dp)) {
            Label("What happens next", style = Type.Strong)
            Gap(14)
            when (plan.move) {
                EthereumMove.Unstake -> {
                    Moment("Now", "Your stETH joins Lido’s queue and stops earning. You can’t take it back out.", first = true)
                    Moment(soon, "Lido sets the ETH aside for you.")
                    Moment("After that", "Withdraw it to your wallet from the ETH page.", last = true)
                }
                EthereumMove.Withdraw -> Moment("Now", "The ETH lands in your wallet.", first = true, last = true)
                else -> {
                    Moment("Now", "You get stETH, one for each ETH.", first = true)
                    Moment("Every day", "Your stETH balance grows${flow.yearly?.let { ", about ${rate(it)} a year" }.orEmpty()}.")
                    Moment("Whenever you want", "Unstaking takes ${flow.exit()}, then you withdraw.", last = true)
                }
            }
        }
        Gap(8)
        Details {
            Fact("Network fee, about", eth(plan.fee))
            Fact("Never more than", eth(plan.feeAtMost))
            Fact("ETH left in your wallet", if (model.hidden) HIDDEN else eth(plan.left))
        }
        Gap(16)
    }
    Label(
        if (plan.move == EthereumMove.Stake) "Simulated on the current state of Ethereum. Lido is a smart contract: a bug in it or a penalty for its validators could cost you part of this." else "Simulated on the current state of Ethereum.",
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        Type.Small,
        align = TextAlign.Center,
    )
    Gap(16)
    HoldButton(
        when (plan.move) {
            EthereumMove.Unstake -> "Hold to unstake"
            EthereumMove.Withdraw -> "Hold to withdraw"
            else -> "Hold to stake"
        },
        onDone = model::confirmEtherStake,
    )
}

@Composable
fun EtherStakeResultScreen(model: AppModel) = Page {
    val flow = model.etherEarning ?: return@Page
    val plan = remember { flow.plan } ?: return@Page
    var seen by remember { mutableStateOf(flow.stage) }
    var link by remember { mutableStateOf(flow.explorer()) }
    val stage = flow.stage ?: seen
    SideEffect {
        flow.stage?.let { seen = it }
        flow.explorer()?.let { link = it }
    }
    val (doing, done, failed) = when (plan.move) {
        EthereumMove.Unstake -> Triple("Unstaking" to "${steth(plan.amount)}. It usually takes under a minute.", "Unstake started" to "${eth(plan.amount)} is in Lido’s queue. You can withdraw it from the ETH page when it’s ready.", "Not unstaked")
        EthereumMove.Withdraw -> Triple("Withdrawing" to "${eth(plan.amount)} is on its way to your wallet.", "Withdrawn" to "${eth(plan.amount)} is back in your wallet.", "Not withdrawn")
        else -> Triple("Staking" to "${eth(plan.amount)} with Lido. It usually takes under a minute.", "Staked" to "${steth(plan.arrives)} is in your wallet and earning.", "Not staked")
    }
    Result(stage, doing, done, failed, "It’s still waiting on Ethereum. Check it on Etherscan before you try again.")
    if (Glassy.on) return@Page ResultButtons(stage, link, model::back)
    OnEtherscan(link, stage)
    Pill("Done", model::back)
}
