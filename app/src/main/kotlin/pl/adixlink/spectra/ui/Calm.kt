package pl.adixlink.spectra.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.SendStage
import pl.adixlink.spectra.core.Holding
import kotlin.math.abs

private val Rise = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)
private val Under = Type.Body.copy(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
private val Caption = Type.Strong.copy(fontSize = 15.sp, lineHeight = 20.sp)
private val Sum = Type.Display.copy(fontSize = 80.sp, lineHeight = 88.sp, letterSpacing = (-0.03).em)
private val Lower = Sum.copy(fontSize = 64.sp, lineHeight = 72.sp)

@Composable
fun lowScreen(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 860.dp

@Composable
fun Step(text: String, modifier: Modifier = Modifier) = BasicText(
    text,
    modifier.fillMaxWidth().padding(top = 18.dp, bottom = 14.dp).semantics { heading() },
    Type.Step,
    maxLines = 1,
    softWrap = false,
    autoSize = TextAutoSize.StepBased(24.sp, Type.Step.fontSize, 1.sp),
)

@Composable
fun RoundAction(name: String, icon: ImageVector, enabled: Boolean = true, description: String? = null, wide: Int = 84, onClick: () -> Unit) = Column(
    Modifier.width(wide.dp).press(enabled, onClick = onClick),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterHorizontally,
) {
    Box(Modifier.snowcap(31.dp, name.hashCode()).frost(enabled, 31.dp).clip(CircleShape).background(Tone.Deep).size(62.dp), Alignment.Center) { Glyph(icon, 24.dp, Tone.OnDeep) }
    Label(name, if (description == null) Modifier else Modifier.clearAndSetSemantics { contentDescription = description }, Caption, if (enabled) Tone.Ink else Tone.Empty)
}

@Composable
fun CoinLine(coin: Holding, under: String, value: String?, modifier: Modifier = Modifier, picked: Boolean = false, change: String? = null, shared: String? = null, tone: Color = Tone.Mute, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().press(onClick = onClick).height(80.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    CoinMark(coin, 50, (if (shared == null) Modifier else Modifier.shared(shared)).bauble())
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(coin.name, Modifier.weight(1f, fill = false), Type.Name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (picked) Glyph(Icons.Check, 18.dp, Tone.Accent, "Chosen")
        }
        BasicText(under, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Column(horizontalAlignment = Alignment.End) {
        if (value != null) Label(value, style = Type.Name)
        if (change != null) Label(change, style = Type.Small, color = tone)
    }
}

private val LocalRise = compositionLocalOf<Transition<EnterExitState>?> { null }

@Composable
private fun Modifier.rise(order: Int): Modifier {
    val transition = LocalRise.current ?: return this
    val shown by transition.animateFloat({ if (targetState == EnterExitState.Visible) tween(480, order * 45, Rise) else tween(170) }, "rise") { if (it == EnterExitState.Visible) 1f else 0f }
    return graphicsLayer {
        alpha = (shown * 1.8f).coerceIn(0f, 1f)
        translationY = (1 - shown) * 46.dp.toPx()
        scaleX = 0.92f + 0.08f * shown
        scaleY = scaleX
    }
}

@Composable
fun BoxScope.Floating(open: Boolean, onClose: () -> Unit, closer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(open, onClose)
    AnimatedVisibility(open, Modifier.matchParentSize(), fadeIn(tween(250)), fadeOut(tween(200))) {
        CompositionLocalProvider(LocalRise provides transition) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x6B000000), 0.48f to Color(0xA8000000), 0.82f to Color(0xE6000000)))) {
                Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onClose))
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().navigationBarsPadding().padding(bottom = 92.dp), content = content)
                if (closer != null) Box(
                    Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 12.dp).press(onClick = onClose).clip(CircleShape).background(Tone.Raised).size(58.dp),
                    Alignment.Center,
                ) { Glyph(Icons.Close, 24.dp, label = closer) }
            }
        }
    }
}

@Composable
fun FloatHead(title: String, note: String?, order: Int) = Column(Modifier.rise(order).padding(start = 24.dp, end = 24.dp, bottom = 14.dp)) {
    Label(title, Modifier.semantics { heading() }, Type.Display)
    if (note != null) {
        Gap(4)
        Label(note, style = Type.Small.copy(lineHeight = 21.sp), color = Tone.Soft)
    }
}

