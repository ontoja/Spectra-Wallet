package pl.adixlink.spectra.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.core.Holding
import java.security.MessageDigest

private val CardShapes = RoundedCornerShape(20.dp) to RoundedCornerShape(30.dp)
private val TileShapes = RoundedCornerShape(18.dp) to RoundedCornerShape(24.dp)
private val RowShapes = RoundedCornerShape(24.dp) to RoundedCornerShape(30.dp)

private fun <T> Pair<T, T>.now(): T = if (Glassy.on) second else first

val CardShape get() = CardShapes.now()
val TileShape get() = TileShapes.now()
val RowShape get() = RowShapes.now()
val CardRound get() = if (Glassy.on) 30.dp else 20.dp
val PillTall get() = if (Glassy.on) 58.dp else 54.dp
val RowGap get() = if (Glassy.on) 0.dp else 5.dp
fun Modifier.cell(tall: Int): Modifier =
    if (Glassy.on) height((tall - 6).dp)
    else panel(RowShape).height(tall.dp).padding(horizontal = 16.dp)

@Composable
fun Modifier.rowcap(seed: Int): Modifier = if (Glassy.on) this else snowcap(24.dp, seed)

private fun digest(seed: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())

private fun hue(bytes: ByteArray): Float = (bytes[0].toInt() and 0xFF) / 255f * 360f

@Composable
fun Label(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.Body, color: Color = style.color, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, style.copy(color = color, textAlign = align))

@Composable
fun Headline(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) = Label(text, modifier.semantics { heading() }, Type.Display, align = align)

fun Modifier.knobs(): Modifier = if (Glassy.on) bleed(4.dp) else this

@Composable
fun Modifier.press(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(source, null, enabled, role = role, onClick = onClick)
}

@Composable
fun Page(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxSize().safeDrawingPadding().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp), content = content)

