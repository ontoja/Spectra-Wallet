package pl.adixlink.spectra.ui

import androidx.compose.ui.draw.drawBehind
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.math.BigInteger
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.PayFlow
import pl.adixlink.spectra.PayPlan
import pl.adixlink.spectra.PayTrouble
import pl.adixlink.spectra.Screen
import pl.adixlink.spectra.SendStage
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.PayCoin
import pl.adixlink.spectra.core.PayRequest
import pl.adixlink.spectra.core.TokenInfo
import pl.adixlink.spectra.eth

@Composable
private fun left(until: Long): Long {
    val left by produceState(until - SystemClock.elapsedRealtime(), until) {
        do {
            value = until - SystemClock.elapsedRealtime()
            delay(250)
        } while (value > 0)
    }
    return left.coerceAtLeast(0)
}

private fun clock(millis: Long): String = (millis / 1000).let { if (it >= 3600) "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) else "%d:%02d".format(it / 60, it % 60) }

@Composable
private fun current(model: AppModel): PayFlow? {
    val kept = remember { arrayOfNulls<PayFlow>(1) }
    model.paying?.let { kept[0] = it }
    return kept[0]
}

@Composable
fun PayScreen(model: AppModel) {
    val flow = current(model) ?: return
    val slid = remember(flow) { Animatable(0f) }
    val request = flow.request
    val context = LocalContext.current
    var refused by remember(flow) { mutableStateOf(false) }
    fun blocked() = flow.nearby && Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
    fun open() {
        refused = false
        flow.load()
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) open() else refused = true }
    LaunchedEffect(flow) { if (blocked()) ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }
    LifecycleResumeEffect(flow) {
        if (refused && !blocked()) open()
        onPauseOrDispose {}
    }
    val trouble = if (refused) PayTrouble("Allow “Nearby devices” so Spectra can reach a store on your network.", again = false) else flow.trouble
    LaunchedEffect(trouble != null) { if (trouble != null) slid.snapTo(0f) }
    val liquid = rememberLiquid(flow) { slid.value }
    val washed by remember(flow) { derivedStateOf { slid.value > 0.08f } }
    Bars(washed) { model.screen != Screen.PayResult }
    Page(Modifier.liquid(liquid, Tone.Accent)) {
        Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Round(Icons.Close, "Close", onClick = model::back)
            if (request != null && trouble == null) Countdown(flow.endsAt)
        }
        AnimatedContent(
            if (trouble != null) 2 else if (request != null) 1 else 0,
            Modifier.weight(1f).fillMaxWidth(),
            { fadeIn(tween(260, 60)) + slideInVertically(tween(420, easing = Glide)) { it / 16 } togetherWith fadeOut(tween(140)) using null },
            label = "payment",
        ) { step ->
            Column {
                if (step == 2 && trouble != null) Trouble(model, flow, trouble.text, trouble.again, refused) { if (blocked()) ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) else open() }
                else if (step == 1 && request != null) Payment(model, flow, request, slid, liquid)
                else if (step == 0) Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
                    Pulse(Modifier.size(84.dp))
                    Gap(26)
                    Headline("Opening the payment", align = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Trouble(model: AppModel, flow: PayFlow, text: String, again: Boolean, settings: Boolean, retry: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.weight(1f).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.size(84.dp).clip(CircleShape).background(Tone.Alarm), Alignment.Center) { Glyph(Icons.Close, 38.dp, Tone.Down) }
        Gap(26)
        Headline(text, align = TextAlign.Center)
    }
    if (again) {
        Pill("Try again", retry)
        Gap(8)
    }
    if (settings) {
        Pill("Open settings", { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) })
        Gap(8)
    }
    Leave(model, flow, primary = !again && !settings)
}

@Composable
private fun Leave(model: AppModel, flow: PayFlow, primary: Boolean) {
    val activity = LocalActivity.current
    Pill(if (flow.fromBrowser) "Back to ${flow.store}" else "Back to wallet", {
        model.leavePayment()
        if (flow.fromBrowser) activity?.moveTaskToBack(true)
    }, primary = primary)
}

