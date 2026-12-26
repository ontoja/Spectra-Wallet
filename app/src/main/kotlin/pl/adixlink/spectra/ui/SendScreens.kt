package pl.adixlink.spectra.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.launch
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.NameStep
import pl.adixlink.spectra.SendStage
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import java.math.BigDecimal
import java.math.BigInteger

@Composable
fun recipientLine(to: String, named: NameStep.Found?): String {
    val title = named?.takeIf { it.address == to }?.title ?: LocalNicks.current?.title(to) ?: return Address.short(to)
    return "$title, ${Address.short(to)}"
}

fun Holding.usd(raw: BigInteger): String? = price?.let { Format.usd(BigDecimal(raw, decimals).toDouble() * it) }

private val SHARES = listOf(0.25f to "25%", 0.5f to "50%", 0.75f to "75%")


@Composable
fun PickAssetScreen(model: AppModel) = Page {
    if (Glassy.on) return@Page CalmPick(model)
    var typed by rememberSaveable { mutableStateOf("") }
    var network by rememberSaveable { mutableStateOf("All") }
    val all = model.feed?.assets.orEmpty().filter { it.amount.signum() > 0 }
    val query = typed.trim().lowercase()
    val names = listOf("All") + all.map { it.chain.name }.distinct()
    val shown = all.filter { (network == "All" || it.chain.name == network) && (query.isEmpty() || it.name.lowercase().contains(query) || it.symbol.lowercase().contains(query)) }
    SideBar("Send", model::back, close = !model.changingAsset)
    Gap(10)
    SearchField(typed, { typed = it }, "Search", "Search your coins")
    if (names.size > 2) {
        Gap(12)
        NetworkTabs(names, network) { network = it }
    }
    Gap(8)
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list, contentPadding = spread()) {
        items(shown, key = { it.id }) { coin -> SendCoinRow(coin, model.hidden) { model.openSend(coin) } }
        if (shown.isEmpty()) item { Label(if (all.isEmpty()) "Nothing to send yet." else "Nothing matches “${typed.trim()}”.", Modifier.padding(horizontal = 4.dp, vertical = 16.dp), color = Tone.Mute) }
    }
}

@Composable
fun SendScreen(model: AppModel) = Page {
    val flow = model.sending ?: return@Page
    val recipient = flow.recipient
    SideBar("Send ${flow.holding.symbol}", model::back)
    RecipientPage(
        text = flow.to,
        recipient = recipient,
        coin = Holding.sol(BigInteger.ZERO),
        recent = model.feed?.recipients.orEmpty().take(6),
        description = "Solana address",
        note = when {
            flow.problem != null -> flow.problem
            flow.to.isEmpty() -> null
            recipient == null -> "This isn’t a Solana address."
            model.feed?.sentTo(recipient) == true -> "You sent to this address recently."
            else -> "You haven’t sent here recently. Check the whole address, not just both ends."
        },
        problem = flow.problem != null,
        busy = flow.checking,
        onChange = { flow.address(it) },
        onScan = model::openScan,
        read = { Address.read(it) ?: it },
        onRecent = model::sendToRecent,
        onContinue = model::continueSend,
        at = { model.feed?.sentAt(Chain.Solana, it) },
        name = flow.name,
    )
}

@Composable
fun SendAmountScreen(model: AppModel) = Page {
    val flow = model.sending ?: return@Page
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
        quiet = null,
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
        model::reviewSend,
        enabled = flow.amount.signum() > 0 && !over && !flow.checking,
    )
}

