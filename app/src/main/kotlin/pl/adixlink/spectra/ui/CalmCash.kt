package pl.adixlink.spectra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.CashFlow
import pl.adixlink.spectra.CashMenu
import pl.adixlink.spectra.CashMove
import pl.adixlink.spectra.Feed
import pl.adixlink.spectra.SendStage
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.Entry
import pl.adixlink.spectra.core.EntryKind
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import java.math.BigInteger
import java.util.Locale

private val Whole = Type.Display.copy(fontSize = 74.sp, lineHeight = 82.sp, letterSpacing = (-0.03).em, textAlign = TextAlign.Center)
private val Part = Type.Display.copy(fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.015).em)
private val Promise = Type.Display.copy(fontSize = 44.sp, lineHeight = 50.sp, letterSpacing = (-0.03).em)
private val Line = Type.Title.copy(lineHeight = 23.sp)
private val CENT: BigInteger = BigInteger.valueOf(10_000)
private const val JUPITER_TEST = "Jupiter only runs on the real network, so this version can’t sell."

private fun money(units: BigInteger): String = Format.total(Dollars.value(units))

private fun percent(yearly: Double, places: Int = 1): String = "%.${places}f%%".format(Locale.US, yearly)

private fun Feed.earns(): Boolean = earning >= CENT

