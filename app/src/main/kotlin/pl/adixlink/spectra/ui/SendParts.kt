package pl.adixlink.spectra.ui

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import pl.adixlink.spectra.AmountInput
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.NameLookup
import pl.adixlink.spectra.NameStep
import pl.adixlink.spectra.core.Holding
import java.math.BigInteger

private const val WHOLE = 25
private val SPLITS = listOf(0.25f to "25%", 0.5f to "50%", 1f to "100%")

fun longForm(address: String): String = if (address.length <= 24) address else "${address.take(10)}...${address.takeLast(10)}"

fun feeWorth(dollars: Double?, fallback: String): String = when {
    dollars == null -> "Fee $fallback"
    dollars < 0.01 -> "Fee under $0.01"
    else -> "Fee ${Format.usd(dollars)}"
}

@Composable
fun SideBar(title: String, onBack: () -> Unit, under: String? = null, close: Boolean = false, end: (@Composable () -> Unit)? = null) {
    if (Glassy.on) return Box(Modifier.knobs().fillMaxWidth().height(56.dp)) {
        Round(if (close) Icons.Close else Icons.Back, if (close) "Close" else "Back", Modifier.align(Alignment.CenterStart), onClick = onBack)
        BasicText(title, Modifier.align(Alignment.Center).padding(horizontal = 60.dp), Type.Name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (end != null) Box(Modifier.align(Alignment.CenterEnd)) { end() }
    }
    Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Round(if (close) Icons.Close else Icons.Back, if (close) "Close" else "Back", onClick = onBack)
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Type.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (under != null) Label(under, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 19.sp), color = Tone.Mute)
        }
        end?.invoke()
    }
}

@Composable
fun SearchField(text: String, onChange: (String) -> Unit, hint: String, description: String) =
    Row(Modifier.fillMaxWidth().panel(CircleShape).height(if (Glassy.on) 58.dp else 52.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Glyph(Icons.Search, 20.dp, Tone.Soft)
        BasicTextField(
            value = text,
            onValueChange = { onChange(it.take(60)) },
            modifier = Modifier.weight(1f).semantics { contentDescription = description },
            textStyle = Type.Body.copy(fontSize = 17.sp),
            singleLine = true,
            cursorBrush = SolidColor(Tone.Accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) Label(hint, style = Type.Body.copy(fontSize = 17.sp), color = Tone.Mute)
                    inner()
                }
            },
        )
        if (text.isNotEmpty()) Box(Modifier.press { onChange("") }.size(28.dp), Alignment.Center) { Glyph(Icons.Close, 18.dp, Tone.Mute, "Clear") }
    }

@Composable
fun NetworkTabs(names: List<String>, picked: String, onPick: (String) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        names.forEach { name ->
            val on = name == picked
            Box(
                Modifier.press { onPick(name) }.semantics { contentDescription = "Show $name" }.clip(CircleShape).background(if (on) Tone.Ink else Tone.Surface).height(42.dp).padding(horizontal = 20.dp),
                Alignment.Center,
            ) { Label(name, style = Type.Strong.copy(fontSize = 16.sp), color = if (on) Tone.Ground else Tone.Soft) }
        }
    }

