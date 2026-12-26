package pl.adixlink.spectra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import kotlin.math.abs
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.Screen
import pl.adixlink.spectra.SwapFlow
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Finding
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.RiskLevel
import pl.adixlink.spectra.core.Sign
import pl.adixlink.spectra.core.SwapPlan

private val Big = Type.Display.copy(fontSize = 40.sp, lineHeight = 48.sp)

internal fun swapUsd(coin: Holding, raw: BigInteger): String? = coin.price?.let { Format.usd(BigDecimal(raw, coin.decimals).toDouble() * it) }

private fun sol(lamports: Long) = "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"

@Composable
private fun Quoting(flow: SwapFlow, slippage: Int? = null) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(flow, flow.typed, flow.from.id, flow.to.id, slippage) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { flow.keepQuoting() }
    }
}

@Composable
private fun CoinPill(coin: Holding, label: String, onClick: () -> Unit) = Row(
    Modifier.press(onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$label, ${coin.symbol}" }.clip(CircleShape).background(Tone.Raised).height(48.dp).padding(start = 6.dp, end = 12.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterVertically,
) {
    CoinMark(coin, 36)
    Label(coin.symbol, style = Type.Strong.copy(fontSize = 17.sp))
    if (coin.trusted) Box(Modifier.size(16.dp).clip(CircleShape).background(Tone.Accent), Alignment.Center) { Glyph(Icons.Check, 11.dp, Tone.OnAccent) }
    Glyph(Icons.Down, 16.dp, Tone.Mute)
}

@Composable
private fun Side(title: String, amount: @Composable RowScope.() -> Unit, coin: @Composable () -> Unit, under: @Composable RowScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().panel(CardShape).padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
        Label(title, style = Type.Strong.copy(fontSize = 15.sp), color = Tone.Soft)
        Gap(2)
        Row(Modifier.fillMaxWidth().height(54.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            amount()
            coin()
        }
        Gap(2)
        Row(Modifier.fillMaxWidth().height(28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content = under)
    }

@Composable
private fun RowScope.Figure(text: String, empty: Boolean) = BasicText(
    text,
    Modifier.weight(1f).clearAndSetSemantics { this.text = AnnotatedString(text) },
    Big.copy(color = if (empty) Tone.Mute else Tone.Ink),
    maxLines = 1,
    softWrap = false,
    autoSize = TextAutoSize.StepBased(18.sp, Big.fontSize, 1.sp),
)

internal fun held(model: AppModel, coin: Holding): String {
    if (model.hidden) return "•••"
    val held = model.feed?.holding(coin.id)?.amount ?: BigInteger.ZERO
    return "${Format.amount(held, coin.decimals)} ${coin.symbol}"
}

internal fun slipped(bps: Int) = "${BigDecimal(bps).movePointLeft(2).stripTrailingZeros().toPlainString()}%"

private val SPLITS = listOf(0.25f to "25%", 0.5f to "50%", 1f to "100%")

internal fun swapLine(model: AppModel, flow: SwapFlow): String? {
    val quote = flow.quote
    return when {
        flow.problem != null -> flow.problem
        model.testNetwork -> "Jupiter only runs on the real network, so this version shows prices but can’t swap."
        quote != null -> {
            val rate = BigDecimal(quote.arrives, flow.to.decimals).divide(BigDecimal(quote.amount, flow.from.decimals), MathContext.DECIMAL64)
            "1 ${flow.from.symbol} = ${Format.amount(rate.movePointRight(flow.to.decimals).toBigInteger(), flow.to.decimals)} ${flow.to.symbol}"
        }
        else -> null
    }
}

internal fun swapAction(model: AppModel, flow: SwapFlow): String = when {
    model.testNetwork -> "Not on the test network"
    flow.checking -> "Checking"
    flow.amount.signum() == 0 -> "Enter an amount"
    flow.amount > flow.available -> "Not enough ${flow.from.symbol}"
    else -> "Review swap"
}

@Composable
fun SwapScreen(model: AppModel) = Page {
    val flow = model.swapping ?: return@Page
    if (Glassy.on) {
        Quoting(flow, model.slippage)
        return@Page CalmSwap(model, flow)
    }
    val quote = flow.quote
    val haptics = LocalHapticFeedback.current
    val small = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 860.dp
    Quoting(flow, model.slippage)
    Box(Modifier.fillMaxWidth().height(52.dp)) {
        if (model.atRoot) Round(Icons.Close, "Close swap", Modifier.align(Alignment.CenterStart)) { model.openTab(Screen.Wallet) }
        else Round(Icons.Back, "Back", Modifier.align(Alignment.CenterStart), onClick = model::back)
        Label("Swap", Modifier.align(Alignment.Center), Type.Strong.copy(fontSize = 18.sp))
        Round(Icons.Sliders, "Swap settings, slippage ${model.slippage?.let(::slipped) ?: "auto"}", Modifier.align(Alignment.CenterEnd), lit = model.slippage != null, onClick = model::openSwapSettings)
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(if (small) 4 else 16)
        Box {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val priced = (flow.from.price ?: 0.0) > 0
                val empty = flow.amount.signum() == 0
                Side(
                    "You pay",
                    { Figure(if (flow.dollars) "$" + flow.spend.ifEmpty { "0" } else flow.typed.ifEmpty { "0" }, empty) },
                    { CoinPill(flow.from, "Change what you pay with") { model.openPicker(paying = true) } },
                ) {
                    Box(
                        Modifier.press(priced, onClick = flow::toggleDollars).semantics { contentDescription = if (flow.dollars) "Enter the amount in ${flow.from.symbol}" else "Enter the amount in dollars" }
                            .clip(CircleShape).background(if (flow.dollars) Tone.Glass else Tone.Raised).size(30.dp),
                        Alignment.Center,
                    ) { Glyph(Icons.Flip, 15.dp, if (!priced) Tone.Track else if (flow.dollars) Tone.Accent else Tone.Soft) }
                    Label(
                        when {
                            empty -> ""
                            flow.dollars -> "${Format.amount(flow.amount, flow.from.decimals)} ${flow.from.symbol}"
                            else -> swapUsd(flow.from, flow.amount).orEmpty()
                        },
                        Modifier.weight(1f),
                        Type.Small,
                    )
                    Label(held(model, flow.from), style = Type.Small, color = if (flow.amount > flow.available) Tone.Down else Tone.Mute)
                }
                Side(
                    "You receive",
                    { Figure(if (quote == null) "0" else Format.amount(quote.arrives, flow.to.decimals), quote == null) },
                    { CoinPill(flow.to, "Change what you get") { model.openPicker(paying = false) } },
                ) {
                    Label(quote?.let { swapUsd(flow.to, it.arrives) }.orEmpty(), Modifier.weight(1f), Type.Small)
                    Label(held(model, flow.to), style = Type.Small)
                }
            }
            Box(Modifier.align(Alignment.Center).size(54.dp).clip(CircleShape).background(Tone.Ground).padding(6.dp)) {
                Box(
                    Modifier.fillMaxSize().press {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        model.flipSwap()
                    }.semantics { contentDescription = "Swap directions" }.clip(CircleShape).background(Tone.Accent),
                    Alignment.Center,
                ) { Glyph(Icons.Flip, 20.dp, Tone.OnAccent) }
            }
        }
        Box(Modifier.fillMaxWidth().defaultMinSize(minHeight = if (small) 36.dp else 48.dp), Alignment.Center) {
            val problem = flow.problem
            val line = swapLine(model, flow)
            if (line != null) Label(line, Modifier.padding(horizontal = 8.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (problem != null) Tone.Down else Tone.Mute, TextAlign.Center)
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        SPLITS.forEach { (share, label) ->
            Chip(label, flow.amount.signum() > 0 && abs(flow.part - share) < 0.005f) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                flow.share(share)
            }
        }
    }
    Gap(if (small) 4 else 8)
    Keypad(flow.dollars || flow.from.decimals > 0, if (small) 47 else 58, flow::press, flow::erase)
    Gap(if (small) 6 else 10)
    Pill(
        swapAction(model, flow),
        model::reviewSwap,
        enabled = !model.testNetwork && !flow.checking && quote != null && flow.amount <= flow.available,
    )
}

internal fun impact(percent: Double) = if (percent < 0.1) "Under 0.1%" else Format.percent(percent).removePrefix("+")

@Composable
fun PickTokenScreen(model: AppModel, paying: Boolean) = Page {
    val flow = model.swapping ?: return@Page
    if (Glassy.on) return@Page CalmPicker(model, flow, paying)
    val held = model.feed?.holdings.orEmpty().filter { it.mint != Holding.SOL_MINT && (it.amount.signum() > 0 || it.mint == null) }
    TopBar(if (paying) "Pay with" else "Get", model::back)
    Gap(8)
    if (!paying) {
        var typed by remember { mutableStateOf("") }
        val mint = Address.read(typed)
        Field(typed, { text ->
            typed = text.trim().take(120)
            Address.read(typed)?.let(model::openToken)
        }, "Paste a token address")
        if (typed.length > 31 && mint == null) Label("This isn’t a Solana address.", Modifier.padding(start = 18.dp, top = 8.dp), Type.Small)
        Gap(12)
    }
    val choices = if (paying) held else (held.take(1) + model.popular.map { coin -> held.firstOrNull { it.id == coin.id } ?: coin } + held.drop(1)).distinctBy { it.id }
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list, contentPadding = spread()) {
        items(choices.filter { it.id != (if (paying) flow.from else flow.to).id }, key = { it.id }) { coin ->
            if (coin.amount.signum() > 0 || coin.mint == null) AssetRow(coin, model.hidden) { model.pickToken(coin, paying) } else NewCoinRow(coin) { model.pickToken(coin, paying) }
        }
    }
}

@Composable
fun NewCoinRow(coin: Holding, onClick: () -> Unit) = Row(
    Modifier.padding(vertical = RowGap).fillMaxWidth().press(onClick = onClick).cell(80),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    CoinMark(coin, 46)
    Column(Modifier.weight(1f)) {
        BasicText(coin.name, style = Type.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(
            coin.symbol + (coin.info?.cap?.let { ", ${Format.bigUsd(it)} cap" } ?: "") + if (coin.trusted) "" else ", unverified",
            style = Type.Small,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    coin.price?.let { price ->
        Column(horizontalAlignment = Alignment.End) {
            Label(Format.usd(price), style = Type.Body.copy(fontSize = 17.sp, lineHeight = 22.sp))
            coin.info?.change?.let { Label(Format.percent(it), style = Type.Small, color = if (Format.percent(it) == "0.0%") Tone.Mute else tone(it)) }
        }
    }
}

private fun age(hours: Double): String {
    val (count, unit) = when {
        hours < 1 -> return "less than an hour ago"
        hours < 48 -> hours.toInt() to "hour"
        hours < 24 * 60 -> (hours / 24).toInt() to "day"
        hours < 24 * 730 -> (hours / 24 / 30).toInt() to "month"
        else -> (hours / 24 / 365).toInt() to "year"
    }
    return "$count $unit${if (count == 1) "" else "s"} ago"
}

internal fun Finding.words(coin: Holding): Pair<String, String> {
    val bad = severity != RiskLevel.None
    val value = number
    return when (sign) {
        Sign.Flagged -> "Flagged as suspicious" to "Jupiter warns about this token"
        Sign.Holders -> if (value == null) "Unknown who holds it" to "There is no data about the largest wallets yet" else "Largest wallets hold ${value.toInt()}%" to if (bad) "A few holders can move the price" else "Ownership is spread out"
        Sign.Pool -> "${if (bad) "Only " else ""}${Format.usd(value ?: 0.0).substringBefore('.')} in the pool" to if (bad) "Large sales will move the price" else "Enough to buy and sell"
        Sign.Age -> if (value == null) "Unknown age" to "There is no data about when it started" else "Created ${age(value)}" to if (bad) "Too new to have a track record" else "It has a track record"
        Sign.Launches -> "Its creator launched ${Format.amount(BigInteger.valueOf((value ?: 0.0).toLong()), 0)} tokens" to "Serial creators often abandon them"
        Sign.Supply -> if (bad) "New supply can be created" to "More tokens would make yours worth less" else "No new supply can be created" to "Mint authority is revoked"
        Sign.Freeze -> if (bad) "Your tokens can be frozen" to "The issuer can stop you from selling" else "Your tokens can’t be frozen" to "Freeze authority is revoked"
        Sign.Seizure -> "The issuer can take your ${coin.symbol}" to "A permanent delegate can move tokens from any wallet"
        Sign.Frozen -> "New accounts start frozen" to "You may not be able to sell"
        Sign.Hook -> "Runs extra code on every transfer" to "The issuer can block sales"
        Sign.TransferFee -> "${Format.percent(value ?: 0.0).removePrefix("+")} fee on every transfer" to "You pay it when you buy and when you sell"
    }
}

internal fun verdict(coin: Holding, level: RiskLevel, worst: Finding?): Pair<String, String> {
    val symbol = coin.symbol
    return when {
        coin.trusted && level != RiskLevel.High -> "Verified token" to "Jupiter confirmed that this is the real $symbol. The price can still fall."
        level == RiskLevel.None -> "No warning signs" to "That doesn’t make it safe. Jupiter hasn’t verified it, and the price can still drop to almost nothing."
        else -> (if (level == RiskLevel.High) "High risk" else "Some risk") to when (worst?.sign) {
            Sign.Flagged -> "Jupiter flagged $symbol as suspicious. Don’t buy it unless you know exactly why."
            Sign.Holders -> worst.number?.let { "The largest wallets hold ${it.toInt()}% of all $symbol. If they sell, the price can drop to almost nothing." } ?: "Nobody knows yet who holds $symbol. A few wallets may control it."
            Sign.Pool -> "There is little money in the pool, so you may not be able to sell $symbol for a fair price."
            Sign.Age -> "$symbol is very new. Most tokens like this lose almost all their value within days."
            Sign.Launches -> "Its creator has launched many tokens before. Such tokens usually lose all their value."
            Sign.Supply -> "The issuer can create more $symbol at any time, which makes yours worth less."
            Sign.Freeze, Sign.Frozen, Sign.Hook -> "The issuer can stop you from selling $symbol."
            Sign.Seizure -> "The issuer can take $symbol out of your wallet at any time."
            Sign.TransferFee -> "Every transfer of $symbol costs a fee, so you lose money when you buy and when you sell."
            null -> "Only spend what you can afford to lose."
        }
    }
}

@Composable
fun TokenScreen(model: AppModel) = Page {
    if (Glassy.on) return@Page CalmToken(model)
    val lookup = model.lookup ?: return@Page
    val coin = lookup.coin
    val risk = lookup.risk
    val flow = model.swapping?.takeIf { it.to.id == lookup.mint && it.buying }
    TopBar(coin?.name ?: "Token", model::back)
    if (coin == null || risk == null) {
        Gap(16)
        Label(lookup.problem ?: "Checking this token", Modifier.weight(1f), color = if (lookup.problem == null) Tone.Mute else Tone.Down)
        if (lookup.problem != null) Pill("Check again", model::loadToken, primary = false)
        return@Page
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(16)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            CoinMark(coin, 64)
            Gap(12)
            Label(coin.price?.let(Format::usd) ?: "No price", style = Big)
            Label(coin.symbol, style = Type.Small.copy(fontSize = 15.sp))
            Label(Address.short(lookup.mint), style = Type.Small)
        }
        Gap(18)
        val (title, text) = verdict(coin, risk.level, risk.findings.firstOrNull())
        val loud = risk.level == RiskLevel.High || risk.level == RiskLevel.Some && !coin.trusted
        Row(Modifier.fillMaxWidth().clip(CardShape).background(if (loud) Tone.Alarm else Tone.Surface).padding(18.dp), Arrangement.spacedBy(14.dp)) {
            Glyph(if (loud) Icons.Warning else Icons.Shield, 24.dp, if (loud) Tone.Down else Tone.Accent)
            Column(Modifier.weight(1f)) {
                Label(title, style = Type.Section, color = if (loud) Tone.Down else Tone.Ink)
                Gap(4)
                Label(text, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 20.sp))
            }
        }
        Gap(8)
        Details {
            risk.findings.forEach { finding ->
                val bad = finding.severity != RiskLevel.None
                val (head, note) = finding.words(coin)
                Row(Modifier.padding(vertical = 9.dp), Arrangement.spacedBy(14.dp)) {
                    Glyph(if (bad) Icons.Warning else Icons.Check, 22.dp, if (bad) Tone.Down else Tone.Up)
                    Column(Modifier.weight(1f)) {
                        Label(head, style = Type.Strong)
                        Label(note, style = Type.Small)
                    }
                }
            }
        }
        Gap(12)
    }
    if (flow == null) return@Page
    Quoting(flow, model.slippage)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("0.1", "0.5", "1").forEach { amount ->
            val on = flow.typed == amount
            Chip("$amount SOL", on) { flow.type(amount) }
        }
        Chip("Other", flow.typed !in listOf("0.1", "0.5", "1"), model::otherAmount)
    }
    Gap(10)
    val quote = flow.quote
    Label(
        when {
            flow.problem != null -> flow.problem.orEmpty()
            model.testNetwork -> "Jupiter only runs on the real network, so this version can’t buy."
            quote == null -> "Checking the price"
            else -> "You get about ${Format.amount(quote.arrives, coin.decimals)} ${coin.symbol} for ${swapUsd(flow.from, quote.amount) ?: "${flow.typed} SOL"}"
        },
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        Type.Small,
        if (flow.problem != null) Tone.Down else Tone.Mute,
    )
    Gap(12)
    val short = flow.amount > flow.available
    Pill(
        if (model.testNetwork) "Not on the test network" else if (flow.checking) "Checking" else if (short) "Not enough SOL" else "Review purchase",
        model::reviewSwap,
        enabled = !model.testNetwork && !flow.checking && !short && quote != null,
    )
}

private fun SwapPlan.paid() = "${Format.exact(quote.amount, quote.from.decimals)} ${quote.from.symbol}"
private fun SwapPlan.got() = "${Format.amount(arrives, quote.to.decimals)} ${quote.to.symbol}"

@Composable
fun ReviewSwapScreen(model: AppModel) = Page {
    val flow = model.swapping ?: return@Page
    val plan = flow.plan ?: return@Page
    val (from, to) = plan.quote.from to plan.quote.to
    LaunchedEffect(plan) { flow.age() }
    if (Glassy.on) return@Page CalmSwapReview(model, flow)
    TopBar(if (flow.buying) "Review purchase" else "Review swap", model::back)
    Column(Modifier.weight(1f).graphicsLayer { alpha = if (flow.outdated) 0.5f else 1f }.verticalScroll(rememberScrollState())) {
        Gap(18)
        Hero(
            if (flow.buying) "Buy ${to.symbol}" else "Swap ${from.symbol} for ${to.symbol}",
            "+" + plan.got(),
            swapUsd(to, plan.arrives),
            { CoinMark(from, 44) },
            { CoinMark(to, 44) },
        )
        Gap(22)
        Details {
            Leg(from, "You pay", Format.MINUS + plan.paid(), swapUsd(from, plan.quote.amount))
        }
        val paid = plan.quote.paidValue
        val back = plan.quote.arrivesValue
        val loss = if (paid != null && back != null && paid > 0) (1 - back / paid) * 100 else 0.0
        if (loss >= 3) {
            Gap(14)
            Row(Modifier.fillMaxWidth().clip(CardShape).background(Tone.Alarm).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Glyph(Icons.Warning, 22.dp, Tone.Down)
                Label("You get about ${loss.toInt()}% less than the market price.", Modifier.weight(1f), Type.Strong)
            }
        }
        Gap(8)
        Details {
        flow.risk?.let { Fact("Risk", if (to.trusted) "Verified token" else if (it == RiskLevel.High) "High" else if (it == RiskLevel.Some) "Some" else "No warning signs") }
        Fact("At least", "${Format.amount(plan.quote.minimum, to.decimals)} ${to.symbol}")
        Fact("Slippage", model.slippage?.let(::slipped) ?: "Auto")
        Fact("Price impact", impact(plan.quote.impact))
        Fact("Network fee", sol(plan.fee))
        Fact("Jito tip", sol(plan.tip))
        if (plan.setupCost > 0) Fact("Opens token accounts", sol(plan.setupCost))
        Fact("SOL left in your wallet", sol(plan.solLeft))
        }
        Gap(16)
    }
    Label(
        flow.problem ?: if (flow.outdated) "The price is older than 45 seconds. Check it again before you sign."
        else if (flow.buying) "Jito lowers the chance of a sandwich attack. It doesn’t protect you from the token losing value."
        else "Simulated on the current state of Solana. If the price moves past the minimum, nothing is swapped.",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        Type.Small,
        if (flow.problem != null) Tone.Down else Tone.Mute,
    )
    Gap(16)
    if (flow.outdated || flow.checking) Pill(if (flow.checking) "Checking" else "Check the price again", model::reviewSwap, enabled = !flow.checking)
    else HoldButton(if (flow.buying) "Hold to buy" else "Hold to swap", onDone = model::confirmSwap)
}

@Composable
private fun Leg(coin: Holding, title: String, amount: String, worth: String?) = Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    CoinMark(coin, 40)
    Column(Modifier.weight(1f)) {
        Label(title, style = Type.Small)
        Label(amount, style = Type.Strong)
    }
    if (worth != null) Label(worth, style = Type.Body.copy(fontSize = 15.sp), color = Tone.Mute)
}

@Composable
fun SwapResultScreen(model: AppModel) = Page {
    val flow = model.swapping ?: return@Page
    if (Glassy.on) return@Page CalmSwapResult(model, flow)
    val plan = flow.plan ?: return@Page
    Result(
        flow.stage,
        doing = (if (flow.buying) "Buying" else "Swapping") to "${plan.paid()} for about ${plan.got()}. It can take up to a minute.",
        done = (if (flow.buying) "Bought" else "Swapped") to "About ${plan.got()} is in your wallet.",
        failed = if (flow.buying) "Not bought" else "Not swapped",
        unclear = "The connection dropped during the swap. Check your activity before you try again.",
    )
    Pill("Back to wallet", model::back)
}
