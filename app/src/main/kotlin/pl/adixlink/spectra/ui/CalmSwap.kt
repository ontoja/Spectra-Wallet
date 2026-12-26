package pl.adixlink.spectra.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.SwapFlow
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.RiskLevel
import pl.adixlink.spectra.core.SwapQuote
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext

private val Got = Type.Display.copy(fontSize = 52.sp, lineHeight = 60.sp, letterSpacing = (-0.03).em, textAlign = TextAlign.Center)
private val Token = Type.Step.copy(fontSize = 34.sp, lineHeight = 40.sp, textAlign = TextAlign.Center)
private val Soften = CubicBezierEasing(0.3f, 0.9f, 0.3f, 1f)

private fun SwapQuote.rate(): String {
    val one = BigDecimal(arrives, to.decimals).divide(BigDecimal(amount, from.decimals), MathContext.DECIMAL64)
    return "1 ${from.symbol} = ${Format.amount(one.movePointRight(to.decimals).toBigInteger(), to.decimals)} ${to.symbol}"
}

@Composable
fun ColumnScope.CalmSwap(model: AppModel, flow: SwapFlow) {
    val haptics = LocalHapticFeedback.current
    val low = lowScreen()
    val quote = flow.quote
    val over = flow.amount > flow.available
    val empty = flow.amount.signum() == 0
    val priced = (flow.from.price ?: 0.0) > 0
    var turns by remember { mutableIntStateOf(0) }
    val turn by animateFloatAsState(turns * 180f, tween(400, easing = Soften), label = "turn")
    LaunchedEffect(flow, flow.from.id) { if (flow.typed.isEmpty() && !flow.dollars) flow.toggleDollars() }
    if (model.atRoot) TopTabs(model) else SideBar("Swap", model::back)
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center) {
        BigAmount(
            if (flow.dollars) "$" + flow.spend.ifEmpty { "0" } else "${flow.typed.ifEmpty { "0" }} ${flow.from.symbol}",
            if (!priced) null else if (flow.dollars) "${if (empty) "0" else Format.amount(flow.amount, flow.from.decimals)} ${flow.from.symbol}" else if (empty) "$0" else swapUsd(flow.from, flow.amount),
            empty && (if (flow.dollars) flow.spend else flow.typed).trimEnd('0', '.').isEmpty(),
            over,
            if (flow.dollars) "Enter the amount in ${flow.from.symbol}" else "Enter the amount in dollars",
            if (flow.problem != null || model.testNetwork) swapLine(model, flow) else null,
            flow.problem != null,
            flow::toggleDollars,
        )
    }
    Box {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val free = if (model.hidden) HIDDEN else flow.from.usd(flow.available) ?: "${Format.amount(flow.available, flow.from.decimals)} ${flow.from.symbol}"
            CoinPill(flow.from, "You pay with", flow.from.name, free, "Change what you pay with, ${flow.from.symbol}") { model.openPicker(paying = true) }
            CoinPill(
                flow.to,
                "You get",
                if (quote == null) flow.to.name else "${Format.amount(quote.arrives, flow.to.decimals)} ${flow.to.symbol}",
                quote?.let { swapUsd(flow.to, it.arrives) }.orEmpty(),
                "Change what you get, ${flow.to.symbol}",
            ) { model.openPicker(paying = false) }
        }
        Box(Modifier.align(Alignment.Center).clip(CircleShape).background(Tone.Ground).padding(4.dp)) {
            Box(
                Modifier.press {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    turns++
                    model.flipSwap()
                }.semantics { contentDescription = "Swap directions" }.clip(CircleShape).background(Tone.Deep).size(42.dp),
                Alignment.Center,
            ) { Glyph(Icons.Flip, 20.dp, Tone.OnDeep, modifier = Modifier.graphicsLayer { rotationZ = turn }) }
        }
    }
    Gap(if (low) 8 else 16)
    Splits(if (empty) 0f else flow.part, flow::share) {
        val slippage = model.slippage?.let(::slipped)
        Box(Modifier.press(onClick = model::openSwapSettings).panel(CircleShape, if (slippage == null) Tone.Surface else Tone.Glass).size(44.dp), Alignment.Center) {
            Glyph(Icons.Waves, 21.dp, if (slippage == null) Tone.Ink else Tone.Accent, "Swap settings, slippage ${slippage ?: "auto"}")
        }
    }
    Gap(if (low) 4 else 14)
    Keypad(flow.dollars || flow.from.decimals > 0, if (low) 50 else 63, flow::press, flow::erase)
    Gap(if (low) 4 else 10)
    Pill(
        when {
            model.testNetwork -> "Not on the test network"
            flow.checking -> "Checking"
            empty -> "Enter an amount"
            over && flow.amount <= flow.from.amount -> "Leave some for the fee"
            over -> "Not enough ${flow.from.symbol}"
            else -> "Review"
        },
        model::reviewSwap,
        enabled = !model.testNetwork && !flow.checking && !empty && !over && quote != null,
    )
}