@Composable
private fun Countdown(until: Long) {
    val time = left(until)
    val whole = remember(until) { (until - SystemClock.elapsedRealtime()).coerceAtLeast(1) }
    val late = time < 60_000
    val tone by animateColorAsState(if (late) Tone.Down else Tone.Ink, label = "time")
    Row(
        Modifier.clip(CircleShape).background(if (late) Tone.Alarm else Tone.Surface).height(40.dp).padding(start = 12.dp, end = 16.dp).semantics(mergeDescendants = true) { contentDescription = "Time left" },
        Arrangement.spacedBy(9.dp),
        Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val line = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Tone.Track, style = line)
            drawArc(tone, -90f, -360f * (time.toFloat() / whole).coerceIn(0f, 1f), false, style = line)
        }
        Label(clock(time), style = Type.Strong.copy(fontSize = 16.sp, fontFeatureSettings = "tnum"), color = tone)
    }
}

private const val PAID_AT = 0.92f

private class Skin(val back: Color, val ink: Color)

private val PayCoin.skin: Skin
    get() = when (symbol) {
        Holding.BTC -> Skin(Color(0xFFF7931A), Color(0xFF1C0F00))
        Holding.ETH -> Skin(Color(0xFFD3D8F0), Color(0xFF12162B))
        Holding.LTC -> Skin(Color(0xFF345D9D), Color(0xFFFAFAFA))
        Holding.SOL -> Skin(Color(0xFF5EE6B0), Color(0xFF04231A))
        else -> Skin(Color(0xFF6DB3F8), Color(0xFF041A33))
    }

private val Empty = Skin(Color(0xFF1B1B1B), Color(0xFF999999))
private val CoinShape = RoundedCornerShape(26.dp)

@Composable
private fun StoreMark(flow: PayFlow, size: Dp, back: Color, modifier: Modifier = Modifier) = Box(modifier.size(size).clip(CircleShape).background(back), Alignment.Center) {
    Label(flow.store.take(1).uppercase(), style = Type.Strong.copy(fontSize = (size.value * 0.44f).sp, lineHeight = (size.value * 0.52f).sp), color = Tone.Ink)
    AnimatedVisibility(flow.logo != null, enter = fadeIn(tween(240))) { flow.logo?.let { Image(it, null, Modifier.size(size).background(Tone.Ink), contentScale = ContentScale.Crop) } }
}

@Composable
private fun ColumnScope.Payment(model: AppModel, flow: PayFlow, request: PayRequest, slid: Animatable<Float, AnimationVector1D>, liquid: Liquid) {
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val ended = left(flow.endsAt) == 0L
    LaunchedEffect(ended) { if (ended) flow.end() }
    Store(model, flow, request, liquid)
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.BottomCenter) {
        val room = maxHeight
        Box(Modifier.verticalScroll(rememberScrollState(), reverseScrolling = true)) { Cards(flow, request, slid, room) }
    }
    Gap(12)
    BasicText(
        flow.problem ?: when (flow.plan) {
            is PayPlan.Solana -> "Checked on Solana. A payment can’t be undone."
            is PayPlan.Ether -> "Checked on Ethereum. A payment can’t be undone."
            is PayPlan.Coin -> "A payment can’t be undone."
            null -> " "
        },
        Modifier.fillMaxWidth().soaked(liquid, Tone.OnAccent).defaultMinSize(minHeight = 20.dp).padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Type.Small.copy(textAlign = TextAlign.Center, color = if (flow.problem != null) Tone.Down else Tone.Mute),
    )
    Gap(12)
    Slide(if (flow.checking) "Checking" else "Slide to pay", flow.ready, slid, { liquid.covers }) {
        model.confirmPayment(activity, held = true) { scope.launch { slid.animateTo(0f, spring(1f, 300f)) } }
    }
}