@Composable
fun HomeCash(model: AppModel, feed: Feed) {
    val cash = feed.cash ?: return
    val yearly = feed.rate?.yearly
    val note = when {
        model.testNetwork -> "Test dollars"
        feed.earns() -> if (yearly == null) "Earning" else "Earning ${percent(yearly)}"
        yearly != null -> "Earn ${percent(yearly)} a year"
        else -> "Dollars in your wallet"
    }
    Row(
        Modifier.arrive(3).padding(bottom = 24.dp).fillMaxWidth().press(onClick = model::openCash).clip(CircleShape).background(Tone.Row).height(84.dp).padding(start = 14.dp, end = 22.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        CashMark(56)
        Column(Modifier.weight(1f)) {
            Label("Cash", style = Type.Name)
            Label(note, style = Type.Small, color = if (model.testNetwork) Tone.Mute else Tone.OnDeep)
        }
        Label(if (model.hidden) HIDDEN else money(cash), style = Type.Sum)
    }
}

@Composable
private fun CashMark(size: Int) = Box(Modifier.size(size.dp).clip(CircleShape)) { BuiltInLogo(Logo.Cash) }

private class CashEvent(val title: String, val value: String, val tone: Color, val coin: Holding?, val icon: ImageVector)

private fun Feed.cashEvent(entry: Entry, called: (String) -> String): CashEvent? {
    if (entry.kind == EntryKind.Failed) return null
    val out = entry.outgoing
    val into = entry.incoming
    val paid = out?.takeIf { isCash(it.mint) }
    val got = into?.takeIf { isCash(it.mint) }
    fun units(mint: String?, amount: BigInteger) = money(inDollars(mint, amount.abs(), entry.time))
    return when {
        paid != null && got != null -> if (got.mint == Dollars.LENT) CashEvent("Started earning", units(paid.mint, paid.amount), Tone.Ink, null, Icons.Earn) else CashEvent("Taken out of earning", units(got.mint, got.amount), Tone.Ink, null, Icons.Earn)
        got != null -> {
            val value = "+${units(got.mint, got.amount)}"
            if (out != null) described(out.mint).let { CashEvent("Sold ${it.name}", value, Tone.Up, it, Icons.Swap) }
            else CashEvent(entry.other?.let { "From ${called(it)}" } ?: "Received", value, Tone.Up, null, Icons.Receive)
        }
        paid != null -> {
            val value = Format.MINUS + units(paid.mint, paid.amount)
            if (into != null) described(into.mint).let { CashEvent("Bought ${it.name}", value, Tone.Ink, it, Icons.Swap) }
            else CashEvent(entry.other?.let { "Sent to ${called(it)}" } ?: "Sent", value, Tone.Ink, null, Icons.Send)
        }
        else -> null
    }
}

@Composable
private fun EventRow(event: CashEvent, time: Long?, hidden: Boolean) = Row(Modifier.fillMaxWidth().height(70.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    if (event.coin != null) CoinMark(event.coin, 46)
    else Box(Modifier.size(46.dp).clip(CircleShape).background(Tone.Surface), Alignment.Center) { Glyph(event.icon, 20.dp, Tone.OnDeep) }
    Column(Modifier.weight(1f)) {
        BasicText(event.title, style = Line, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Label(date(time), style = Type.Small)
    }
    Label(if (hidden) HIDDEN else event.value, style = Line, color = if (hidden) Tone.Ink else event.tone)
}

@Composable
fun CashScreen(model: AppModel) = Page {
    val feed = model.feed ?: return@Page
    val cash = feed.cash ?: BigInteger.ZERO
    val some = cash >= CENT
    val nicks = LocalNicks.current
    val events = feed.entries?.mapNotNull { entry -> feed.cashEvent(entry) { nicks?.title(it) ?: Address.short(it) }?.let { entry to it } }
    val list = rememberLazyListState()
    SideBar("Cash", model::back)
    Box(Modifier.weight(1f)) {
        LazyColumn(Modifier.bleed(20.dp).fillMaxSize().sheet(list), list, contentPadding = PaddingValues(horizontal = 20.dp)) {
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Gap(22)
                    BasicText(
                        if (feed.cash == null) "Loading" else if (model.hidden) HIDDEN else money(cash),
                        Modifier.fillMaxWidth().press(onClick = model::toggleHidden).semantics { contentDescription = if (model.hidden) "Show amounts" else "Hide amounts" },
                        Whole,
                        maxLines = 1,
                        softWrap = false,
                        autoSize = TextAutoSize.StepBased(28.sp, Whole.fontSize, 1.sp),
                    )
                    Rate(model, feed)
                    Gap(22)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                        RoundAction("Add", Icons.Plus, wide = 78) { model.openCashMenu(CashMenu.Add) }
                        RoundAction("Buy", Icons.Swap, some, wide = 78) { model.buyWithCash() }
                        RoundAction("Send", Icons.Send, some, wide = 78) { model.sendCash() }
                        RoundAction("Receive", Icons.Receive, wide = 78) { model.receiveCash() }
                    }
                    Gap(38)
                    Earnings(model, feed)
                    Label("Activity", Modifier.fillMaxWidth().padding(bottom = 6.dp).semantics { heading() }, Part)
                }
            }
            items(events.orEmpty(), key = { it.first.signature }) { (entry, event) -> Box(Modifier.animateItem()) { EventRow(event, entry.time, model.hidden) } }
            item {
                when {
                    feed.historyFailed -> Quiet("Activity isn’t available right now. Spectra keeps trying.")
                    events == null -> Quiet("Loading activity")
                    feed.olderAvailable -> Box(Modifier.padding(vertical = 14.dp)) { Pill(if (feed.loadingOlder) "Loading" else "Show older", feed::loadOlder, primary = false, enabled = !feed.loadingOlder) }
                    events.isEmpty() -> Quiet("Sell a coin or receive dollars, and it shows up here.")
                }
            }
            item { Gap(24) }
        }
    }
}

@Composable
private fun Quiet(text: String) = Label(text, Modifier.padding(vertical = 14.dp), color = Tone.Mute)