@Composable
fun ColumnScope.CalmPicker(model: AppModel, flow: SwapFlow, paying: Boolean) {
    var typed by rememberSaveable { mutableStateOf("") }
    val query = typed.trim().lowercase()
    val mint = Address.read(typed.trim())
    LaunchedEffect(query) { if (!paying && mint == null) model.search(query) }
    val held = model.feed?.holdings.orEmpty().filter { it.mint != Holding.SOL_MINT && (it.amount.signum() > 0 || it.mint == null) && (paying || it.mint != Dollars.LENT) }
    fun Holding.matches() = query.isEmpty() || name.lowercase().contains(query) || symbol.lowercase().contains(query)
    val (asked, answer) = model.found
    val live = if (paying || query.length < 2) emptyList() else if (asked == query) answer else answer.filter { it.matches() }
    val current = if (paying) flow.from else flow.to
    val known = if (paying) held else held.take(1) + model.popular + held.drop(1)
    val shown = ((known + current).filter { it.matches() } + live).distinctBy { it.id }.map { coin -> held.firstOrNull { it.id == coin.id } ?: coin }
    fun look(text: String) {
        typed = text.take(120)
        if (!paying) Address.read(typed.trim())?.let(model::openToken)
    }
    SideBar("Swap", model::back)
    Step(if (paying) "What do you pay with?" else "What do you want?")
    PasteField(typed, if (paying) "Name of your coin" else "Name or token address", ::look, ::look, code = false)
    Gap(10)
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list) {
        items(shown, key = { it.id }) { coin ->
            val mine = coin.amount.signum() > 0
            val change = coin.info?.change
            CoinLine(
                coin,
                if (mine) (if (model.hidden) HIDDEN else "${Format.amount(coin.amount, coin.decimals)} ${coin.symbol}") else coin.symbol + if (coin.trusted) "" else ", unverified",
                if (mine && model.hidden) HIDDEN else (if (mine) coin.value else coin.price)?.let(Format::usd),
                Modifier.animateItem(),
                coin.id == current.id,
                change?.let(Format::percent),
                tone = if (change == null || Format.percent(change) == "0.0%") Tone.Mute else tone(change),
            ) { if (coin.id == current.id) model.back() else model.pickToken(coin, paying) }
        }
        item {
            Label(
                when {
                    paying -> if (shown.isEmpty()) "Nothing matches. You can pay with coins you have on Solana." else "You can swap coins on Solana."
                    typed.length > 31 && mint == null -> "This isn’t a Solana address."
                    shown.isNotEmpty() -> "You can swap coins on Solana."
                    model.searchOffline -> "Search isn’t available right now. Check your connection."
                    query.length >= 2 && asked != query -> "Searching"
                    else -> "Nothing matches. Paste its address to check it."
                },
                Modifier.padding(vertical = 14.dp),
                Type.Small,
            )
        }
    }
}

@Composable
fun ColumnScope.CalmToken(model: AppModel) {
    val lookup = model.lookup ?: return
    val coin = lookup.coin
    val risk = lookup.risk
    SideBar(if (coin?.trusted == true) "Token" else "New token", model::back)
    if (coin == null || risk == null) {
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            if (lookup.problem == null) Pulse()
            Gap(20)
            Label(lookup.problem ?: "Checking this token", style = Type.Name, color = if (lookup.problem == null) Tone.Soft else Tone.Down, align = TextAlign.Center)
        }
        if (lookup.problem != null) Pill("Check again", model::loadToken, primary = false)
        return
    }
    val (title, text) = verdict(coin, risk.level, risk.findings.firstOrNull())
    val loud = risk.level == RiskLevel.High || risk.level == RiskLevel.Some && !coin.trusted
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(16)
        CoinMark(coin, 84, Modifier.align(Alignment.CenterHorizontally))
        Gap(14)
        BasicText(coin.name, Modifier.fillMaxWidth().semantics { heading() }, Token, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(20.sp, Token.fontSize, 1.sp))
        Gap(4)
        Label(coin.symbol + (coin.price?.let { " at ${Format.usd(it)}" } ?: ", no price"), Modifier.fillMaxWidth(), Type.Body.copy(fontSize = 17.sp, lineHeight = 24.sp), Tone.Soft, TextAlign.Center)
        Gap(32)
        Label(title, style = Type.Display.copy(fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.015).em), color = if (loud) Tone.Down else Tone.Ink)
        Gap(6)
        Label(text, style = Type.Body.copy(lineHeight = 23.sp), color = Tone.Soft)
        Gap(18)
        risk.findings.forEach { finding ->
            val bad = finding.severity != RiskLevel.None
            val (head, note) = finding.words(coin)
            Row(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Glyph(if (bad) Icons.Warning else Icons.Check, 23.dp, if (bad) Tone.Down else Tone.Up)
                Column(Modifier.weight(1f)) {
                    Label(head, style = Type.Title)
                    Label(note, style = Type.Small)
                }
            }
        }
        Gap(16)
    }
    val ready = model.swapping?.to?.id == lookup.mint
    if (loud) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Pill("Get it anyway", model::takeToken, Modifier.weight(1f), primary = false, enabled = ready)
        Pill("Go back", model::back, Modifier.weight(1f))
    } else Pill("Get ${coin.symbol}", model::takeToken, enabled = ready)
}