@Composable
private fun Store(model: AppModel, flow: PayFlow, request: PayRequest, liquid: Liquid) {
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "details")
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        Gap(10)
        Row(
            Modifier
                .semantics(mergeDescendants = true) { stateDescription = if (open) "Details shown" else "Details hidden" }
                .press { open = !open }
                .defaultMinSize(minHeight = 48.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            StoreMark(flow, 34.dp, Tone.Raised)
            BasicText(request.store, Modifier.weight(1f, fill = false).soaked(liquid, Tone.OnAccent), Type.Title.copy(fontSize = 18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Image(Icons.Down, null, Modifier.soaked(liquid, Tone.OnAccent).size(20.dp).graphicsLayer { rotationZ = turn }, colorFilter = ColorFilter.tint(Tone.Mute))
        }
        BasicText(request.amount, Modifier.soaked(liquid, Tone.OnAccent), Type.Amount, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(24.sp, Type.Amount.fontSize, 1.sp))
        AnimatedVisibility(open, enter = expandVertically(spring(0.9f, 500f)) + fadeIn(), exit = shrinkVertically(spring(1f, 600f)) + fadeOut(tween(120))) {
            Column(Modifier.soaked(liquid, Tone.OnAccent).padding(top = 6.dp), Arrangement.spacedBy(2.dp)) {
                val coin = flow.coin
                val amount = coin?.let { request.amountIn(flow, it) }
                val worth = amount?.let { flow.usd(coin, it) }
                listOfNotNull(
                    request.note,
                    request.link.host,
                    worth?.let { "Worth $it" },
                    if (coin == null || model.hidden) null else "You have ${Format.amount(flow.owned(coin), coin.decimals)} ${coin.symbol}",
                ).forEach { Label(it, color = Tone.Mute) }
            }
        }
    }
}

private fun PayRequest.amountIn(flow: PayFlow, coin: PayCoin): BigInteger? = exact(coin) ?: flow.options.firstOrNull { it.coin === coin }?.estimate

private fun PayRequest.exact(coin: PayCoin): BigInteger? = transfer?.takeIf { it.coin === coin }?.amount

@Composable
private fun strip(): Dp = with(LocalDensity.current) { 52.dp + (Type.Strong.lineHeight.toDp() - 22.dp).coerceAtLeast(0.dp) }

private val LIFT = 18.dp
private var cardAt: Rect? = null

@Composable
private fun Cards(flow: PayFlow, request: PayRequest, slid: Animatable<Float, AnimationVector1D>, room: Dp) {
    val front = flow.coin
    val options = if (request.canChoose) flow.tiles else emptyList()
    val coins = options.map { it.coin }.reversed().filter { it !== front } + listOfNotNull(front)
    val full = strip()
    val tall = with(LocalDensity.current) { 136.dp + (Type.Strong.lineHeight.toDp() * 2.2f) }
    if (coins.isEmpty()) return
    val strip = if (coins.size == 1) full else ((room - tall) / (coins.size - 1)).coerceIn(full - 12.dp, full)
    Box(Modifier.fillMaxWidth().height(strip * (coins.size - 1) + tall)) {
        coins.forEachIndexed { index, coin ->
            key(coin.id) {
                val y by animateDpAsState(strip * index, spring(0.8f, 320f), label = "card")
                val option = options.firstOrNull { it.coin === coin }
                val shortage = option?.let(flow::shortage)
                val on = coin === front
                CoinCard(
                    flow, request, coin, shortage, on, if (on) full else strip,
                    Modifier
                        .zIndex(index.toFloat())
                        .offset { IntOffset(0, y.roundToPx()) }
                        .then(if (on) Modifier.onGloballyPositioned { cardAt = it.boundsInRoot() } else Modifier)
                        .graphicsLayer { translationY = slid.value * ((if (on) 0.dp else strip * (coins.size - 1) - y) - LIFT).toPx() }
                        .fillMaxWidth()
                        .height(tall)
                        .semantics(mergeDescendants = true) {
                            selected = on
                            contentDescription = "Pay with ${coin.symbol}"
                        }
                        .press(option != null && shortage == null && (!on || flow.plan == null && !flow.checking), Role.RadioButton) { flow.pick(coin) },
                )
            }
        }
    }
}

@Composable
private fun CoinCard(flow: PayFlow, request: PayRequest, coin: PayCoin, shortage: String?, on: Boolean, strip: Dp, modifier: Modifier) {
    val skin = if (shortage != null && !on) Empty else coin.skin
    val back by animateColorAsState(skin.back, tween(260), label = "card")
    val plan = flow.plan.takeIf { on }
    Column(modifier.frost(skin !== Empty, 26.dp, 1f, stirs = false).clip(CoinShape).background(back).then(if (on) Modifier else Modifier.border(1.dp, Tone.Ground, CoinShape)).padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().height(strip), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.graphicsLayer { alpha = if (skin === Empty) 0.5f else 1f }.clip(CircleShape).background(Tone.Ink).padding(2.dp)) { CoinMark(coin.holding(), 26) }
            Label(coin.name, Modifier.weight(1f), Type.Strong, skin.ink)
            val side = if (on) if (flow.checking) "Checking" else null else shortage ?: flow.options.firstOrNull { it.coin === coin }?.estimate?.let { "${Format.amount(it, coin.decimals)} ${coin.symbol}" }
            if (side != null) Label(side, style = Type.Strong.copy(fontSize = 15.sp), color = skin.ink)
        }
        if (!on) return@Column
        Spacer(Modifier.weight(1f))
        val exact = request.exact(coin)
        request.amountIn(flow, coin)?.let {
            BasicText(figure(it, coin, rough = exact == null), style = Type.Display.copy(color = skin.ink), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(16.sp, 34.sp, 1.sp))
        }
        Gap(6)
        if (plan != null) {
            CardRow("Network fee", fee(flow, coin, plan), skin.ink)
            if (plan is PayPlan.Solana && plan.transfer.accountCost > 0) CardRow("Opens the store’s token account", exact(BigInteger.valueOf(plan.transfer.accountCost), Holding.SOL, Holding.SOL_DECIMALS), skin.ink)
        } else CardRow("Network fee", if (flow.checking) "Checking" else "", skin.ink)
        Gap(16)
    }
}