@Composable
private fun Rate(model: AppModel, feed: Feed) {
    val yearly = feed.rate?.yearly
    val part = if (feed.idle >= CENT && !model.hidden) "${money(feed.earning)} earning" else "Earning"
    val text = when {
        model.testNetwork -> null
        feed.earns() -> if (yearly == null) "$part with Jupiter Lend" else "$part ${percent(yearly)} a year"
        yearly != null -> "Earn ${percent(yearly)} a year"
        else -> null
    }
    if (text == null) return Box(Modifier.height(44.dp), Alignment.Center) { Label(if (model.testNetwork) "Test dollars, worth nothing" else " ", style = Type.Name, color = Tone.Mute) }
    Row(Modifier.press(onClick = model::openEarn).height(44.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Label(text, style = Type.Name, color = Tone.OnDeep)
        Glyph(Icons.Forward, 18.dp, Tone.OnDeep.copy(alpha = 0.7f))
    }
}

@Composable
private fun Earnings(model: AppModel, feed: Feed) {
    val earned = feed.earned
    if (!feed.earns()) return
    Label("Earnings", Modifier.fillMaxWidth().padding(bottom = 4.dp).semantics { heading() }, Part)
    if (earned != null) CalmRow("Earned so far", if (model.hidden) HIDDEN else if (earned >= CENT) "+${money(earned)}" else money(earned.max(BigInteger.ZERO)), if (earned >= CENT && !model.hidden) Tone.Up else Tone.Ink)
    feed.rate?.let { rate ->
        val gain = Format.total(rate.gain(feed.earning, 30))
        CalmRow("In the next 30 days", if (model.hidden) HIDDEN else if (gain.startsWith("$")) "about $gain" else gain)
    }
    Gap(30)
}

@Composable
fun CashPickScreen(model: AppModel) = Page {
    val feed = model.feed ?: return@Page
    val coins = feed.holdings.orEmpty().filter { it.amount.signum() > 0 && it.mint != Holding.SOL_MINT && !feed.isCash(it.mint) }
    val list = rememberLazyListState()
    SideBar("Add cash", model::back)
    Step("What do you sell?")
    LazyColumn(Modifier.weight(1f).sheet(list), list) {
        items(coins, key = { it.id }) { coin ->
            CoinLine(coin, if (model.hidden) HIDDEN else "${Format.amount(coin.amount, coin.decimals)} ${coin.symbol}", if (model.hidden) null else coin.value?.let(Format::usd), Modifier.animateItem()) { model.openSell(coin) }
        }
        item { Label(if (coins.isEmpty()) "You have no coins on Solana to sell yet. You can still receive dollars." else "Only coins on Solana can be turned into cash.", Modifier.padding(vertical = 14.dp), Type.Small) }
    }
}

@Composable
private fun Checking(flow: CashFlow) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(flow, flow.units) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { flow.keepChecking() } }
}

private fun CashFlow.warning(): String? = problem ?: loss?.let { "You lose about ${percent(it)} on this, fees not counted. Try a smaller amount." }

private fun CashFlow.fees(before: String = " "): String = fee?.let { "${before}Fees ${Format.total(it)}" + if (before == " ") "." else "" }.orEmpty()

@Composable
fun CashAmountScreen(model: AppModel) = Page {
    val flow = model.cashing ?: return@Page
    val feed = model.feed ?: return@Page
    val input = flow.input
    val coin = flow.coin
    val low = lowScreen()
    val selling = flow.move == CashMove.Sell
    val money = !selling || input.money && input.priced
    val empty = input.amount.signum() == 0
    val gets = flow.gets
    val warning = flow.warning()
    if (!model.testNetwork) Checking(flow)
    SideBar(if (selling) "Sell ${coin.name}" else "Take cash out", model::back)
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center) {
        BigAmount(
            if (!selling) "$" + input.typed else if (money) "$" + input.cash else "${input.typed} ${coin.symbol}",
            if (!selling || !input.priced) null else if (money) "${Format.amount(input.amount, coin.decimals)} ${coin.symbol}" else Format.usd(input.worth ?: 0.0),
            empty && (if (selling && money) input.cash else input.typed).trimEnd('0', '.').isEmpty(),
            flow.over,
            if (money) "Enter the amount in ${coin.symbol}" else "Enter the amount in dollars",
            null,
            false,
            input::toggle,
        )
    }
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(Tone.Row).height(if (low) 72.dp else 84.dp).padding(start = if (low) 10.dp else 14.dp, end = 22.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        CashMark(if (low) 52 else 56)
        Column(Modifier.weight(1f)) {
            Label(if (!selling) "Earning now" else if (feed.earns()) "You get, earning right away" else "You get", style = Type.Small)
            BasicText(
                if (!selling) (if (model.hidden) HIDDEN else money(feed.earning)) else if (gets != null && !flow.over) "${money(gets)} Cash" else if (empty || flow.over || warning != null || model.testNetwork) "$0.00 Cash" else "Checking",
                style = if (selling && gets == null) Part.copy(color = Tone.Empty) else Part,
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(16.sp, Part.fontSize, 1.sp),
            )
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min = if (low) 40.dp else 54.dp).padding(horizontal = 12.dp, vertical = 6.dp), Alignment.Center) {
        val least = flow.least
        Label(
            when {
                model.testNetwork -> JUPITER_TEST
                warning != null -> warning
                empty -> if (selling) "You have ${if (model.hidden) HIDDEN else coin.value?.let(Format::usd) ?: "${Format.amount(coin.amount, coin.decimals)} ${coin.symbol}"} in ${coin.name}" else "Cash has to stop earning before you can send it."
                least != null && !flow.over -> "At least ${money(least)} if the price moves${flow.fees("\n")}"
                else -> " "
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            Type.Small,
            if (warning != null) Tone.Down else Tone.Mute,
            TextAlign.Center,
        )
    }
    Splits(if (empty) 0f else input.part, input::share)
    Gap(if (low) 4 else 14)
    Keypad(money || coin.decimals > 0, if (low) 50 else 63, input::press, input::erase)
    Gap(if (low) 4 else 10)
    val blocked = when {
        model.testNetwork -> "Not on the test network"
        empty -> "Enter an amount"
        flow.over && selling && coin.mint == null && input.amount <= coin.amount -> "Leave some for the fee"
        flow.over -> if (selling) "Not enough ${coin.symbol}" else "Not enough cash"
        flow.problem != null -> if (selling) "Can’t sell this now" else "Can’t take it out now"
        !flow.ready -> "Checking the price"
        else -> null
    }
    if (blocked != null) Pill(blocked, {}, enabled = false) else HoldButton(if (selling) "Hold to sell" else "Hold to take it out", onDone = model::confirmCash)
}