@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, coin: Holding? = null, end: (@Composable () -> Unit)? = null) = Box(Modifier.knobs().fillMaxWidth().height(52.dp)) {
    if (onBack != null) Round(Icons.Back, "Back", Modifier.align(Alignment.CenterStart), onClick = onBack)
    Row(Modifier.align(Alignment.Center).padding(horizontal = 60.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (coin != null) CoinMark(coin, 24, Modifier.shared("coin ${coin.id}"))
        BasicText(title, if (coin != null) Modifier.shared("name ${coin.id}") else Modifier, if (Glassy.on) Type.Name else Type.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (end != null) Box(Modifier.align(Alignment.CenterEnd)) { end() }
}

@Composable
fun Round(icon: ImageVector, label: String, modifier: Modifier = Modifier, lit: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val back by animateColorAsState(if (lit) Tone.Glass else if (Glassy.on) Tone.Knob else Tone.Surface, label = "round")
    Box(
        modifier.press(enabled, onClick = onClick).frost(enabled, 22.dp).panel(CircleShape, back).size(if (Glassy.on) 48.dp else 44.dp),
        Alignment.Center,
    ) { Glyph(icon, if (Glassy.on) 21.dp else 20.dp, if (lit) Tone.Accent else Tone.Ink, label) }
}

@Composable
fun Brand(size: Int, modifier: Modifier = Modifier) =
    Canvas(modifier.size(size.dp).semantics { contentDescription = "Spectra" }) {
        val unit = this.size.width / 46f
        val disc = Path().apply { addOval(Rect(Offset(24.15f * unit, 22.6f * unit), 21f * unit)) }
        val moon = Path().apply { addOval(Rect(Offset(31.353f * unit, 16.6f * unit), 19.5006f * unit)) }
        drawPath(Path.combine(PathOperation.Difference, disc, moon), Tone.Accent)
    }

@Composable
fun CoinMark(coin: Holding, size: Int, modifier: Modifier = Modifier) {
    val builtIn = logo(coin)
    val icon = coin.info?.icon?.takeIf { coin.trusted || coin.amount.signum() == 0 }
    Box(modifier.size(size.dp).clip(CircleShape), Alignment.Center) {
        when {
            builtIn != null -> BuiltInLogo(builtIn)
            icon != null -> RemoteLogo(icon) { Letter(coin, size) }
            else -> Letter(coin, size)
        }
    }
}

@Composable
private fun Letter(coin: Holding, size: Int) {
    val bytes = remember(coin.id) { digest(coin.id) }
    Box(Modifier.size(size.dp).background(Color.hsl(hue(bytes), 0.42f, 0.27f)), Alignment.Center) {
        Label(coin.name.take(1).uppercase(), style = Type.Strong.copy(fontSize = (size * 0.4f).sp, lineHeight = (size * 0.5f).sp), color = Color.hsl(hue(bytes), 0.8f, 0.84f))
    }
}

@Composable
fun AddressMark(address: String, size: Int, modifier: Modifier = Modifier) {
    val bytes = remember(address) { digest(address) }
    val back = Color.hsl(hue(bytes), 0.36f, 0.24f)
    val ink = Color.hsl(hue(bytes), 0.75f, 0.78f)
    Canvas(modifier.size(size.dp).clip(CircleShape).background(back)) {
        val cell = this.size.width * 0.13f
        val start = (this.size.width - cell * 5) / 2
        val corner = CornerRadius(cell * 0.28f)
        for (y in 0 until 5) for (x in 0 until 3) {
            if (bytes[1 + y * 3 + x].toInt() and 1 == 0) continue
            drawRoundRect(ink, Offset(start + x * cell, start + y * cell), Size(cell, cell), corner)
            if (x < 2) drawRoundRect(ink, Offset(start + (4 - x) * cell, start + y * cell), Size(cell, cell), corner)
        }
    }
}

@Composable
fun Pill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = true, enabled: Boolean = true, icon: ImageVector? = null) {
    val plain = Glassy.on && !Festive.on
    val back by animateColorAsState(if (primary && (enabled || !plain)) Tone.Accent else if (Glassy.on) Tone.Button else Tone.Raised, label = "pill")
    Box(
        modifier.fillMaxWidth().press(enabled, onClick = onClick).snowcap(27.dp, text.hashCode()).frost(enabled || plain, 27.dp).panel(CircleShape, back).height(PillTall),
        Alignment.Center,
    ) {
        val ink = if (plain && !enabled) Tone.Off else if (primary) Tone.OnAccent else Tone.Ink
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Glyph(icon, 20.dp, ink)
            Label(text, style = if (Glassy.on) Type.Title else Type.Button, color = ink)
        }
    }
}

@Composable
fun Tile(text: String, icon: ImageVector, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) = Column(
    modifier.press(enabled, onClick = onClick).frost(enabled, 18.dp).panel(TileShape).height(76.dp),
    Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    Glyph(icon, 22.dp, Tone.Accent)
    Label(text, style = Type.Strong.copy(fontSize = 14.sp, lineHeight = 18.sp))
}

@Composable
fun RowScope.Chip(text: String, on: Boolean, onClick: () -> Unit) {
    val back by animateColorAsState(if (!on) Tone.Surface else if (Glassy.on) Tone.Raised else Tone.Glass, label = "chip")
    Box(Modifier.weight(1f).press(role = Role.RadioButton, onClick = onClick).clip(CircleShape).background(back).height(if (Glassy.on) 44.dp else 42.dp), Alignment.Center) {
        Label(text, style = Type.Strong.copy(fontSize = 15.sp), color = if (on && !Glassy.on) Tone.Accent else Tone.Ink)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().snowcap(CardRound).panel(CardShape).padding(start = 18.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), content = content)

@Composable
fun Details(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().snowcap(CardRound, 3).panel(CardShape).padding(horizontal = 18.dp, vertical = 8.dp), content = content)

@Composable
fun Fact(name: String, value: String, tone: Color = Tone.Ink) = Row(Modifier.fillMaxWidth().padding(vertical = if (Glassy.on) 12.dp else 8.dp), Arrangement.spacedBy(16.dp), Alignment.Top) {
    val style = if (Glassy.on) Type.Body else Type.Body.copy(fontSize = 15.sp)
    Label(name, Modifier.weight(1f), style, Tone.Mute)
    Label(value, Modifier.widthIn(max = 210.dp), style.copy(fontWeight = if (Glassy.on) FontWeight.SemiBold else FontWeight.Medium), tone, TextAlign.End)
}

@Composable
fun SettingRow(title: String, note: String? = null, modifier: Modifier = Modifier, end: @Composable () -> Unit) =
    Row(modifier.fillMaxWidth().defaultMinSize(minHeight = 68.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(title, style = Type.Strong)
            if (note != null) Label(note, style = Type.Small)
        }
        end()
    }

@Composable
fun Toggle(on: Boolean, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val x by animateDpAsState(if (on) 26.dp else 4.dp, label = "toggle")
    val track by animateColorAsState(if (on) Tone.Accent else Tone.Track, label = "track")
    Box(
        Modifier
            .semantics { contentDescription = label }
            .toggleable(on, remember { MutableInteractionSource() }, null, enabled, Role.Switch) { onClick() }
            .height(44.dp),
        Alignment.Center,
    ) {
        Box(Modifier.size(52.dp, 30.dp).frost(enabled, 15.dp).clip(CircleShape).background(track).drawBehind { if (on) candy(0f, size.width, 0.9f) }) {
            Box(Modifier.offset(x, 4.dp).size(22.dp).clip(CircleShape).background(if (on) Tone.OnAccent else Tone.Ink))
        }
    }
}

@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, back: Color = Tone.Surface, onPick: (T) -> Unit) =
    Row(modifier.fillMaxWidth().panel(CircleShape, back).padding(4.dp)) {
        options.forEach { (value, text) ->
            val on = value == selected
            Box(
                Modifier.weight(1f).press(role = Role.RadioButton) { onPick(value) }.clip(CircleShape).background(if (!on) Color.Transparent else if (Glassy.on) Tone.Lit else Tone.Glass).height(42.dp),
                Alignment.Center,
            ) { Label(text, style = Type.Strong.copy(fontSize = Type.Small.fontSize), color = if (!on) Tone.Mute else if (Glassy.on) Tone.Ink else Tone.Accent) }
        }
    }

@Composable
fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, back: Color = Tone.Surface, singleLine: Boolean = true, style: TextStyle = Type.Body) =
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().clip(if (Glassy.on && singleLine) CircleShape else TileShape).background(back).semantics { contentDescription = hint },
        textStyle = style,
        singleLine = singleLine,
        cursorBrush = SolidColor(Tone.Accent),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (singleLine) ImeAction.Done else ImeAction.Default),
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                if (value.isEmpty()) Label(hint, style = style, color = Tone.Mute)
                inner()
            }
        },
    )