@Composable
private fun CardRow(name: String, value: String, ink: Color) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    Label(name, Modifier.weight(1f), Type.Body.copy(fontSize = 15.sp, lineHeight = 20.sp), ink)
    Label(value, style = Type.Strong.copy(fontSize = 15.sp, lineHeight = 20.sp), color = ink, align = TextAlign.End)
}

private fun fee(flow: PayFlow, coin: PayCoin, plan: PayPlan): String {
    val sol = plan is PayPlan.Solana
    val units = if (plan is PayPlan.Ether) eth(plan.fee) else exact(plan.fee, if (sol) Holding.SOL else coin.symbol, if (sol) Holding.SOL_DECIMALS else coin.decimals)
    return listOfNotNull(units, flow.usdFee(coin, plan.fee)?.let { "($it)" }).joinToString(" ")
}

private fun exact(units: BigInteger, symbol: String, decimals: Int) = "${Format.exact(units, decimals)} $symbol"

private fun figure(amount: BigInteger, coin: PayCoin, rough: Boolean) = if (rough) "about ${Format.amount(amount, coin.decimals)} ${coin.symbol}" else "${Format.exact(amount, coin.decimals)} ${coin.symbol}"

private fun PayCoin.holding() = Holding(mint, "", decimals, BigInteger.ZERO, info = TokenInfo(name, symbol, null, null, verified = true), chain = chain)