@Composable
fun CashResultScreen(model: AppModel) = Page {
    val flow = model.cashing ?: return@Page
    val feed = model.feed ?: return@Page
    val plan = flow.plan ?: return@Page
    val from = plan.quote.from
    val worth = remember(plan) { money(feed.inDollars(plan.quote.to.mint, plan.arrives)) }
    val sold = "${Format.amount(plan.quote.amount, from.decimals)} ${from.symbol}"
    val sent = flow.stage == SendStage.Sent
    val cash = Holding(Dollars.LENT, "", Dollars.DECIMALS, BigInteger.ZERO)
    val yearly = feed.rate?.yearly
    val unclear = "The connection dropped. Check your activity before you try again."
    when (flow.move) {
        CashMove.Sell -> Result(flow.stage, "Selling" to "$sold for $worth", "+$worth Cash" to "for $sold", "Not sold", unclear, from, cash)
        CashMove.Start -> Result(flow.stage, "Starting" to "$worth goes to Jupiter Lend", "$worth is earning" to if (yearly == null) "With Jupiter Lend" else "${percent(yearly)} a year with Jupiter Lend", "Not started", unclear, cash)
        CashMove.Stop -> Result(flow.stage, "Stopping" to "$worth comes back from Jupiter Lend", "Earning stopped" to "$worth is back in your wallet", "Not stopped", unclear, cash)
        CashMove.TakeOut -> Result(flow.stage, "Taking it out" to "$worth comes back from Jupiter Lend", "$worth is out" to "Now you can send it.", "Not taken out", unclear, cash)
    }
    val link = flow.signature?.let { solscan(it, model.testNetwork) }
    if (sent && flow.move == CashMove.TakeOut) {
        val ready = feed.idle >= CENT
        ResultButtons(flow.stage, link, model::sendIdleCash, if (ready) "Send it" else "One moment", ready = ready)
    } else ResultButtons(flow.stage, link, model::back, if (sent && flow.move == CashMove.Sell) "See your cash" else "Done", "Back to cash")
}

@Composable
internal fun Point(icon: ImageVector, title: String, text: String, tone: Color = Tone.OnDeep) = Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), Arrangement.spacedBy(16.dp)) {
    Box(Modifier.size(26.dp), Alignment.CenterStart) { Glyph(icon, 24.dp, tone) }
    Column(Modifier.weight(1f)) {
        Label(title, style = Line)
        Gap(2)
        Label(text, style = Type.Small.copy(lineHeight = 21.sp), color = Tone.Off)
    }
}

