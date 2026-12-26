package pl.adixlink.spectra.ui

import android.content.ClipboardManager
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AmountInput
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.NameStep
import pl.adixlink.spectra.Feed
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.EntryKind
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val Whole = Type.Display.copy(fontSize = 72.sp, lineHeight = 80.sp, letterSpacing = (-0.03).em, textAlign = TextAlign.Center)
private const val LONG = 25

fun round(worth: String): String = worth.removeSuffix(".00")

fun cost(dollars: Double?, fallback: String): String = if (dollars == null) fallback else Format.total(dollars)

fun Feed.sentAt(chain: Chain, to: String): Long? = when (chain) {
    Chain.Solana -> entries.orEmpty().firstOrNull { it.kind == EntryKind.Sent && it.other == to }?.time
    Chain.Bitcoin -> bitcoinEntries.orEmpty().firstOrNull { it.change < 0 && it.other == to }?.time
    Chain.Litecoin -> litecoinEntries.orEmpty().firstOrNull { it.change < 0 && it.other == to }?.time
    Chain.Ethereum -> ethereumEntries.orEmpty().firstOrNull { it.kind == EntryKind.Sent && it.other == to }?.time
}

private fun ago(seconds: Long): String {
    val day = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    val days = ChronoUnit.DAYS.between(day, today)
    return when {
        days <= 0 -> "Today"
        days == 1L -> "Yesterday"
        days < 7 -> "$days days ago"
        days < 14 -> "Last week"
        day.year == today.year -> day.format(DateTimeFormatter.ofPattern("'In' MMMM", Locale.US))
        else -> day.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))
    }
}

@Composable
fun ColumnScope.CalmPick(model: AppModel) {
    var typed by rememberSaveable { mutableStateOf("") }
    val all = model.feed?.assets.orEmpty().filter { it.amount.signum() > 0 && it.mint != Dollars.LENT }
    val query = typed.trim().lowercase()
    val shown = all.filter { query.isEmpty() || it.name.lowercase().contains(query) || it.symbol.lowercase().contains(query) }
    SideBar("Send", model::back, close = !model.changingAsset)
    Step("Choose a coin")
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list) {
        items(shown, key = { it.id }) { coin ->
            CoinLine(coin, if (model.hidden) HIDDEN else "${Format.amount(coin.amount, coin.decimals)} ${coin.symbol}", if (model.hidden) null else coin.value?.let(Format::usd), Modifier.animateItem(), shared = "coin ${coin.id}") { model.openSend(coin) }
        }
        if (shown.isEmpty()) item { Label(if (all.isEmpty()) "Nothing to send yet." else "Nothing matches “${typed.trim()}”.", Modifier.padding(vertical = 16.dp), color = Tone.Mute) }
    }
    Gap(8)
    SearchField(typed, { typed = it }, "Search your coins", "Search your coins")
}