@Composable
fun Steps(step: Int, from: Int, of: Int = 3) {
    val lit = remember { Animatable(from.toFloat()) }
    LaunchedEffect(step) { lit.animateTo(step.toFloat(), tween(460, 80, Glide)) }
    Row(Modifier.shared("steps").fillMaxWidth().semantics { contentDescription = "Step $step of $of" }, Arrangement.spacedBy(6.dp)) {
        repeat(of) { i ->
            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Tone.Raised)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((lit.value - i).coerceIn(0f, 1f)).clip(CircleShape).background(Tone.Accent))
            }
        }
    }
}

@Composable
fun Hero(title: String, amount: String, note: String?, left: @Composable () -> Unit, right: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            left()
            Box(Modifier.size(28.dp).panel(CircleShape), Alignment.Center) { Glyph(Icons.Arrow, 16.dp, Tone.Mute) }
            right()
        }
        Gap(18)
        BasicText(amount, style = Type.Total.copy(textAlign = TextAlign.Center), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(22.sp, Type.Total.fontSize, 1.sp))
        if (note != null) Label(note, style = Type.Body, color = Tone.Mute, align = TextAlign.Center)
        Gap(6)
        Label(title, Modifier.semantics { heading() }, Type.Strong, align = TextAlign.Center)
    }

@Composable
fun Pulse(modifier: Modifier = Modifier) {
    val spin = rememberInfiniteTransition("pulse")
    val turn by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), "turn")
    val breath by spin.animateFloat(0.85f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), "breath")
    Canvas(modifier.size(72.dp)) {
        val line = 5.dp.toPx()
        val inset = line / 2
        drawCircle(Tone.Glass, size.minDimension / 2 * breath)
        drawArc(Tone.Raised, 0f, 360f, false, Offset(inset, inset), Size(size.width - line, size.height - line), style = Stroke(line))
        drawArc(Tone.Accent, turn, 90f, false, Offset(inset, inset), Size(size.width - line, size.height - line), style = Stroke(line, cap = StrokeCap.Round))
    }
}

@Composable
fun Moment(time: String, text: String, first: Boolean = false, last: Boolean = false) = Row(
    Modifier.fillMaxWidth().drawBehind {
        val x = 5.dp.toPx()
        val y = 11.dp.toPx()
        if (!last) drawLine(Tone.Track, Offset(x, y + 9.dp.toPx()), Offset(x, size.height + y - 9.dp.toPx()), 1.5.dp.toPx())
        if (first) drawCircle(Tone.Accent, 5.dp.toPx(), Offset(x, y)) else drawCircle(Tone.Mute, 4.25.dp.toPx(), Offset(x, y), style = Stroke(1.5.dp.toPx()))
    }.padding(start = 26.dp, bottom = if (last) 0.dp else 16.dp),
) {
    Column {
        Label(time, style = Type.Strong)
        Label(text, style = Type.Small)
    }
}

@Composable
fun Gap(height: Int) = Spacer(Modifier.height(height.dp))

@Composable
fun SideGap(width: Int) = Spacer(Modifier.width(width.dp))
