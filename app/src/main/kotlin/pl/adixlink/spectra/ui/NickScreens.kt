package pl.adixlink.spectra.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.NameStep
import pl.adixlink.spectra.NickBook
import pl.adixlink.spectra.NickFlow
import pl.adixlink.spectra.core.Address
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val LocalNicks = compositionLocalOf<NickBook?> { null }

@Composable
fun called(address: String): String = LocalNicks.current?.title(address) ?: Address.short(address)

@Composable
fun NickMark(size: Int, modifier: Modifier = Modifier) =
    Box(modifier.size(size.dp).clip(CircleShape).background(if (Glassy.on) Tone.Deep else Tone.Glass), Alignment.Center) {
        Glyph(Icons.At, (size * 0.5f).dp, if (Glassy.on) Tone.OnDeep else Tone.Accent)
    }

fun NameStep.Found.note(): String = Address.short(address) + if (foreign) ", uses another wallet" else ""

fun NameStep.Found.advice(): String = "First time? Ask if their address ends in ${address.takeLast(4)}."

@Composable
fun ColumnScope.NickStopped(stop: NameStep.Stopped, onAddress: () -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.size(108.dp).clip(CircleShape).background(Tone.Alarm), Alignment.Center) { Glyph(Icons.Warning, 48.dp, Tone.Down) }
        Gap(28)
        Label("This isn’t the ${stop.title} you know", Modifier.semantics { heading() }, Type.Step, align = TextAlign.Center)
        Gap(14)
        Label(
            "You sent to ${stop.title}${stop.at?.let { " on ${day(it)}" }.orEmpty()}, but the nick now belongs to another wallet. Nothing was sent. Ask them for their address.",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp),
            Tone.Soft,
            TextAlign.Center,
        )
    }
    Pill("Use an address", onAddress)
}

private fun day(seconds: Long): String {
    val date = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
    return date.format(DateTimeFormatter.ofPattern(if (date.year == LocalDate.now().year) "MMMM d" else "MMMM d, yyyy", Locale.US))
}

@Composable
fun BigNick(title: String, modifier: Modifier = Modifier) = BasicText(
    buildAnnotatedString {
        withStyle(SpanStyle(color = if (Glassy.on) Tone.OnDeep else Tone.Accent)) { append(title.take(1)) }
        append(title.drop(1))
    },
    modifier.fillMaxWidth().semantics { heading() },
    Type.Balance.copy(textAlign = TextAlign.Center),
    maxLines = 1,
    softWrap = false,
    autoSize = TextAutoSize.StepBased(24.sp, 56.sp, 1.sp),
)

@Composable
fun rememberShareNick(title: String): () -> Unit {
    val context = LocalContext.current
    return {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Send me crypto in Spectra. My nick is $title")
        context.startActivity(Intent.createChooser(send, null))
    }
}

@Composable
fun NickScreen(model: AppModel, first: Boolean) = Page {
    val flow = model.naming ?: return@Page
    val current = flow.current
    LaunchedEffect(first, current) { if (first && current != null) model.nickDone() }
    if (first) Box(Modifier.knobs().fillMaxWidth().height(56.dp)) {
        Box(Modifier.align(Alignment.CenterEnd).press(!flow.busy, onClick = model::nickDone).panel(CircleShape, if (Glassy.on) Tone.Knob else Tone.Surface).height(48.dp).padding(horizontal = 18.dp), Alignment.Center) { Label("Skip", style = Type.Strong) }
    } else SideBar("", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Step(if (current == null) "Pick your nick" else "Change your nick")
        Label(
            if (current == null) "Friends type it instead of your address when they send you crypto." else "Now it’s $current. Friends type it instead of your address when they send you crypto.",
            style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp),
            color = Tone.Soft,
        )
        Gap(if (lowScreen()) 20 else 30)
        NickField(flow)
        Gap(12)
        NickState(flow)
        Gap(if (lowScreen()) 20 else 28)
        Point(Icons.Eye, "People who know it can look you up", "It shows your Solana, Bitcoin, Ethereum and Litecoin addresses, so they can see what you have.")
        Point(Icons.Lock, "Your old nick stays locked", if (current == null) "You can change it later. Nobody else can ever take the old one." else "Nobody else can ever take it, and you can go back to it. ${left(flow)}")
        Gap(12)
    }
    Pill(if (flow.busy) "One moment" else if (flow.typed.isEmpty()) "Type a nick" else "Take @${flow.typed}", model::takeNick, enabled = flow.free && !flow.busy)
    if (current != null) {
        Gap(8)
        Pill("Stop using $current", model::dropNick, primary = false, enabled = !flow.busy)
    }
}

private fun left(flow: NickFlow): String = when (val left = flow.book.own?.left ?: 0) {
    0 -> "You’ve used all five nicks."
    1 -> "You can take one more."
    else -> "You can take $left more."
}

@Composable
private fun NickField(flow: NickFlow) {
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val size = (52f * 9 / flow.typed.length.coerceAtLeast(9)).coerceAtLeast(22f)
    val style = Type.Balance.copy(fontSize = size.sp, lineHeight = 62.sp)
    Row(Modifier.fillMaxWidth().press { focus.requestFocus() }, Arrangement.Center, Alignment.CenterVertically) {
        Label("@", style = style, color = Tone.Empty)
        BasicTextField(
            value = flow.typed,
            onValueChange = flow::type,
            modifier = Modifier.width(IntrinsicSize.Min).focusRequester(focus).semantics { contentDescription = "Your nick" },
            textStyle = style,
            singleLine = true,
            enabled = !flow.busy,
            cursorBrush = SolidColor(Tone.Accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { manager.clearFocus() }),
            decorationBox = { inner ->
                Box {
                    if (flow.typed.isEmpty()) BasicText("nick", style = style.copy(color = Tone.Track), maxLines = 1, softWrap = false)
                    inner()
                }
            },
        )
    }
}

@Composable
private fun NickState(flow: NickFlow) = Row(
    Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    Alignment.CenterVertically,
) {
    val problem = flow.problem
    if (flow.free) Glyph(Icons.Check, 20.dp, Tone.Up)
    Label(
        when {
            problem != null -> problem
            flow.typed.isEmpty() -> "3 to 20 letters, digits or _"
            flow.short -> "At least 3 characters"
            !flow.free -> "Checking"
            flow.again -> "Yours from before"
            else -> "Free to take"
        },
        style = if (flow.free) Type.Title else Type.Body,
        color = if (problem != null) Tone.Down else if (flow.free) Tone.Up else Tone.Mute,
        align = TextAlign.Center,
    )
}