@Composable
fun PasteField(text: String, hint: String, onChange: (String) -> Unit, onPaste: (String) -> Unit, onScan: (() -> Unit)? = null, code: Boolean = true, onGo: () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().panel(CircleShape).height(58.dp).padding(start = 20.dp, end = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val context = LocalContext.current
        val style = Type.Body.copy(fontSize = 17.sp)
        BasicTextField(
            value = text,
            onValueChange = onChange,
            modifier = Modifier.weight(1f).semantics { contentDescription = hint },
            textStyle = style,
            singleLine = true,
            cursorBrush = SolidColor(Tone.Accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (code) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) BasicText(hint, style = style.copy(color = Tone.Off), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (text.isNotEmpty()) return@Row Box(Modifier.press { onChange("") }.size(44.dp), Alignment.Center) { Glyph(Icons.Close, 18.dp, Tone.Mute, "Clear") }
        if (onScan != null) Box(Modifier.press(onClick = onScan).clip(CircleShape).background(Tone.Raised).size(44.dp), Alignment.Center) { Glyph(Icons.Scan, 20.dp, label = "Scan an address") }
        Box(
            Modifier.press {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                onPaste(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim())
            }.clip(CircleShape).background(Tone.Raised).height(44.dp).padding(horizontal = 18.dp),
            Alignment.Center,
        ) { Label("Paste", style = Type.Strong) }
    }

@Composable
private fun Person(address: String, note: String?, end: String?, modifier: Modifier = Modifier, shared: Boolean = false, to: Boolean = false, name: String = called(address), named: Boolean = false) = Row(
    modifier.fillMaxWidth().height(74.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val mark = if (shared) Modifier.shared("to") else Modifier
    if (named) NickMark(48, mark) else AddressMark(address, 46, mark)
    Column(Modifier.weight(1f)) {
        BasicText(
            buildAnnotatedString {
                if (to) withStyle(SpanStyle(color = Tone.Mute, fontWeight = FontWeight.Normal)) { append("To ") }
                append(name)
            },
            style = Type.Name,
        )
        if (note != null) Label(note, style = Type.Small)
    }
    if (end != null) Label(end, style = Type.Small)
}

@Composable
fun ColumnScope.CalmRecipient(
    text: String,
    recipient: String?,
    recent: List<String>,
    description: String,
    note: String?,
    hint: String?,
    problem: Boolean,
    busy: Boolean,
    at: (String) -> Long?,
    onChange: (String) -> Unit,
    onScan: () -> Unit,
    read: (String) -> String,
    onRecent: (String) -> Unit,
    onContinue: () -> Unit,
    named: NameStep.Found? = null,
) {
    Step("Who gets it?")
    PasteField(text, description, onChange, { onChange(read(it)) }, onScan) { if (recipient != null) onContinue() }
    val known = recipient != null && (named?.known == true || recipient in recent || at(recipient) != null)
    val wrong = note?.takeIf { problem || recipient == null }
    if (wrong != null) Label(wrong, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (problem || text.length >= LONG) Tone.Down else Tone.Mute)
    Gap(20)
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (recipient != null) item {
            val last = at(recipient)
            when {
                named != null -> Person(recipient, named.note(), last?.let(::ago), shared = true, name = named.title, named = true)
                last != null -> Person(recipient, "You sent here before", ago(last), shared = true)
                known -> Person(recipient, "You sent here before", null, shared = true)
                else -> Person(recipient, "You haven’t sent here before", null, shared = true, name = "New address")
            }
            if (hint != null && named == null) Label(hint, Modifier.padding(top = 8.dp), Type.Small)
        } else if (text.isEmpty()) {
            if (recent.isEmpty()) item { Label(if (LocalNicks.current != null) "Type a nick, or paste or scan an address." else "Paste or type an address, or scan its code.", color = Tone.Mute) }
            else item { Label("Recent", Modifier.padding(bottom = 4.dp), Type.Small.copy(fontWeight = FontWeight.Medium), Tone.Soft) }
            items(recent, key = { it }) { address ->
                Person(address, LocalNicks.current?.title(address)?.let { Address.short(address) }, at(address)?.let(::ago), Modifier.press(!busy) { onRecent(address) }.semantics { contentDescription = "Send to ${Address.short(address)}" }, named = LocalNicks.current?.title(address) != null)
            }
        }
    }
    if (named != null && !known) Label(named.advice(), Modifier.fillMaxWidth().padding(bottom = 14.dp), Type.Small, align = TextAlign.Center)
    if (recipient != null) Pill(if (busy) "Checking" else "Continue", onContinue, enabled = !busy)
}

@Composable
fun ColumnScope.CalmPad(
    to: String,
    named: NameStep.Found?,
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
) {
    val low = lowScreen()
    val money = input.money && input.priced
    Gap(if (low) 4 else 12)
    Row(Modifier.align(Alignment.CenterHorizontally).panel(CircleShape).height(48.dp).padding(start = 8.dp, end = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (named != null) NickMark(32, Modifier.shared("to")) else AddressMark(to, 32, Modifier.shared("to"))
        BasicText(
            buildAnnotatedString {
                withStyle(SpanStyle(color = Tone.Mute, fontWeight = FontWeight.Normal)) { append("To ") }
                append(named?.title ?: called(to))
            },
            style = Type.Strong,
        )
    }
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center) {
        BigAmount(
            if (money) "$" + input.cash else "${input.typed} ${coin.symbol}",
            if (!input.priced) null else if (money) "${input.typed} ${coin.symbol}" else input.worth?.let(Format::usd) ?: "$0",
            input.amount.signum() == 0 && (if (money) input.cash else input.typed) == "0",
            over,
            if (money) "Enter the amount in ${coin.symbol}" else "Enter the amount in dollars",
            note ?: quiet,
            note != null,
            onToggle,
        )
    }
    val free = if (hidden) HIDDEN else coin.usd(available) ?: "${Format.amount(available, coin.decimals)} ${coin.symbol}"
    CoinPill(coin, null, coin.name, "$free available", "Send something else than ${coin.symbol}".takeIf { several }, several, onCoin)
    Gap(if (low) 8 else 12)
    Splits(if (input.max) 1f else input.part, { if (it == 1f) onMax() else onShare(it) })
    Gap(if (low) 4 else 12)
    Keypad(money || coin.decimals > 0, if (low) 50 else 60, onKey, onErase)
    Gap(if (low) 4 else 8)
}

fun sendAction(checking: Boolean, amount: BigInteger, over: Boolean, coin: Holding): String = when {
    checking -> "Checking"
    over && amount <= coin.amount -> "Leave some for the fee"
    over -> "Not enough ${coin.symbol}"
    amount.signum() == 0 -> "Enter an amount"
    else -> "Review"
}

@Composable
fun ColumnScope.CalmReview(
    coin: Holding,
    worth: String?,
    amount: String,
    to: String,
    known: Boolean,
    speed: String,
    onSpeed: () -> Unit,
    facts: List<Pair<String, String>>,
    warning: String?,
    checking: Boolean,
    onHold: () -> Unit,
    problem: String? = null,
    named: NameStep.Found? = null,
    fromComputer: Boolean = false,
) {
    var whole by remember(to) { mutableStateOf(fromComputer && !known) }
    val nick = named?.takeIf { it.address == to }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(if (lowScreen()) 14 else 24)
        BasicText(
            worth?.let(::round) ?: amount,
            Modifier.fillMaxWidth(),
            Whole,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(26.sp, Whole.fontSize, 1.sp),
        )
        Gap(8)
        if (worth != null) Row(Modifier.align(Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            CoinMark(coin, 24)
            Label(amount, style = Type.Title.copy(fontWeight = FontWeight.Medium), color = Tone.Soft)
        }
        Gap(if (lowScreen()) 24 else 48)
        val title = nick?.title ?: LocalNicks.current?.title(to)
        Person(to, title?.let { nick?.note() ?: Address.short(to) }, if (known || nick?.known == true) "Sent before" else "First time", shared = true, to = true, name = title ?: Address.short(to), named = title != null)
        Gap(10)
        CalmRow("Full address", if (whole) "Hide" else "Show", description = if (whole) "Hide the full address" else "Show the full address") { whole = !whole }
        if (whole) Label(grouped(to), Modifier.padding(bottom = 14.dp).semantics { contentDescription = to }, Type.Strong.copy(lineHeight = 26.sp), Tone.Soft)
        CalmRow("Speed", speed, description = "Speed, $speed", onClick = onSpeed)
        facts.forEach { (name, value) -> CalmRow(name, value) }
        if (warning != null) Label(warning, Modifier.padding(vertical = 10.dp), Type.Small, Tone.Down)
    }
    Label(problem ?: "You can’t undo a transaction once it’s sent.", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (problem != null) Tone.Down else Tone.Mute, TextAlign.Center)
    HoldButton(if (checking) "Checking" else "Hold to send", !checking, onHold)
}

private fun grouped(address: String): String = (if (address.startsWith("0x")) listOf("0x") + address.drop(2).chunked(4) else address.chunked(4)).joinToString(" ")