@Composable
fun FloatRow(icon: ImageVector, name: String, note: String, order: Int, on: Boolean? = null, description: String? = null, end: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) = Row(
    Modifier
        .rise(order)
        .fillMaxWidth()
        .then(
            if (onClick == null) Modifier else Modifier.semantics {
                if (on != null) selected = on
                if (description != null) contentDescription = description
            }.press(role = if (on == null) Role.Button else Role.RadioButton, onClick = onClick),
        )
        .defaultMinSize(minHeight = 82.dp)
        .padding(horizontal = 24.dp, vertical = 8.dp),
    Arrangement.spacedBy(18.dp),
    Alignment.CenterVertically,
) {
    Box(Modifier.clip(CircleShape).background(if (on == true) Tone.Accent else Tone.Float).size(58.dp), Alignment.Center) { Glyph(icon, 24.dp, if (on == true) Tone.OnAccent else Tone.OnFloat) }
    Column(Modifier.weight(1f)) {
        Label(name, style = Type.Figure.copy(letterSpacing = (-0.01).em))
        Label(note, style = Type.Small, color = if (on == true) Tone.Ink else Tone.Soft)
    }
    end?.invoke()
}

@Composable
fun BigAmount(text: String, other: String?, empty: Boolean, over: Boolean, toggle: String, note: String?, bad: Boolean, onToggle: () -> Unit) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Rolling(text, if (lowScreen()) Lower else Sum, Modifier.shake(over), faded = empty, color = if (over) Tone.Down else Tone.Ink)
    if (other != null) Row(
        Modifier.press(onClick = onToggle).semantics { contentDescription = toggle }.height(44.dp).padding(horizontal = 14.dp),
        Arrangement.spacedBy(7.dp),
        Alignment.CenterVertically,
    ) {
        val ink = if (over) Tone.Down else Tone.Soft
        Label(other, style = Under, color = ink)
        Glyph(Icons.Swap, 15.dp, ink)
    }
    if (note != null) Label(note, Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (bad) Tone.Down else Tone.Mute, TextAlign.Center)
}

private val Splits = listOf(0.25f to "25%", 0.5f to "50%", 1f to "Max")

@Composable
fun Splits(part: Float, onShare: (Float) -> Unit, end: (@Composable () -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Splits.forEach { (share, label) ->
            Chip(label, part > 0f && abs(part - share) < if (share == 1f) 0.0005f else 0.005f) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onShare(share)
            }
        }
        end?.invoke()
    }
}