@Composable
fun ReviewSendScreen(model: AppModel) = Page {
    val flow = model.sending ?: return@Page
    val plan = flow.plan ?: return@Page
    val holding = plan.holding
    val feed = model.feed
    fun tokens(raw: BigInteger) = "${Format.exact(raw, holding.decimals)} ${holding.symbol}"
    fun sol(lamports: Long) = "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"
    val costs = plan.fee + plan.tip + plan.accountCost
    val solPrice = feed?.holding(Holding.SOL)?.price
    if (Glassy.on) {
        SideBar("Review", model::back)
        val left = if (holding.mint == null) BigInteger.valueOf(plan.solLeft) else holding.amount - plan.amount
        return@Page CalmReview(
            holding,
            holding.usd(plan.amount),
            tokens(plan.amount),
            plan.to,
            feed?.sentTo(plan.to) == true,
            flow.speed.label + if (plan.tip > 0) ", through Jito" else "",
            model::openSpeed,
            listOfNotNull(
                (if (plan.tip > 0) "Network fee and tip" else "Network fee") to cost(solPrice?.let { it * (plan.fee + plan.tip) / 1e9 }, sol(plan.fee + plan.tip)),
                if (plan.accountCost > 0) "Opens their token account" to cost(solPrice?.let { it * plan.accountCost / 1e9 }, sol(plan.accountCost)) else null,
                if (plan.arrives != plan.amount) "They get" to tokens(plan.arrives) else null,
                "Left in ${holding.name}" to if (model.hidden) HIDDEN else holding.usd(left) ?: "${Format.amount(left, holding.decimals)} ${holding.symbol}",
            ),
            if (plan.newRecipient) "This address was never used before. Make sure it’s right." else null,
            flow.checking,
            model::confirmSend,
            flow.problem,
            flow.name.found,
            model.fromComputer,
        )
    }
    SideBar("Review send", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        BigWorth(holding.usd(plan.amount), tokens(plan.amount))
        val seen = feed?.sentTo(plan.to) == true
        ReviewRow("Recipient", recipientLine(plan.to, flow.name.found)) {
            Label(plan.to, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium))
            Gap(6)
            Label(if (plan.newRecipient) "This address was never used before." else if (seen) "You sent here recently." else "Not in your recent activity.", style = Type.Small, color = if (plan.newRecipient) Tone.Down else Tone.Mute)
        }
        Line()
        val speed = flow.speed.label + if (plan.tip > 0) ", through Jito" else ""
        ReviewRow("Speed", speed, description = "Speed, $speed", onClick = model::openSpeed)
        Line()
        ReviewRow("Network fee", "SOL • " + feeWorth(solPrice?.let { it * costs / 1e9 }, sol(costs))) {
            Fact("Network fee", sol(plan.fee))
            if (plan.tip > 0) Fact("Jito tip", sol(plan.tip))
            if (plan.accountCost > 0) Fact("Opens their token account", sol(plan.accountCost))
            if (plan.arrives != plan.amount) Fact("They get", tokens(plan.arrives))
            Fact("Left in your wallet", if (model.hidden) HIDDEN else if (holding.mint == null) sol(plan.solLeft) else tokens(holding.amount - plan.amount))
        }
        Line()
        ReviewRow("Sending", tokens(plan.amount))
        Gap(12)
    }
    Label("Simulated on Solana just now. You can’t undo a transaction once it’s sent.", Modifier.fillMaxWidth().padding(horizontal = 8.dp), Type.Small, align = TextAlign.Center)
    Gap(12)
    HoldButton(if (flow.checking) "Checking" else "Hold to send", !flow.checking, model::confirmSend)
}

@Composable
fun ColumnScope.AmountEntry(
    text: String,
    worth: String?,
    over: Boolean,
    part: Float,
    free: String,
    point: Boolean,
    note: String?,
    quiet: String?,
    onShare: (Float) -> Unit,
    onMax: () -> Unit,
    onKey: (Char) -> Unit,
    onErase: () -> Unit,
) {
    val small = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 860.dp
    val haptics = LocalHapticFeedback.current
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        Rolling(text, if (small) Type.Total else Type.Amount, Modifier.shake(over))
        Gap(2)
        Label(worth ?: " ", style = Type.Body.copy(fontSize = 17.sp), color = Tone.Mute)
        Gap(if (small) 14 else 22)
        Label(free, style = Type.Small, color = if (over) Tone.Down else Tone.Mute)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        SHARES.forEach { (share, label) ->
            Chip(label, abs(part - share) < 0.005f) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onShare(share)
            }
        }
        Chip("Max", part >= 0.999f) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onMax()
        }
    }
    Box(Modifier.fillMaxWidth().defaultMinSize(minHeight = if (small) 40.dp else 52.dp), Alignment.Center) {
        Label(note ?: quiet ?: " ", Modifier.padding(horizontal = 8.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (note != null) Tone.Down else Tone.Mute, TextAlign.Center)
    }
    Keypad(point, if (small) 50 else 58, onKey, onErase)
}