@Composable
fun CashEarnScreen(model: AppModel) = Page {
    val flow = model.cashing ?: return@Page
    val feed = model.feed ?: return@Page
    val yearly = feed.rate?.yearly
    Checking(flow)
    SideBar("Earn", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(18)
        Label(if (yearly == null) "Earn on your cash" else "Earn ${percent(yearly)} a\u00A0year on your cash", Modifier.semantics { heading() }, Promise)
        Gap(14)
        Label("Your dollars go to Jupiter Lend, which lends them out and pays you the interest.", style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp), color = Tone.Soft)
        Gap(24)
        Point(Icons.Percent, "The rate changes", if (yearly == null) "It can go up or down any day." else "It’s ${percent(yearly, 2)} right now and can go up or down any day.")
        Point(Icons.Clock, "Take it out when you want", "Usually at once. When many people leave together, it can take longer.")
        Point(Icons.Warning, "It isn’t a bank", "Nobody insures this money. If Jupiter Lend gets hacked or fails, you could lose it.", Tone.Down)
        Gap(12)
    }
    EarnButtons(model, feed, flow)
}

@Composable
private fun ColumnScope.EarnButtons(model: AppModel, feed: Feed, flow: CashFlow) {
    val starting = flow.move == CashMove.Start
    val warning = flow.warning()
    val fee = flow.fee
    val slow = starting && warning == null && fee != null && feed.rate?.let { it.gain(feed.idle, 365) < fee } == true
    val empty = flow.available.signum() == 0
    fun shown(units: BigInteger) = if (model.hidden) HIDDEN else money(units)
    Label(
        when {
            empty && starting -> "You have no cash yet."
            warning != null -> warning
            slow -> "The fees, ${Format.total(fee ?: 0.0)}, are more than this amount earns in a year."
            starting -> (if (feed.earns()) "${shown(feed.idle)} isn’t earning yet." else "All ${shown(feed.idle)} starts earning.") + flow.fees()
            else -> (if (feed.idle >= CENT) "${shown(feed.earning)} is earning now." else "All your cash is earning now.") + flow.fees()
        },
        Modifier.fillMaxWidth().padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Type.Small,
        if (warning != null || slow) Tone.Down else Tone.Mute,
        TextAlign.Center,
    )
    when {
        empty && starting -> Pill("Add cash", model::pickCoinToSell)
        flow.ready && (!starting || feed.rate != null) -> HoldButton(if (starting) "Hold to start earning" else "Hold to stop earning", primary = starting, onDone = model::confirmCash)
        else -> Pill(if (flow.problem != null) "Not possible right now" else "Checking", {}, enabled = false)
    }
    if (starting && feed.earns()) {
        Gap(10)
        Pill("Stop earning", model::stopEarning, primary = false)
    }
}

@Composable
fun BoxScope.CashMenus(model: AppModel) {
    if (!Glassy.on) return
    val feed = model.feed
    var shown by remember { mutableStateOf(CashMenu.Add) }
    LaunchedEffect(model.cashMenu) { model.cashMenu?.let { shown = it } }
    val open = model.cashMenu != null && feed != null
    Floating(open, model::closeCashMenu, "Close") {
        if ((model.cashMenu ?: shown) == CashMenu.Add) {
            FloatHead("Add cash", null, 2)
            FloatRow(Icons.Coins, "Sell a coin", "Turn any Solana coin into cash", 1, onClick = model::pickCoinToSell)
            FloatRow(Icons.Receive, "Receive dollars", "From another wallet on Solana", 0, onClick = model::receiveCash)
        } else {
            FloatHead("Send cash", null, 2)
            FloatRow(Icons.Send, "Send ${if (model.hidden) "cash" else money(feed?.idle ?: BigInteger.ZERO)}", "Ready to send now", 1, onClick = model::sendIdleCash)
            FloatRow(Icons.Earn, "Take out more first", if (model.hidden) "The rest is earning" else "${money(feed?.earning ?: BigInteger.ZERO)} is earning", 0, onClick = model::takeCashOut)
        }
    }
}