@Composable
fun SendCoinRow(coin: Holding, hidden: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().press(onClick = onClick).height(72.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    CoinMark(coin, 46, Modifier.shared("coin ${coin.id}"))
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(coin.symbol, style = Type.Strong.copy(fontSize = 18.sp, lineHeight = 23.sp))
            BasicText(coin.name, style = Type.Body.copy(fontSize = 16.sp, color = Tone.Mute), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val amount = "${Format.amount(coin.amount, coin.decimals)} ${coin.symbol}"
        Label(if (hidden) HIDDEN else coin.value?.let(Format::usd) ?: amount, style = Type.Body.copy(fontSize = 16.sp), color = Tone.Mute)
    }
}

@Composable
fun ColumnScope.RecipientPage(
    text: String,
    recipient: String?,
    coin: Holding,
    recent: List<String>,
    description: String,
    note: String?,
    problem: Boolean,
    busy: Boolean,
    onChange: (String) -> Unit,
    onScan: () -> Unit,
    read: (String) -> String,
    onRecent: (String) -> Unit,
    onContinue: () -> Unit,
    hint: String? = null,
    at: (String) -> Long? = { null },
    name: NameLookup? = null,
) {
    name?.stopped?.let { return NickStopped(it) { onChange("") } }
    val named = name?.found
    val nicks = name?.on == true
    val refused = problem || name?.step is NameStep.Refused
    val said = name?.note ?: if (nicks && !problem && recipient == null && text.isNotEmpty() && text.length < WHOLE) "Type the whole nick or address." else note
    val asks = if (nicks) "Nick or $description" else description
    if (Glassy.on) return CalmRecipient(text, recipient, recent, asks, said, hint, refused, busy, at, onChange, onScan, read, onRecent, onContinue, named)
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (recipient != null) item {
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().press(!busy, onClick = onContinue).semantics { contentDescription = "Continue to ${named?.title ?: Address.short(recipient)}" }.panel(RowShape).height(76.dp).padding(horizontal = 14.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                if (named != null) NickMark(44, Modifier.shared("to")) else AddressMark(recipient, 44, Modifier.shared("to"))
                Column(Modifier.weight(1f)) {
                    Label(if (busy) "Checking" else "Send to ${named?.title ?: Address.short(recipient)}", style = Type.Strong)
                    BasicText(named?.note() ?: recipient, style = Type.Small, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
                Glyph(Icons.Forward, 20.dp, Tone.Mute)
            }
        }
        if (recent.isNotEmpty()) {
            item {
                Row(Modifier.padding(start = 2.dp, top = 18.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Label("Recent", style = Type.Section)
                    Glyph(Icons.Forward, 18.dp, Tone.Mute)
                }
            }
            items(recent, key = { it }) { address ->
                Row(
                    Modifier.fillMaxWidth().press(!busy) { onRecent(address) }.semantics { contentDescription = "Send to ${Address.short(address)}" }.height(64.dp),
                    Arrangement.spacedBy(14.dp),
                    Alignment.CenterVertically,
                ) {
                    CoinMark(coin, 44)
                    Label(LocalNicks.current?.title(address) ?: longForm(address), style = Type.Strong.copy(fontSize = 17.sp))
                }
            }
        }
        if (recent.isEmpty() && recipient == null) item {
            Label(if (nicks) "Type a nick, or paste or scan an address." else "Paste or type an address, or scan its code.", Modifier.padding(horizontal = 4.dp, vertical = 16.dp), color = Tone.Mute)
        }
    }
    Label((if (problem) said else named?.let { if (it.known) "You sent to ${it.title} before." else it.advice() } ?: said) ?: " ", Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (refused) Tone.Down else Tone.Mute)
    Row(Modifier.fillMaxWidth().panel(CircleShape).height(58.dp).padding(start = 18.dp, end = 7.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Glyph(Icons.Search, 20.dp, Tone.Soft)
        BasicTextField(
            value = text,
            onValueChange = onChange,
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = asks },
            textStyle = Type.Strong.copy(fontSize = 15.sp, lineHeight = 20.sp),
            singleLine = true,
            cursorBrush = SolidColor(Tone.Accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (recipient != null) onContinue() }),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) BasicText(asks, style = Type.Body.copy(fontSize = 17.sp, color = Tone.Mute), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (text.isNotEmpty()) Box(Modifier.press { onChange("") }.size(44.dp), Alignment.Center) { Glyph(Icons.Close, 18.dp, Tone.Mute, "Clear") }
        else {
            Box(Modifier.press(onClick = onScan).clip(CircleShape).background(Tone.Raised).size(44.dp), Alignment.Center) { Glyph(Icons.Scan, 20.dp, label = "Scan an address") }
            Box(
                Modifier.press {
                    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                    onChange(read(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()))
                    onContinue()
                }.clip(CircleShape).background(Tone.Raised).height(44.dp).padding(horizontal = 18.dp),
                Alignment.Center,
            ) { Label("Paste", style = Type.Strong.copy(fontSize = 16.sp)) }
        }
    }
}

@Composable
fun ColumnScope.SendPad(
    input: AmountInput,
    coin: Holding,
    available: BigInteger,
    over: Boolean,
    hidden: Boolean,
    note: String?,
    quiet: String?,
    several: Boolean,
    onCoin: () -> Unit,
    onKey: (Char) -> Unit,
    onErase: () -> Unit,
    onShare: (Float) -> Unit,
    onMax: () -> Unit,
    onToggle: () -> Unit,
    to: String,
    named: NameStep.Found? = null,
) {
    if (Glassy.on) return CalmPad(to, named, input, coin, available, over, hidden, note, quiet, several, onCoin, onKey, onErase, onShare, onMax, onToggle)
    val small = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 860.dp
    val haptics = LocalHapticFeedback.current
    val money = input.money && input.priced
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        val empty = input.amount.signum() == 0 && (if (money) input.cash else input.typed) == "0"
        Rolling(if (money) "$" + input.cash else "${input.typed} ${coin.symbol}", if (small) Type.Total else Type.Amount, Modifier.shake(over), faded = empty)
        Gap(8)
        if (input.priced) Row(
            Modifier.press(onClick = onToggle).semantics { contentDescription = if (money) "Enter the amount in ${coin.symbol}" else "Enter the amount in dollars" }.panel(CircleShape).height(36.dp).padding(horizontal = 14.dp),
            Arrangement.spacedBy(6.dp),
            Alignment.CenterVertically,
        ) {
            Label(if (money) "${input.typed} ${coin.symbol}" else input.worth?.let(Format::usd) ?: "$0", style = Type.Body.copy(fontSize = 16.sp), color = if (over) Tone.Down else Tone.Soft)
            Glyph(Icons.Swap, 15.dp, Tone.Mute)
        }
        Gap(10)
        Label(note ?: quiet ?: " ", Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (note != null) Tone.Down else Tone.Mute, TextAlign.Center)
    }
    Row(
        Modifier.fillMaxWidth().press(several, onClick = onCoin).semantics { if (several) contentDescription = "Send something else than ${coin.symbol}" }.height(52.dp).padding(horizontal = 4.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Label(coin.symbol, style = Type.Strong.copy(fontSize = 18.sp))
        Label("•", style = Type.Body, color = Tone.Mute)
        Label(if (hidden) HIDDEN else coin.usd(available) ?: "${Format.amount(available, coin.decimals)} ${coin.symbol}", style = Type.Body.copy(fontSize = 18.sp), color = Tone.Mute)
        Spacer(Modifier.weight(1f))
        if (several) Glyph(Icons.Down, 22.dp, Tone.Mute)
    }
    Gap(6)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        SPLITS.forEach { (share, label) ->
            Chip(label, if (share == 1f) input.max || abs(input.part - 1f) < 0.0005f else abs(input.part - share) < 0.005f) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                if (share == 1f) onMax() else onShare(share)
            }
        }
    }
    Gap(if (small) 4 else 10)
    Keypad(money || coin.decimals > 0, if (small) 50 else 58, onKey, onErase)
}

@Composable
fun BigWorth(worth: String?, amount: String, small: Boolean = false) =
    Column(Modifier.fillMaxWidth().height(if (small) 150.dp else 180.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        BasicText(worth ?: amount, style = Type.Amount, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(28.sp, Type.Amount.fontSize, 2.sp))
        if (worth != null) Label(amount, style = Type.Body.copy(fontSize = 17.sp), color = Tone.Mute)
    }

@Composable
fun ReviewRow(name: String, value: String, tone: Color = Tone.Ink, description: String? = null, onClick: (() -> Unit)? = null, more: (@Composable ColumnScope.() -> Unit)? = null) {
    var open by rememberSaveable(name) { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "turn")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().press(onClick != null || more != null) { if (onClick != null) onClick() else open = !open }
                .semantics { if (description != null) contentDescription = description }.padding(vertical = 13.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Label(name, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 19.sp), color = Tone.Mute)
                Gap(2)
                Label(value, style = Type.Strong.copy(fontSize = 18.sp, lineHeight = 24.sp), color = tone)
            }
            when {
                more != null -> Glyph(Icons.Down, 22.dp, Tone.Mute, modifier = Modifier.graphicsLayer { rotationZ = turn })
                onClick != null -> Glyph(Icons.Forward, 22.dp, Tone.Mute)
            }
        }
        if (more != null) AnimatedVisibility(open) { Column(Modifier.padding(bottom = 10.dp)) { more() } }
    }
}

@Composable
fun Line() = Box(Modifier.fillMaxWidth().height(1.dp).background(Tone.Track))