@Composable
fun Modifier.shake(active: Boolean): Modifier {
    val swing = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (active) {
            swing.snapTo(1f)
            swing.animateTo(0f, tween(420, easing = LinearEasing))
        }
    }
    return graphicsLayer { translationX = sin(swing.value * 18f) * swing.value * 10.dp.toPx() }
}

@Composable
fun Rolling(text: String, style: TextStyle, modifier: Modifier, faded: Boolean = false, color: Color = Tone.Ink) = BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics { this.text = AnnotatedString(text) }, Alignment.Center) {
    val measurer = rememberTextMeasurer()
    val full = remember(text, style) { text.sumOf { measurer.measure(it.toString(), style, softWrap = false).size.width } }
    val fit by animateFloatAsState(minOf(1f, constraints.maxWidth / full.toFloat()), spring(stiffness = Spring.StiffnessMediumLow), label = "fit")
    val fitted = style.copy(fontSize = style.fontSize * fit)
    Row(Modifier.height(with(LocalDensity.current) { style.lineHeight.toDp() }).wrapContentWidth(Alignment.CenterHorizontally, unbounded = true), verticalAlignment = Alignment.CenterVertically) {
        val digits = text.substringBefore(' ').length
        text.forEachIndexed { i, letter ->
            key(if (i < digits) i else i - digits - 100) {
                val seen = remember { MutableTransitionState(i >= digits || text.startsWith("0 ") || faded) }.apply { targetState = true }
                AnimatedVisibility(seen, enter = fadeIn(tween(160)) + slideInVertically(spring(0.7f, 600f)) { it / 2 }) {
                    AnimatedContent(letter, transitionSpec = { fadeIn(tween(120)) + slideInVertically(tween(180)) { it / 3 } togetherWith fadeOut(tween(90)) using null }, label = "letter") {
                        Label("$it", style = fitted.copy(color = if (faded && Glassy.on) Tone.Empty else if (faded || i >= digits && !Glassy.on) Tone.Mute else color))
                    }
                }
            }
        }
    }
}