@Composable
private fun Slide(text: String, enabled: Boolean, slid: Animatable<Float, AnimationVector1D>, covered: () -> Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(enabled) { if (!enabled && slid.value < 1f) slid.animateTo(0f, spring(1f, 400f)) }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .systemGestureExclusion()
            .height(64.dp)
            .frost(enabled, 32.dp, 1f)
            .clip(CircleShape)
            .background(Tone.Surface)
            .drawBehind { if (slid.value > 0f) candy(0f, 32.dp.toPx() + slid.value * (size.width - 64.dp.toPx()), 0.85f) }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (!enabled) disabled()
                onClick(text) {
                    if (enabled) done()
                    enabled
                }
            },
        Alignment.CenterStart,
    ) {
        val span = with(LocalDensity.current) { (maxWidth - 64.dp).toPx() }
        Label(text, Modifier.fillMaxWidth().graphicsLayer { alpha = (1 - slid.value * 2).coerceIn(0f, 1f) * if (enabled) 1f else 0.5f }, Type.Button.copy(fontSize = 17.sp), align = TextAlign.Center)
        Box(
            Modifier
                .offset { IntOffset((4.dp.toPx() + slid.value * span).roundToInt(), 0) }
                .testTag("slide")
                .draggable(
                    rememberDraggableState { by ->
                        scope.launch {
                            val before = slid.value
                            slid.snapTo((before + by / span).coerceIn(0f, 1f))
                            if ((before < PAID_AT) != (slid.value < PAID_AT)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    },
                    Orientation.Horizontal,
                    enabled,
                    onDragStopped = {
                        scope.launch {
                            if (slid.value < PAID_AT) slid.animateTo(0f, spring(0.8f, 380f))
                            else {
                                slid.animateTo(1f, tween(90))
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                withTimeoutOrNull(900) { snapshotFlow(covered).first { it } }
                                done()
                            }
                        }
                    },
                )
                .size(56.dp)
                .clip(CircleShape)
                .background(if (enabled) Tone.Accent else Tone.Track),
            Alignment.Center,
        ) { Glyph(Icons.Arrow, 24.dp, if (enabled) Tone.OnAccent else Tone.Mute) }
    }
}

@Composable
fun PayResultScreen(model: AppModel) {
    val flow = current(model) ?: return
    val plan = flow.plan ?: return
    val coin = flow.coin ?: return
    val haptics = LocalHapticFeedback.current
    val stage = flow.stage
    val lost = stage is SendStage.NotSent
    val bright = !lost && stage != SendStage.Unclear
    val back by animateColorAsState(if (bright) Tone.Accent else Tone.Ground, tween(420), label = "back")
    val ink by animateColorAsState(if (bright) Tone.OnAccent else Tone.Ink, tween(420), label = "ink")
    val what = "${Format.exact(plan.amount, coin.decimals)} ${coin.symbol}"
    val wait = when (coin.chain) {
        Chain.Bitcoin -> "about 20 minutes"
        Chain.Litecoin -> "about 10 minutes"
        Chain.Ethereum -> "about 6 minutes"
        Chain.Solana -> "a few seconds"
    }
    val (title, text) = when (stage) {
        SendStage.Sending, null -> "Paying" to "$what is on its way to ${flow.store}. It usually takes ${if (coin.chain == Chain.Ethereum) "up to a minute" else "a few seconds"}."
        SendStage.Sent -> when {
            coin.chain == Chain.Solana || flow.settled -> "Paid" to "${flow.store} got $what."
            flow.noticed -> "Payment sent" to "${flow.store} sees your $what and is waiting for ${coin.name} to confirm it. This takes $wait, and you can leave now."
            else -> "Payment sent" to "$what is on its way to ${flow.store}. ${coin.name} confirms it in $wait, and you can leave now."
        }
        SendStage.Unclear -> "Not confirmed yet" to "The connection dropped while paying $what. Don’t pay again yet, Spectra is still checking."
        is SendStage.NotSent -> "Not paid" to stage.reason
    }
    val fly = remember { Animatable(0f) }
    LaunchedEffect(flow) {
        delay(140)
        fly.animateTo(1f, tween(620, easing = CubicBezierEasing(0.5f, 0f, 0.2f, 1f)))
    }
    val landed = fly.value == 1f
    Bars(bright) { true }
    var mark by remember { mutableStateOf<Offset?>(null) }
    val card = remember { cardAt }
    val request = flow.request
    Box(Modifier.fillMaxSize().background(back)) {
        Flurry(mark, landed && stage == SendStage.Sent)
        if (!landed && card != null && request != null) with(LocalDensity.current) {
            CoinCard(
                flow, request, coin, null, true, strip(),
                Modifier
                    .clearAndSetSemantics {}
                    .graphicsLayer {
                        val to = mark ?: card.center
                        translationX = card.left + (to.x - card.center.x) * fly.value
                        translationY = card.top - LIFT.toPx() + (to.y - card.center.y + LIFT.toPx()) * fly.value
                        scaleX = 1 - fly.value * 0.82f
                        scaleY = scaleX
                    }
                    .size(card.width.toDp(), card.height.toDp()),
            )
        }
        Page {
            Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
                Box(Modifier.size(148.dp).onGloballyPositioned { mark = it.boundsInRoot().center }.graphicsLayer { alpha = (fly.value * 4).coerceIn(0f, 1f) }, Alignment.Center) {
                    Ring(landed && (stage == SendStage.Sent || lost), if (lost) Tone.Down else ink)
                    StoreMark(flow, 112.dp, if (bright) Tone.OnAccent else Tone.Raised, Modifier.graphicsLayer {
                        val bump = 1 + 0.1f * sin(((fly.value - 0.8f) / 0.2f).coerceIn(0f, 1f) * PI.toFloat())
                        scaleX = bump
                        scaleY = bump
                    })
                    androidx.compose.animation.AnimatedVisibility(landed && (stage == SendStage.Sent || lost), Modifier.align(Alignment.BottomEnd), scaleIn(spring(0.45f, 420f), 0f), fadeOut()) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(back).padding(4.dp).clip(CircleShape).background(if (lost) Tone.Down else Tone.Ink), Alignment.Center) {
                            Glyph(if (lost) Icons.Close else Icons.Check, 22.dp, Tone.OnAccent)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().graphicsLayer { alpha = ((fly.value - 0.7f) / 0.3f).coerceIn(0f, 1f) }.semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Gap(28)
                    Label(title, style = Type.Display.copy(fontSize = 38.sp, lineHeight = 44.sp), color = ink, align = TextAlign.Center)
                    Gap(10)
                    Label(text, Modifier.defaultMinSize(minHeight = with(LocalDensity.current) { 69.sp.toDp() }).padding(horizontal = 12.dp), Type.Body.copy(fontSize = 17.sp, lineHeight = 23.sp), if (bright) ink else Tone.Mute, TextAlign.Center)
                }
            }
            if (coin.chain != Chain.Solana && !lost) Box(Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp)) {
                if (stage == SendStage.Sent || stage == SendStage.Unclear) flow.explorer()?.let { (site, link) -> ExplorerLink(site, link, ink) }
            }
            if (lost) {
                Pill("Try again", model::retryPayment)
                Gap(8)
            }
            Leave(model, flow, primary = stage == SendStage.Unclear)
        }
    }
}

@Composable
private fun Bars(bright: Boolean, reset: () -> Boolean) {
    val window = LocalActivity.current?.window ?: return
    fun light(on: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        isAppearanceLightStatusBars = on
        isAppearanceLightNavigationBars = on
    }
    DisposableEffect(window, bright) {
        light(bright)
        onDispose { if (reset()) light(false) }
    }
}

@Composable
private fun Ring(closed: Boolean, color: Color) {
    val spin = rememberInfiniteTransition("ring")
    val turn by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), "turn")
    val sweep by animateFloatAsState(if (closed) 360f else 80f, tween(420, easing = Glide), label = "sweep")
    Canvas(Modifier.size(140.dp)) {
        val line = 5.dp.toPx()
        val box = Size(size.width - line, size.height - line)
        drawArc(color.copy(alpha = 0.18f), 0f, 360f, false, Offset(line / 2, line / 2), box, style = Stroke(line))
        drawArc(color, turn - 90f, sweep, false, Offset(line / 2, line / 2), box, style = Stroke(line, cap = StrokeCap.Round))
    }
}