@Composable
fun CoinPill(coin: Holding, label: String?, title: String, value: String, description: String?, enabled: Boolean = true, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().press(enabled, onClick = onClick).semantics { if (description != null) contentDescription = description }.clip(CircleShape).background(Tone.Row).height(70.dp).padding(start = 12.dp, end = 18.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    CoinMark(coin, 46)
    Column(Modifier.weight(1f)) {
        if (label != null) Label(label, style = Type.Small)
        BasicText(title, style = Type.Name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (label == null) Label(value, style = Type.Small)
    }
    if (label != null) Label(value, style = Type.Small)
    if (enabled) Glyph(Icons.Down, 20.dp, Tone.Mute)
}

@Composable
fun CalmRow(name: String, value: String, tone: Color = Tone.Ink, description: String? = null, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.press(onClick = onClick).semantics { if (description != null) contentDescription = description }).defaultMinSize(minHeight = 52.dp),
    Arrangement.spacedBy(6.dp),
    Alignment.CenterVertically,
) {
    Label(name, Modifier.weight(1f), color = Tone.Mute)
    Label(value, style = Type.Strong, color = tone, align = TextAlign.End)
    if (onClick != null) Glyph(Icons.Forward, 18.dp, Tone.Mute)
}

@Composable
private fun Trade(coin: Holding, other: Holding) {
    val turn by rememberInfiniteTransition("trade").animateFloat(
        0f,
        360f,
        infiniteRepeatable(keyframes {
            durationMillis = 2_000
            0f at 300 using CubicBezierEasing(0.6f, 0f, 0.3f, 1f)
            180f at 1_000
            180f at 1_300 using CubicBezierEasing(0.6f, 0f, 0.3f, 1f)
            360f at 2_000
        }),
        "turn",
    )
    val back = turn > 90f && turn <= 270f
    Box(Modifier.graphicsLayer {
        rotationY = if (back) turn - 180f else turn
        cameraDistance = 14f
    }) { CoinMark(if (back) other else coin, 112) }
}

@Composable
private fun Medal(sent: Boolean) {
    val drawn = remember { Animatable(0f) }
    val grown = remember { Animatable(0.5f) }
    LaunchedEffect(sent) {
        grown.snapTo(0.5f)
        drawn.snapTo(0f)
        grown.animateTo(1f, spring(0.55f, 260f))
    }
    LaunchedEffect(sent) { if (sent) drawn.animateTo(1f, tween(400, 220, Rise)) }
    Canvas(Modifier.size(180.dp).graphicsLayer {
        scaleX = grown.value
        scaleY = grown.value
    }) {
        drawCircle(if (sent) Tone.Accent else Tone.Raised)
        if (!sent) return@Canvas
        val unit = 92.dp.toPx() / 24
        val from = (size.width - 24 * unit) / 2
        val tick = Path().apply {
            moveTo(from + 4 * unit, from + 12 * unit)
            lineTo(from + 9 * unit, from + 17 * unit)
            lineTo(from + 20 * unit, from + 6 * unit)
        }
        val measure = PathMeasure().apply { setPath(tick, false) }
        val part = Path()
        if (drawn.value > 0f) measure.getSegment(0f, measure.length * drawn.value, part, true)
        drawPath(part, Tone.OnAccent, style = Stroke(2.6f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ColumnScope.CalmResult(stage: SendStage?, title: String, text: String, coin: Holding?, other: Holding?) {
    val going = stage == null || stage == SendStage.Sending
    val sent = stage == SendStage.Sent
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(sent) { if (sent) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    val flood by animateFloatAsState(if (sent) 1f else 0f, tween(1_000), label = "flood")
    var place by remember { mutableStateOf(Offset.Zero) }
    val screen = LocalWindowInfo.current.containerSize
    Column(
        Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { place = it.positionInRoot() }.drawBehind {
            if (flood == 0f) return@drawBehind
            val center = Offset(screen.width / 2f - place.x, (-60).dp.toPx() - place.y)
            val reach = 700.dp.toPx()
            val brush = Brush.radialGradient(
                0f to Tone.Light.copy(alpha = 0.62f * flood),
                0.56f to Tone.Light.copy(alpha = 0.24f * flood),
                1f to Tone.Light.copy(alpha = 0f),
                center = center,
                radius = reach,
            )
            scale(screen.width * 1.34f / reach, 1f, center) { drawRect(brush, Offset(center.x - reach, -place.y), Size(reach * 2, reach)) }
        }.semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(200.dp), Alignment.Center) {
            if (going) {
                val moving = rememberInfiniteTransition("ring")
                val turn by moving.animateFloat(0f, 360f, infiniteRepeatable(tween(1_000, easing = LinearEasing)), "turn")
                val beat by moving.animateFloat(1f, 0.94f, infiniteRepeatable(tween(800), RepeatMode.Reverse), "beat")
                Canvas(Modifier.fillMaxSize()) {
                    val line = 6.dp.toPx()
                    val inset = Offset(10.dp.toPx(), 10.dp.toPx())
                    val round = Size(size.width - 2 * inset.x, size.height - 2 * inset.y)
                    drawArc(Tone.Deep, 0f, 360f, false, inset, round, style = Stroke(line))
                    drawArc(Tone.Accent, turn - 90f, 94f, false, inset, round, style = Stroke(line, cap = StrokeCap.Round))
                }
                when {
                    coin != null && other != null -> Trade(coin, other)
                    coin != null -> CoinMark(coin, 112, Modifier.graphicsLayer {
                        scaleX = beat
                        scaleY = beat
                    })
                    else -> Brand(96, Modifier.graphicsLayer {
                        scaleX = beat
                        scaleY = beat
                    })
                }
            } else {
                Medal(sent)
                if (!sent) Glyph(if (stage is SendStage.NotSent) Icons.Close else Icons.Warning, 72.dp, if (stage is SendStage.NotSent) Tone.Down else Tone.Ink)
            }
        }
        Gap(36)
        BasicText(
            title,
            Modifier.fillMaxWidth().semantics { heading() },
            Type.Step.copy(textAlign = TextAlign.Center),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(22.sp, Type.Step.fontSize, 1.sp),
        )
        Gap(10)
        Label(text, Modifier.padding(horizontal = 8.dp), Under.copy(fontWeight = FontWeight.Normal), Tone.Soft, TextAlign.Center)
    }
}

@Composable
fun ResultButtons(stage: SendStage?, link: String?, onDone: () -> Unit, name: String = "Done", away: String = "Back to wallet", ready: Boolean = true) {
    val context = LocalContext.current
    val over = stage == SendStage.Sent || stage == SendStage.Unclear
    if (!over) return Pill(away, onDone, primary = stage is SendStage.NotSent)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        if (link != null) Pill("Details", { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }, Modifier.weight(1f), primary = false)
        Pill(name, onDone, Modifier.weight(1f), enabled = ready)
    }
}

fun solscan(signature: String, test: Boolean): String = "https://solscan.io/tx/$signature" + if (test) "?cluster=devnet" else ""
