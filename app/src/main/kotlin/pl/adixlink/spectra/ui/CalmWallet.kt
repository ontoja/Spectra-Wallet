package pl.adixlink.spectra.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.EtherStakeFlow
import pl.adixlink.spectra.Feed
import pl.adixlink.spectra.Screen
import pl.adixlink.spectra.StakeFlow
import pl.adixlink.spectra.StakeKind
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Range
import pl.adixlink.spectra.core.Reading

private val Huge = Type.Display.copy(fontSize = 74.sp, lineHeight = 82.sp, letterSpacing = (-0.03).em, textAlign = TextAlign.Center)
private val Cost = Huge.copy(fontSize = 66.sp, lineHeight = 74.sp)

@Composable
private fun Number(value: String, style: TextStyle, modifier: Modifier = Modifier) =
    BasicText(value, modifier, style, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(26.sp, style.fontSize, 1.sp))

@Composable
fun HomeBalance(model: AppModel, feed: Feed, value: String, now: Reading?, empty: Boolean) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val note = when {
        feed.offline -> "No connection"
        model.testNetwork -> "Test network"
        else -> null
    }
    Box(Modifier.arrive(1).height(50.dp), Alignment.Center) {
        if (note != null) Box(Modifier.panel(CircleShape, Tone.Knob).padding(horizontal = 14.dp, vertical = 5.dp)) { Label(note, style = Type.Small.copy(fontWeight = FontWeight.Medium), color = Tone.Soft) }
    }
    Column(
        Modifier.arrive(1).press(onClick = model::toggleHidden).semantics { contentDescription = if (model.hidden) "Show amounts" else "Hide amounts" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Number(value, Huge)
        Gap(6)
        when {
            now != null && !empty -> Label("${if (model.hidden) Format.percent(now.percent) else Format.signedUsd(now.change)} today", style = Type.Name, color = tone(now.percent))
            feed.holding(Holding.SOL) != null && feed.total == null -> Label("Prices aren’t available right now", style = Type.Name, color = Tone.Mute)
            else -> Label(" ", style = Type.Name)
        }
    }
    Gap(40)
}

@Composable
private fun Rounds(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)) { content() }

@Composable
fun HomeActions(model: AppModel, ready: Boolean) = Rounds(Modifier.arrive(2).padding(bottom = 28.dp)) {
    RoundAction("Send", Icons.Send, ready) { model.openSend() }
    RoundAction("Receive", Icons.Receive) { model.openReceive() }
    RoundAction("Swap", Icons.Swap, description = "Swap coins") { model.openTab(Screen.Swap) }
}

@Composable
fun ChartKeys(range: Range, sticks: Boolean, onSticks: () -> Unit, onPick: (Range) -> Unit) = Row(Modifier.knobs().fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    Range.entries.forEach { option ->
        val on = option == range
        Box(
            Modifier.weight(1f).semantics { selected = on }.press(role = Role.RadioButton) { onPick(option) }.clip(CircleShape).background(if (on) Tone.Raised else Color.Transparent).height(44.dp),
            Alignment.Center,
        ) { Label(option.label, style = Type.Strong.copy(fontSize = 15.sp), color = if (on) Tone.Ink else Tone.Off) }
    }
    Box(Modifier.press(onClick = onSticks).panel(CircleShape).size(44.dp), Alignment.Center) {
        Glyph(if (sticks) Icons.Line else Icons.Candles, 20.dp, label = if (sticks) "Hide candles" else "Show candles")
    }
}