@Composable
fun ColumnScope.CalmSwapReview(model: AppModel, flow: SwapFlow) {
    val plan = flow.plan ?: return
    val quote = plan.quote
    val (from, to) = quote.from to quote.to
    val low = lowScreen()
    SideBar("Review", model::back)
    val fade by animateFloatAsState(if (flow.outdated || flow.checking) 0.5f else 1f, label = "old")
    val paid = quote.paidValue
    val back = quote.arrivesValue
    val loss = if (paid != null && back != null && paid > 0) (1 - back / paid) * 100 else 0.0
    Column(Modifier.weight(1f).graphicsLayer { alpha = fade }.verticalScroll(rememberScrollState())) {
        Gap(if (low) 8 else 20)
        Row(Modifier.align(Alignment.CenterHorizontally), Arrangement.spacedBy((-21).dp), Alignment.CenterVertically) {
            CoinMark(from, 76)
            Box(Modifier.clip(CircleShape).background(Color(0xFF07050C)).padding(5.dp)) { CoinMark(to, 76) }
        }
        Gap(if (low) 12 else 22)
        BasicText(
            "${Format.amount(plan.arrives, to.decimals)} ${to.symbol}",
            Modifier.fillMaxWidth().semantics { heading() },
            Got,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(24.sp, Got.fontSize, 1.sp),
        )
        Gap(4)
        Label("for ${Format.exact(quote.amount, from.decimals)} ${from.symbol}", Modifier.fillMaxWidth(), Type.Body.copy(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium), Tone.Soft, TextAlign.Center)
        Gap(if (low) 20 else 40)
        CalmRow("Price", quote.rate())
        CalmRow("You get at least", "${Format.amount(quote.minimum, to.decimals)} ${to.symbol}")
        CalmRow("Slippage", model.slippage?.let(::slipped) ?: "Auto", description = "Slippage, ${model.slippage?.let(::slipped) ?: "Auto"}", onClick = model::openSwapSettings)
        CalmRow("Price impact", impact(quote.impact).replaceFirstChar(Char::lowercase))
        val price = model.feed?.holding(Holding.SOL)?.price
        fun sol(lamports: Long) = cost(price?.let { it * lamports / 1e9 }, "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL")
        CalmRow("Network fee and tip", sol(plan.fee + plan.tip))
        if (plan.setupCost > 0) CalmRow("Opens token accounts", sol(plan.setupCost))
        if (!to.trusted) CalmRow("Token", "Not verified", Tone.Down)
        if (flow.risk == RiskLevel.High) CalmRow("Risk", "High", Tone.Down)
    }
    val warning = flow.problem ?: if (loss >= 3) "You get about ${loss.toInt()}% less than the market price." else if (!to.trusted) "${to.symbol} isn’t verified. Anyone can make a token with this name." else null
    Label(
        warning ?: if (flow.outdated) "The price is older than 45 seconds." else "If you’d get less than that, nothing is swapped.",
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Type.Small,
        if (warning != null) Tone.Down else Tone.Mute,
        TextAlign.Center,
    )
    if (flow.outdated || flow.checking) Pill(if (flow.checking) "Checking" else "Check the price again", model::reviewSwap, enabled = !flow.checking)
    else HoldButton("Hold to swap", onDone = model::confirmSwap)
}

@Composable
fun ColumnScope.CalmSwapResult(model: AppModel, flow: SwapFlow) {
    val plan = flow.plan ?: return
    val (from, to) = plan.quote.from to plan.quote.to
    val paid = "${Format.exact(plan.quote.amount, from.decimals)} ${from.symbol}"
    val got = "${Format.amount(plan.arrives, to.decimals)} ${to.symbol}"
    Result(
        flow.stage,
        doing = "Swapping" to "$paid for $got",
        done = "+$got" to "for $paid",
        failed = "Not swapped",
        unclear = "The connection dropped during the swap. Check your activity before you try again.",
        coin = from,
        other = to,
    )
    ResultButtons(flow.stage, flow.signature?.let { solscan(it, model.testNetwork) }, model::back)
}