@Composable
fun Keypad(point: Boolean, row: Int, onKey: (Char) -> Unit, onErase: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf("123", "456", "789", ".0<").forEach { line ->
            Row {
                line.forEach { key ->
                    val enabled = key != '.' || point
                    Box(
                        Modifier.weight(1f).press(enabled) {
                            haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                            if (key == '<') onErase() else onKey(key)
                        }.height(row.dp).semantics { if (key == '.') contentDescription = "Decimal point" },
                        Alignment.Center,
                    ) {
                        when {
                            key == '<' -> Glyph(Icons.Delete, 26.dp, label = "Delete")
                            enabled -> Label("$key", style = Type.Key)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HoldButton(text: String, enabled: Boolean = true, onDone: () -> Unit, primary: Boolean = true) = HoldButton(text, enabled, remember { Animatable(0f) }, primary, onDone)

@Composable
fun HoldButton(text: String, enabled: Boolean, progress: Animatable<Float, AnimationVector1D>, primary: Boolean = true, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val done by rememberUpdatedState(onDone)
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (Glassy.on) 58.dp else 56.dp)
            .snowcap(28.dp, text.hashCode())
            .frost(enabled, 28.dp)
            .clip(CircleShape)
            .background(if (primary) Tone.Accent else Tone.Button)
            .drawBehind {
                drawRect(if (Glassy.on) Tone.Fill else Tone.AccentDeep, size = Size(size.width * progress.value, size.height))
                candy(0f, size.width * progress.value, 0.55f)
            }
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
                onClick(text) {
                    if (enabled) done()
                    enabled
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    val filling = scope.launch {
                        progress.animateTo(1f, tween(900, easing = LinearEasing))
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        done()
                    }
                    waitForUpOrCancellation()
                    if (progress.value < 1f) {
                        filling.cancel()
                        scope.launch { progress.animateTo(0f, tween(150)) }
                    }
                }
            },
        Alignment.Center,
    ) { Label(text, style = if (Glassy.on) Type.Title else Type.Button, color = if (Glassy.on && progress.value > 0f || !primary) Color.White else Tone.OnAccent) }
}

@Composable
fun SendResultScreen(model: AppModel) = Page {
    val flow = model.sending ?: return@Page
    val plan = flow.plan ?: return@Page
    val what = "${Format.exact(plan.amount, plan.holding.decimals)} ${plan.holding.symbol}"
    if (Glassy.on) {
        val short = round(plan.holding.usd(plan.amount) ?: what)
        Result(
            flow.stage,
            doing = "Sending $short" to "$what to ${flow.called}",
            done = "$short sent" to "$what to ${flow.called}",
            failed = "Not sent",
            unclear = "The connection dropped while sending $what. Check your activity before you send again.",
            coin = plan.holding,
        )
        return@Page ResultButtons(flow.stage, flow.signature?.let { solscan(it, model.testNetwork) }, model::back)
    }
    Result(
        flow.stage,
        doing = "Sending" to "$what is on its way to ${flow.called}. It usually takes a few seconds.",
        done = "Sent" to "$what arrived at ${flow.called}.",
        failed = "Not sent",
        unclear = "The connection dropped while sending $what. Check your activity before you send again.",
    )
    Pill("Back to wallet", model::back)
}

@Composable
fun ColumnScope.Result(stage: SendStage?, doing: Pair<String, String>, done: Pair<String, String>, failed: String, unclear: String, coin: Holding? = null, other: Holding? = null) {
    val (title, text) = when (stage) {
        SendStage.Sent -> done
        SendStage.Unclear -> "Not confirmed yet" to unclear
        is SendStage.NotSent -> failed to stage.reason
        SendStage.Sending, null -> doing
    }
    if (Glassy.on) return CalmResult(stage, title, text, coin, other)
    Column(Modifier.weight(1f).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.Center, Alignment.CenterHorizontally) {
        AnimatedContent(
            stage ?: SendStage.Sending,
            Modifier.size(96.dp),
            { scaleIn(spring(0.5f, 380f), 0.3f) + fadeIn(tween(120)) togetherWith fadeOut(tween(160)) using null },
            Alignment.Center,
            "result",
        ) { shown ->
            val sent = shown == SendStage.Sent
            val lost = shown is SendStage.NotSent
            Box(Modifier.size(96.dp), Alignment.Center) {
                if (shown == SendStage.Sending) Pulse(Modifier.size(84.dp))
                else Box(Modifier.size(84.dp).clip(CircleShape).background(if (sent) Tone.Accent else if (lost) Tone.Alarm else Tone.Raised), Alignment.Center) {
                    Glyph(if (sent) Icons.Check else if (lost) Icons.Close else Icons.Send, 38.dp, if (sent) Tone.OnAccent else if (lost) Tone.Down else Tone.Ink)
                }
            }
        }
        Gap(26)
        Label(title, style = Type.Display, align = TextAlign.Center)
        Gap(10)
        Label(text, Modifier.padding(horizontal = 12.dp), Type.Body.copy(fontSize = 17.sp, lineHeight = 23.sp), Tone.Mute, TextAlign.Center)
    }
}