@Composable
fun CalmAsset(model: AppModel, feed: Feed, holding: Holding, owned: Boolean, stakes: StakeFlow?, pool: StakeFlow?, lido: EtherStakeFlow?, drag: Animatable<Float, *>, docked: Boolean) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val list = rememberLazyListState()
    val price = holding.price
    Box(
        Modifier.knobs().fillMaxWidth().height(56.dp).draggable(
            rememberDraggableState { delta -> scope.launch { drag.snapTo(maxOf(0f, drag.value + delta)) } },
            Orientation.Vertical,
            onDragStopped = { speed -> if (drag.value > with(density) { 120.dp.toPx() } || speed > 2_000f) model.back() else drag.animateTo(0f, spring(0.8f, 500f)) },
        ),
    ) {
        Round(Icons.Back, "Back", Modifier.align(Alignment.CenterStart), onClick = model::back)
        Row(Modifier.align(Alignment.Center).padding(horizontal = 60.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            CoinMark(holding, 30)
            BasicText(holding.name, style = Type.Name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Round(Icons.Out, explorerName(model, holding), Modifier.align(Alignment.CenterEnd)) {
            explorerPage(model, holding)?.let { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.bleed(20.dp).fillMaxSize().sheet(list), list, contentPadding = PaddingValues(horizontal = 20.dp)) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    if (price != null) TokenChart(model, feed, holding.id) { now, picked -> Price(picked?.price ?: price, picked ?: now, picked != null) }
                    else Label("There is no price for this token.", Modifier.fillMaxWidth().padding(vertical = 28.dp), color = Tone.Mute, align = TextAlign.Center)
                    Gap(24)
                    Rounds {
                        val some = holding.amount.signum() > 0
                        if (owned) RoundAction("Send", Icons.Send, some) { model.openSend(holding) }
                        RoundAction("Receive", Icons.Receive) { model.openReceive(holding.chain) }
                        when {
                            !owned -> Unit
                            holding.id == Holding.SOL -> RoundAction("Stake", Icons.Layers, some) { model.openStake(StakeKind.Native) }
                            lido != null && holding.mint == null -> RoundAction("Stake", Icons.Layers, (lido.free?.signum() ?: 0) > 0) { model.openEtherStake(false) }
                            holding.solana -> RoundAction("Swap", Icons.Swap, some) { model.openSwap(holding) }
                        }
                    }
                    Gap(24)
                    if (owned) {
                        Owned(model, holding)
                        Gap(10)
                        PositionFacts(model, feed, holding, pool)
                    } else AboutFacts(holding, pool)
                    if (stakes != null && pool == null) SolStakes(model, stakes)
                    if (lido != null) EtherWithdrawals(model, lido)
                    if (owned) {
                        Gap(20)
                        Label("Activity", style = Type.Section)
                    }
                }
            }
            if (owned) history(model, feed, holding)
            item { Gap(if (docked) 96 else 24) }
        }
        if (docked) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(84.dp).background(Brush.verticalGradient(0f to Color.Transparent, 0.38f to Tone.Ground)))
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), Arrangement.spacedBy(10.dp)) { AssetButtons(model, holding, owned, pool, lido) }
        }
    }
}

@Composable
private fun Price(price: Double, reading: Reading?, picked: Boolean) = Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Number(Format.usd(price), Cost)
    Gap(4)
    Label(
        reading?.let { "${Format.signedUsd(it.change)} (${Format.percent(it.percent)})${if (picked) "" else " ${it.age}"}" } ?: " ",
        style = Type.Title.copy(lineHeight = 24.sp),
        color = reading?.let { tone(it.percent) } ?: Tone.Mute,
    )
}

@Composable
private fun Owned(model: AppModel, holding: Holding) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
    val hidden = model.hidden
    val value = holding.value
    val change = holding.info?.change
    val amount = "${Format.amount(holding.amount, holding.decimals)} ${holding.symbol}"
    Column(Modifier.weight(1f)) {
        Label(if (holding.trusted) "You have" else "You have, unverified", style = Type.Small, color = if (holding.trusted) Tone.Mute else Tone.Down)
        BasicText(if (hidden) HIDDEN else value?.let(Format::usd) ?: amount, style = Type.Display.copy(fontSize = 28.sp), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(18.sp, 28.sp, 1.sp))
    }
    if (value != null) Column(horizontalAlignment = Alignment.End) {
        Label(if (hidden) HIDDEN else amount, style = Type.Name)
        if (change != null) Label("${if (hidden) Format.percent(change) else Format.signedUsd(value - value / (1 + change / 100))} today", style = Type.Small, color = tone(change))
    }
}
