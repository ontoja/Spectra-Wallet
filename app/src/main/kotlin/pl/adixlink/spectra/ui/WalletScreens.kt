package pl.adixlink.spectra.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.EtherStakeFlow
import pl.adixlink.spectra.Feed
import pl.adixlink.spectra.core.EthereumAddress
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumClient
import pl.adixlink.spectra.core.EthereumEntry
import pl.adixlink.spectra.StakeFlow
import pl.adixlink.spectra.Screen
import pl.adixlink.spectra.StakeKind
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.BitcoinClient
import pl.adixlink.spectra.core.BitcoinEntry
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Chart
import pl.adixlink.spectra.core.Entry
import pl.adixlink.spectra.core.EntryKind
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.LitecoinClient
import pl.adixlink.spectra.core.Pool
import pl.adixlink.spectra.core.Range
import pl.adixlink.spectra.core.Reading
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.ui.graphics.Brush
import java.time.temporal.ChronoUnit
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

const val HIDDEN = "••••"
private const val FAUCET = "https://faucet.solana.com"

fun copyAddress(context: Context, address: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Solana address", address))

@Composable
fun rememberCopied(address: String): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }
    return copied to {
        copyAddress(context, address)
        copied = true
    }
}

internal fun tone(value: Double) = if (value < 0) Tone.Down else Tone.Up

@Composable
fun BigNumber(text: String, style: TextStyle) =
    BasicText(text, style = style, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(24.sp, style.fontSize, 1.sp))

@Composable
private fun Change(money: String?, reading: Reading) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    val text = Format.percent(reading.percent)
    Label(if (money == null) text else "$money ($text)", style = Type.Body.copy(fontWeight = FontWeight.Medium), color = tone(reading.percent))
    Label(reading.age, style = Type.Body.copy(fontWeight = FontWeight.Medium), color = Tone.Mute)
}

@Composable
private fun moment(time: Long, range: Range): String {
    val clock = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"
    val pattern = when (range) {
        Range.Hour -> clock
        Range.Day, Range.Week -> "EEE $clock"
        Range.Month -> "MMM d, $clock"
        Range.Year -> "MMM d, yyyy"
    }
    return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern, Locale.US))
}

internal fun Modifier.follow(place: () -> Float): Modifier = layout { measurable, constraints ->
    val tip = measurable.measure(constraints.copy(minWidth = 0))
    layout(constraints.maxWidth, tip.height) {
        tip.place((place() * constraints.maxWidth - tip.width / 2f).roundToInt().coerceIn(0, maxOf(0, constraints.maxWidth - tip.width)), 0)
    }
}

@Composable
private fun Tip(place: Float, time: String, price: String, detail: String?) =
    Column(Modifier.follow { place }.clip(RoundedCornerShape(16.dp)).background(Tone.Raised).padding(horizontal = 14.dp, vertical = 7.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(price, style = Type.Strong.copy(fontSize = 14.sp, lineHeight = 18.sp))
            Label(time, style = Type.Small.copy(fontSize = 13.sp, lineHeight = 18.sp))
        }
        if (detail != null) Label(detail, style = Type.Small.copy(fontSize = 13.sp, lineHeight = 17.sp))
    }

@Composable
internal fun Ranges(range: Range, onPick: (Range) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
    Range.entries.forEach { option ->
        val on = option == range
        val back by animateColorAsState(if (on) Tone.Surface else Color.Transparent, label = "range")
        Box(Modifier.semantics { selected = on }.press(role = Role.RadioButton) { onPick(option) }.clip(CircleShape).background(back).height(42.dp).padding(horizontal = 14.dp), Alignment.Center) {
            Label(option.label, style = Type.Strong.copy(fontSize = 16.sp, lineHeight = 20.sp), color = if (on) Tone.Ink else Tone.Mute)
        }
    }
}

private fun axis(price: Double): String = when {
    price >= 1000 -> "%,.1f".format(Locale.US, price)
    price >= 1 -> "%,.2f".format(Locale.US, price)
    price >= 0.01 -> "%.4f".format(Locale.US, price)
    else -> "%.3g".format(Locale.US, price)
}

private fun ticks(end: Long, range: Range): List<Long> {
    val begin = end - range.millis
    val start = Instant.ofEpochMilli(begin).atZone(ZoneId.systemDefault())
    val day = start.truncatedTo(ChronoUnit.DAYS)
    val (first, step) = when (range) {
        Range.Hour -> start.truncatedTo(ChronoUnit.HOURS) to { at: ZonedDateTime -> at.plusMinutes(15) }
        Range.Day -> day to { at: ZonedDateTime -> at.plusHours(6) }
        Range.Week -> day to { at: ZonedDateTime -> at.plusDays(2) }
        Range.Month -> day to { at: ZonedDateTime -> at.plusDays(7) }
        Range.Year -> day.withDayOfMonth(1) to { at: ZonedDateTime -> at.plusMonths(3) }
    }
    val margin = range.millis / 10
    return generateSequence(first, step).map { it.toInstant().toEpochMilli() }.dropWhile { it < begin + margin }.takeWhile { it <= end - margin }.toList()
}

private fun tick(time: Long, range: Range, hours: Boolean): String =
    Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(
        DateTimeFormatter.ofPattern(
            when (range) {
                Range.Hour -> if (hours) "HH:mm" else "h:mm"
                Range.Day -> if (hours) "HH:mm" else "h a"
                Range.Week -> "EEE"
                Range.Month -> "MMM d"
                Range.Year -> "MMM"
            },
            Locale.US,
        ),
    )

internal fun Modifier.bleed(side: Dp): Modifier = layout { measurable, constraints ->
    val extra = side.roundToPx()
    val wide = constraints.maxWidth + extra * 2
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

internal val AXIS = 72.dp

@Composable
private fun PriceAxis(high: Double?, low: Double?, last: Double?, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier) {
        if (high == null || low == null) return@Canvas
        val edge = CHART_EDGE.toPx()
        val span = high - low
        fun y(price: Double) = if (span > 0) edge + ((high - price) / span).toFloat() * (size.height - 2 * edge) else size.height / 2
        val level = Type.Small.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = Tone.Mute)
        val now = last?.let { y(it) }
        listOf(high, (high + low) / 2, low).forEach { price ->
            val text = measurer.measure(axis(price), level)
            val top = (y(price) - text.size.height / 2f).coerceIn(0f, size.height - text.size.height)
            if (now == null || abs(top + text.size.height / 2f - now) > text.size.height * 1.3f) drawText(text, topLeft = Offset(size.width - text.size.width - 16.dp.toPx(), top))
        }
        if (last != null && now != null) {
            val text = measurer.measure(axis(last), level.copy(color = Tone.Ink))
            val pad = 7.dp.toPx()
            val width = text.size.width + pad * 2
            val height = text.size.height + 6.dp.toPx()
            val left = size.width - width - 9.dp.toPx()
            val top = (now - height / 2).coerceIn(0f, size.height - height)
            drawRoundRect(Tone.Raised, Offset(left, top), Size(width, height), CornerRadius(height / 2))
            drawText(text, topLeft = Offset(left + pad, top + 3.dp.toPx()))
        }
    }
}

@Composable
internal fun TokenChart(model: AppModel, feed: Feed, id: String, header: @Composable (Reading?, Reading?) -> Unit) {
    var range by rememberSaveable { mutableStateOf(Range.Day) }
    val sticks = model.candles
    var picked by remember(range, sticks) { mutableStateOf<Int?>(null) }
    val haptics = LocalHapticFeedback.current
    val priced = feed.assets?.count { it.price != null } ?: 0
    LaunchedEffect(range, priced) {
        while (true) {
            feed.loadChart(id, range)
            delay(60_000)
        }
    }
    val chart = feed.chart(id, range)
    val candles = if (sticks) feed.candles(id, range) else null
    val noCandles = sticks && chart != null && candles == null
    val count = if (sticks) candles?.list?.size ?: 0 else chart?.bars?.size ?: 0
    val index = picked?.takeIf { count > 0 }?.coerceIn(0, count - 1)
    val now = chart?.read()
    val reading = index?.let { if (sticks) candles?.read(it) else chart?.read(it) }
    val hours = DateFormat.is24HourFormat(LocalContext.current)
    header(now, reading)
    Gap(if (Glassy.on) 6 else 14)
    val end = chart?.end ?: candles?.end
    val description = if (now == null) "Chart" else "Chart, ${Format.percent(now.percent)} ${now.age}"
    Column(Modifier.bleed(20.dp)) {
        Row(Modifier.fillMaxWidth().height(if (Glassy.on) 226.dp else 250.dp)) {
            Box(
                Modifier.weight(1f).padding(start = if (Glassy.on && sticks) 8.dp else 0.dp, end = if (!Glassy.on) 0.dp else if (sticks) 8.dp else 22.dp).fillMaxHeight().semantics { contentDescription = description }.scrub(count > 0) { part ->
                    val next = part?.let {
                        if (candles != null) ((it * candles.slots).toInt() - (candles.slots - candles.list.size)).coerceIn(0, candles.list.lastIndex) else (it * (Chart.BARS - 1)).roundToInt()
                    }
                    if (next != null && next != picked) haptics.performHapticFeedback(if (sticks) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick)
                    picked = next
                },
            ) {
                if (candles != null) CandleSticks(candles, index, Modifier.fillMaxSize()) else LineChart(chart, index.takeIf { !sticks }, Modifier.fillMaxSize())
                if (index != null && reading != null) {
                    val place = if (candles != null) (index + candles.slots - candles.list.size + 0.5f) / candles.slots else index / (Chart.BARS - 1f)
                    val candle = candles?.list?.get(index)
                    Tip(place, moment(reading.time, range), Format.usd(reading.price), listOfNotNull(candle?.let { "${Format.usd(it.low)} to ${Format.usd(it.high)}" }, reading.age).joinToString(", "))
                }
            }
            if (!Glassy.on) PriceAxis(candles?.high ?: chart?.high, candles?.low ?: chart?.low, candles?.list?.lastOrNull()?.close ?: chart?.bars?.lastOrNull()?.close, Modifier.width(AXIS).fillMaxHeight())
        }
        if (!Glassy.on) Row(Modifier.fillMaxWidth().height(30.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterStart) {
                if (end != null) ticks(end, range).forEach { time ->
                    val part = 1f - (end - time).toFloat() / range.millis
                    Label(tick(time, range, hours), Modifier.follow { part }, Type.Small.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
                }
            }
            Box(Modifier.width(AXIS))
        }
    }
    Gap(if (Glassy.on) 14 else 8)
    if (Glassy.on) ChartKeys(range, sticks, model::toggleCandles) { range = it } else Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Ranges(range) { range = it }
        Box(Modifier.press(role = Role.Switch, onClick = model::toggleCandles).panel(CircleShape).size(44.dp), Alignment.Center) {
            Glyph(if (sticks) Icons.Line else Icons.Candles, 20.dp, if (sticks) Tone.Up else Tone.Ink, if (sticks) "Hide candles" else "Show candles")
        }
    }
    if (feed.chartFailed && chart == null) Label("The chart isn’t available right now.", Modifier.padding(top = 6.dp), Type.Small)
    if (noCandles) Label("There are no candles for this token right now.", Modifier.padding(top = 6.dp), Type.Small)
}

@Composable
fun AssetRow(holding: Holding, hidden: Boolean, modifier: Modifier = Modifier, moving: Boolean = false, onClick: () -> Unit) = Row(
    modifier.padding(vertical = RowGap).fillMaxWidth().press(onClick = onClick).rowcap(holding.id.hashCode()).cell(80),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    CoinMark(holding, 46, (if (moving) Modifier.shared("coin ${holding.id}") else Modifier).bauble())
    Column(Modifier.weight(1f)) {
        BasicText(holding.name, if (moving) Modifier.shared("name ${holding.id}") else Modifier, style = Type.Strong.copy(fontSize = 18.sp, lineHeight = 23.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val amount = if (hidden) HIDDEN else "${Format.amount(holding.amount, holding.decimals)} ${holding.symbol}"
        BasicText(if (holding.trusted) amount else "$amount, unverified", style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val value = holding.value
    if (value != null) Column(horizontalAlignment = Alignment.End) {
        Label(if (hidden) HIDDEN else Format.usd(value), style = if (Glassy.on) Type.Name else Type.Body.copy(fontSize = 18.sp, lineHeight = 23.sp))
        holding.info?.change?.let { Label(Format.percent(it), style = Type.Small, color = if (Format.percent(it) == "0.0%") Tone.Mute else tone(it)) }
    }
}

@Composable
private fun WaitingRow(coin: Holding, unreachable: Boolean, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.padding(vertical = RowGap).fillMaxWidth().press(onClick = onClick).rowcap(coin.id.hashCode()).cell(80),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    CoinMark(coin, 46, Modifier.bauble())
    Column(Modifier.weight(1f)) {
        Label(coin.name, style = Type.Strong.copy(fontSize = 18.sp, lineHeight = 23.sp))
        Label(if (unreachable) "Balance isn’t available right now" else "Loading balance", style = Type.Small)
    }
}

internal fun date(seconds: Long?): String {
    if (seconds == null) return "Just now"
    val day = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "MMMM d" else "MMMM d, yyyy", Locale.US))
    }
}

private fun EntryKind.icon(): ImageVector = when (this) {
    EntryKind.Received -> Icons.Receive
    EntryKind.Sent -> Icons.Send
    EntryKind.Swapped -> Icons.Swap
    EntryKind.Staked, EntryKind.Unstaked, EntryKind.Withdrawn -> Icons.Earn
    EntryKind.Failed -> Icons.Close
    EntryKind.Other -> Icons.Layers
}

@Composable
private fun EntryRow(entry: Entry, feed: Feed, hidden: Boolean) = Row(
    Modifier.padding(vertical = RowGap).fillMaxWidth().cell(80),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val outgoing = entry.outgoing
    val incoming = entry.incoming
    val nick = if (entry.kind == EntryKind.Sent) LocalNicks.current?.title(entry.other) else null
    val title = when (entry.kind) {
        EntryKind.Received -> "Received ${feed.symbol(incoming?.mint)}"
        EntryKind.Sent -> nick?.let { "Sent to $it" } ?: "Sent ${feed.symbol(outgoing?.mint)}"
        EntryKind.Swapped -> "Swapped ${feed.symbol(outgoing?.mint)} for ${feed.symbol(incoming?.mint)}"
        EntryKind.Staked -> if (incoming == null) "Staked SOL" else "Staked SOL for ${feed.symbol(incoming.mint)}"
        EntryKind.Unstaked -> "Started unstaking"
        EntryKind.Withdrawn -> "Withdrew staked SOL"
        EntryKind.Failed -> "Failed transaction"
        EntryKind.Other -> "App transaction"
    }
    val failed = entry.kind == EntryKind.Failed
    Box(Modifier.size(46.dp).clip(CircleShape).background(if (failed) Tone.Alarm else Tone.Glass), Alignment.Center) {
        Glyph(entry.kind.icon(), 20.dp, if (failed) Tone.Down else Tone.Accent)
    }
    Column(Modifier.weight(1f)) {
        BasicText(title, style = Type.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Label(entry.other?.takeIf { nick == null }?.let { (if (entry.kind == EntryKind.Sent) "To " else "From ") + called(it) } ?: "Solana", style = Type.Small)
    }
    Column(horizontalAlignment = Alignment.End) {
        val plus = incoming?.let { "+${Format.amount(it.amount, it.decimals)} ${feed.symbol(it.mint)}" }
        val minus = outgoing?.let { "${Format.MINUS}${Format.amount(it.amount, it.decimals)} ${feed.symbol(it.mint)}" }
        (plus ?: minus)?.let { Label(if (hidden) HIDDEN else it, style = Type.Strong, color = if (plus != null && minus == null && !hidden) Tone.Up else Tone.Ink) }
        if (plus != null && minus != null) Label(if (hidden) HIDDEN else minus, style = Type.Small)
    }
}

@Composable
private fun CoinRow(chain: Chain, symbol: String, change: Long, confirmed: Boolean, other: String?, hidden: Boolean, onSpeedUp: (() -> Unit)? = null) = Row(
    Modifier.padding(vertical = RowGap).fillMaxWidth().cell(80),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val incoming = change > 0
    val nick = if (incoming) null else LocalNicks.current?.title(other)
    Box(Modifier.size(46.dp).clip(CircleShape).background(Tone.Glass), Alignment.Center) {
        Glyph(if (incoming) Icons.Receive else Icons.Send, 20.dp, Tone.Accent)
    }
    Column(Modifier.weight(1f)) {
        BasicText(if (incoming) "Received $symbol" else nick?.let { "Sent to $it" } ?: "Sent $symbol", style = Type.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Label(if (!confirmed) "Confirming" else other?.takeIf { nick == null }?.let { (if (incoming) "From " else "To ") + called(it) } ?: chain.name, style = Type.Small, color = if (confirmed) Tone.Mute else Tone.Accent)
    }
    val amount = "${if (incoming) "+" else Format.MINUS}${Format.amount(BigInteger.valueOf(kotlin.math.abs(change)), SATOSHI_DECIMALS)} $symbol"
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(if (hidden) HIDDEN else amount, style = Type.Strong, color = if (incoming && !hidden) Tone.Up else Tone.Ink)
        if (onSpeedUp != null) Box(Modifier.press(onClick = onSpeedUp).clip(CircleShape).background(Tone.Glass).padding(horizontal = 12.dp, vertical = 5.dp)) {
            Label("Speed up", style = Type.Small.copy(fontWeight = FontWeight.SemiBold), color = Tone.Accent)
        }
    }
}

private const val SATOSHI_DECIMALS = 8

private fun <T> LazyListScope.coinActivity(shown: List<T>?, offline: Boolean, name: String, time: (T) -> Long?, id: (T) -> String, row: @Composable (T) -> Unit) {
    shown?.groupBy { date(time(it)) }?.forEach { (day, list) ->
        item(key = "$name day $day") { Label(day, Modifier.animateItem().padding(start = if (Glassy.on) 0.dp else 4.dp, top = 14.dp, bottom = 4.dp), Type.Small.copy(fontWeight = FontWeight.SemiBold)) }
        items(list, key = { "$name ${id(it)}" }) { Box(Modifier.animateItem()) { row(it) } }
    }
    item {
        when {
            shown == null && offline -> Note("Activity isn’t available right now. Spectra keeps trying.")
            shown == null -> Note("Loading activity")
            shown.isEmpty() -> Note("No activity yet.")
        }
    }
}

private fun LazyListScope.litecoinActivity(feed: Feed, hidden: Boolean) =
    coinActivity(feed.litecoinEntries, feed.litecoinOffline, "ltc", { it.time }, { it.txid }) { CoinRow(Chain.Litecoin, Holding.LTC, it.change, it.confirmed, it.other, hidden) }

private fun LazyListScope.bitcoinActivity(feed: Feed, hidden: Boolean, onSpeedUp: (BitcoinEntry) -> Unit) =
    coinActivity(feed.bitcoinEntries, feed.bitcoinOffline, "btc", { it.time }, { it.txid }) { entry ->
        CoinRow(Chain.Bitcoin, Holding.BTC, entry.change, entry.confirmed, entry.other, hidden, if (entry.replaceable) ({ onSpeedUp(entry) }) else null)
    }

private fun EthereumEntry.title(): String = when (kind) {
    EntryKind.Received -> "Received ${into?.first?.symbol ?: Holding.ETH}"
    EntryKind.Sent -> "Sent ${out?.first?.symbol ?: Holding.ETH}"
    EntryKind.Swapped -> "Swapped ${out?.first?.symbol} for ${into?.first?.symbol}"
    EntryKind.Staked -> "Staked ETH with Lido"
    EntryKind.Unstaked -> "Started unstaking"
    EntryKind.Withdrawn -> "Withdrew staked ETH"
    EntryKind.Failed -> "Failed transaction"
    EntryKind.Other -> "App transaction"
}

@Composable
private fun EthereumRow(entry: EthereumEntry, asset: EthereumAsset, hidden: Boolean) = Row(
    Modifier.padding(vertical = RowGap).fillMaxWidth().cell(80),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val failed = entry.kind == EntryKind.Failed
    val plus = entry.into?.takeIf { it.first == asset }
    val shown = plus ?: entry.out?.takeIf { it.first == asset }
    val nick = if (entry.kind == EntryKind.Sent) LocalNicks.current?.title(entry.other) else null
    Box(Modifier.size(46.dp).clip(CircleShape).background(if (failed) Tone.Alarm else Tone.Glass), Alignment.Center) {
        Glyph(entry.kind.icon(), 20.dp, if (failed) Tone.Down else Tone.Accent)
    }
    Column(Modifier.weight(1f)) {
        BasicText(nick?.let { "Sent to $it" } ?: entry.title(), style = Type.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Label(entry.other?.takeIf { nick == null }?.let { (if (entry.kind == EntryKind.Sent) "To " else "From ") + called(it) } ?: "Ethereum", style = Type.Small)
    }
    if (shown != null) {
        val amount = "${if (plus != null) "+" else Format.MINUS}${Format.amount(shown.second, asset.decimals)} ${asset.symbol}"
        Label(if (hidden) HIDDEN else amount, style = Type.Strong, color = if (plus != null && !hidden) Tone.Up else Tone.Ink)
    }
}

private fun LazyListScope.ethereumActivity(feed: Feed, asset: EthereumAsset, hidden: Boolean) {
    val shown = feed.ethereumEntries?.filter { it.touches(asset) }
    shown?.groupBy { date(it.time) }?.forEach { (day, list) ->
        item(key = "eth day $day") { Label(day, Modifier.animateItem().padding(start = if (Glassy.on) 0.dp else 4.dp, top = 14.dp, bottom = 4.dp), Type.Small.copy(fontWeight = FontWeight.SemiBold)) }
        items(list, key = { "eth ${it.hash}" }) { Box(Modifier.animateItem()) { EthereumRow(it, asset, hidden) } }
    }
    item {
        when {
            !feed.ethereumTracked -> Note("Spectra needs an Etherscan key to list Ethereum activity. Until then, use View on Etherscan above.")
            shown == null && feed.ethereumOffline -> Note("Activity isn’t available right now. Spectra keeps trying.")
            shown == null -> Note("Loading activity")
            shown.isEmpty() -> Note("No activity yet.")
        }
    }
}

private fun LazyListScope.activity(feed: Feed, hidden: Boolean, mint: String? = null, onlyMint: Boolean = false) {
    val entries = feed.entries
    val shown = entries?.filter { !onlyMint || mint in it.mints || (it.mints.isEmpty() && mint == null) }
    shown?.groupBy { date(it.time) }?.forEach { (day, list) ->
        item(key = "day $day") { Label(day, Modifier.animateItem().padding(start = if (Glassy.on) 0.dp else 4.dp, top = 14.dp, bottom = 4.dp), Type.Small.copy(fontWeight = FontWeight.SemiBold)) }
        items(list, key = { it.signature }) { Box(Modifier.animateItem()) { EntryRow(it, feed, hidden) } }
    }
    item {
        when {
            feed.historyFailed -> Note("Activity isn’t available right now. Spectra keeps trying.")
            shown == null -> Note("Loading activity")
            feed.olderAvailable -> Box(Modifier.padding(vertical = if (Glassy.on) 14.dp else 8.dp)) { Pill(if (feed.loadingOlder) "Loading" else "Show older", feed::loadOlder, primary = false, enabled = !feed.loadingOlder) }
            shown.isEmpty() -> Note("No activity yet.")
        }
    }
}

@Composable
private fun Note(text: String) = Label(text, Modifier.padding(vertical = if (Glassy.on) 18.dp else 12.dp, horizontal = if (Glassy.on) 0.dp else 4.dp), color = Tone.Mute)

@Composable
fun WalletScreen(model: AppModel) = Page {
    val feed = model.feed ?: return@Page
    val holdings = feed.assets
    val empty = holdings != null && holdings.all { it.amount.signum() == 0 }
    val priced = holdings?.count { it.price != null } ?: 0
    LaunchedEffect(priced) {
        while (true) {
            feed.loadChart(null, Range.Day)
            delay(60_000)
        }
    }
    TopTabs(model)
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list, contentPadding = spread(0)) {
        if (Glassy.on) {
            item { HomeBalance(model, feed, balance(feed, model.hidden, empty), feed.chart(null, Range.Day)?.read(), empty) }
            item { HomeActions(model, holdings != null && !empty) }
            item { HomeCash(model, feed) }
        } else item {
            Column(Modifier.fillMaxWidth()) {
                Gap(22)
                Account(model, feed)
                Gap(2)
                Box(Modifier.arrive(1)) { Balance(feed, feed.chart(null, Range.Day)?.read(), model.hidden, empty) }
                Gap(24)
                Row(Modifier.arrive(2), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Wide("Send", Icons.Send, Modifier.weight(1f), holdings != null && !empty) { model.openSend() }
                    Wide("Receive", Icons.Receive, Modifier.weight(1f)) { model.openReceive() }
                }
                Gap(30)
                Label("Tokens", Modifier.arrive(3), Type.Heading)
                Gap(10)
            }
        }
        val (coins, tokens) = feed.listed.filterNot { Glassy.on && it.solana && feed.isCash(it.mint) }.partition { it.mint == null }
        items(coins, key = { it.id }) { holding -> AssetRow(holding, model.hidden, Modifier.animateItem().arrive(3), moving = true) { model.openAsset(holding.id) } }
        items(tokens, key = { it.id }) { holding -> AssetRow(holding, model.hidden, Modifier.animateItem().arrive(3), moving = true) { model.openAsset(holding.id) } }
        items(feed.waiting, key = { it.id }) { coin -> WaitingRow(coin, feed.unreachable(coin.chain), Modifier.animateItem().arrive(3)) { model.openReceive(coin.chain) } }
        if (empty && model.testNetwork) item { Box(Modifier.padding(top = 5.dp).arrive(4)) { TestCoins(feed.address) } }
        item { BarSpace() }
    }
}

@Composable
private fun Account(model: AppModel, feed: Feed) = Row(Modifier.arrive(1).fillMaxWidth().height(40.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    val address = feed.address
    val (copied, copy) = rememberCopied(address)
    Row(Modifier.press(onClick = copy), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label(if (copied) "Address copied" else Address.short(address), style = Type.Title.copy(fontSize = 19.sp, lineHeight = 24.sp), color = Tone.Soft)
        if (!copied) Glyph(Icons.Copy, 16.dp, Tone.Mute)
    }
    val note = when {
        feed.offline -> "No connection"
        model.testNetwork -> "Test network"
        else -> null
    }
    if (note != null) Box(Modifier.panel(CircleShape).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Label(note, style = Type.Small.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium))
    }
    Box(Modifier.weight(1f))
    Box(Modifier.press(onClick = model::toggleHidden).size(40.dp), Alignment.Center) {
        Glyph(if (model.hidden) Icons.EyeOff else Icons.Eye, 20.dp, Tone.Mute, if (model.hidden) "Show amounts" else "Hide amounts")
    }
}

@Composable
private fun Wide(text: String, icon: ImageVector, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) = Row(
    modifier.press(enabled, onClick = onClick).snowcap(28.dp, text.hashCode()).frost(enabled, 28.dp).panel(CircleShape).height(56.dp),
    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    Alignment.CenterVertically,
) {
    Glyph(icon, 22.dp, Tone.Soft)
    Label(text, style = Type.Strong.copy(fontSize = 18.sp, lineHeight = 24.sp), color = Tone.Soft)
}

private fun balance(feed: Feed, hidden: Boolean, empty: Boolean): String {
    val total = feed.total
    val sol = feed.holding(Holding.SOL)
    return when {
        hidden && (sol != null || empty) -> HIDDEN
        empty -> "$0.00"
        total != null -> Format.total(total)
        sol != null -> "${Format.amount(sol.amount, sol.decimals)} SOL"
        else -> "Loading"
    }
}

@Composable
private fun Balance(feed: Feed, now: Reading?, hidden: Boolean, empty: Boolean) = Column {
    val total = feed.total
    val sol = feed.holding(Holding.SOL)
    val text = balance(feed, hidden, empty)
    BasicText(text, style = Type.Balance.copy(color = if (sol == null && !empty) Tone.Mute else Tone.Ink), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(28.sp, Type.Balance.fontSize, 1.sp))
    Gap(4)
    when {
        now != null && !empty -> {
            val color = tone(now.percent)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!hidden) Label(Format.signedUsd(now.change), style = Type.Body.copy(fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold), color = color)
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(color).padding(horizontal = 7.dp, vertical = 1.dp)) {
                    Label(Format.percent(now.percent), style = Type.Body.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold), color = Tone.Ground)
                }
            }
        }
        sol != null && total == null -> Label("Prices aren’t available right now", color = Tone.Mute)
        else -> Label(" ", style = Type.Body.copy(fontSize = 19.sp, lineHeight = 26.sp))
    }
}

@Composable
fun ActivityScreen(model: AppModel) = Page {
    val feed = model.feed ?: return@Page
    TopTabs(model)
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list, contentPadding = spread(0)) {
        item { Label("Activity", Modifier.padding(top = 18.dp, bottom = if (Glassy.on) 6.dp else 2.dp), if (Glassy.on) Type.Step else Type.Heading) }
        activity(feed, model.hidden)
        item { BarSpace() }
    }
}

@Composable
private fun TestCoins(address: String) = Column(Modifier.fillMaxWidth().panel(CardShape).padding(20.dp)) {
    val context = LocalContext.current
    Label("Get free test SOL", style = Type.Section)
    Gap(6)
    Label("This version runs on test networks. Test SOL is free and worth nothing. Paste your address on faucet.solana.com to get some.", style = Type.Small)
    Gap(16)
    Pill("Copy address and open faucet", {
        copyAddress(context, address)
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FAUCET)))
    })
}

private fun explorer(holding: Holding, owner: String, test: Boolean): String {
    if (holding.ethereum) return EthereumClient.site(test) + if (holding.mint == null) "/address/$owner" else "/token/${holding.mint}?a=$owner"
    if (holding.bitcoin) return BitcoinClient.page(owner, test)
    if (holding.litecoin) return LitecoinClient.page(owner, test)
    val path = if (holding.mint == null) "account/$owner" else "token/${holding.mint}"
    return "https://solscan.io/$path" + if (test) "?cluster=devnet" else ""
}

@Composable
fun AssetScreen(model: AppModel, id: String) {
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val context = LocalContext.current
    Page(Modifier.ground().graphicsLayer { translationY = drag.value }) {
        val feed = model.feed ?: return@Page
        val holding = feed.asset(id)
        val owned = holding != null && (holding.mint == null || holding.amount.signum() > 0)
        val stakes = model.earning?.takeIf { id == Holding.SOL || id == Pool.JITOSOL }
        val pool = stakes?.takeIf { id == Pool.JITOSOL && it.liquid }
        val lido = model.etherEarning?.takeIf { holding?.ethereum == true && holding.symbol in listOf(Holding.ETH, EthereumAsset.Steth.symbol) }
        val docked = holding?.solana == true || lido != null && holding?.mint != null
        if (stakes != null) Fresh(stakes)
        if (lido != null) Fresh(lido)
        if (Glassy.on && holding != null) return@Page CalmAsset(model, feed, holding, owned, stakes, pool, lido, drag, docked)
        Column(
            Modifier.fillMaxWidth().draggable(
                rememberDraggableState { delta -> scope.launch { drag.snapTo(maxOf(0f, drag.value + delta)) } },
                Orientation.Vertical,
                onDragStopped = { speed ->
                    if (drag.value > with(density) { 120.dp.toPx() } || speed > 2_000f) model.back() else drag.animateTo(0f, spring(0.8f, 500f))
                },
            ),
        ) {
            Box(Modifier.fillMaxWidth().press(onClick = model::back).semantics { contentDescription = "Close" }.height(28.dp), Alignment.Center) {
                Box(Modifier.size(44.dp, 5.dp).clip(CircleShape).background(Tone.Track))
            }
            if (holding == null) return@Page Note("You don’t have this token any more.")
            val price = holding.price
            if (price == null) if (owned) Header(model, holding, context, null, null, null) else NewHeader(model, holding, context, null, null)
        }
        if (holding == null) return@Page
        val price = holding.price
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column {
                        if (price != null) TokenChart(model, feed, id) { now, picked ->
                            if (owned) Header(model, holding, context, picked?.price ?: price, picked ?: now, picked) else NewHeader(model, holding, context, picked?.price ?: price, picked ?: now)
                        }
                        else Label("There is no price for this token.", Modifier.padding(top = 12.dp), color = Tone.Mute)
                        Gap(20)
                        if (!owned) {
                            Wide("Receive", Icons.Receive, Modifier.fillMaxWidth()) { model.openReceive(holding.chain) }
                            Gap(12)
                            About(holding, pool)
                            return@Column
                        }
                        Position(model, feed, holding, pool)
                        Gap(12)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Square("Send", Icons.Send, Modifier.weight(1f), holding.amount.signum() > 0) { model.openSend(holding) }
                            Square("Receive", Icons.Receive, Modifier.weight(1f)) { model.openReceive(holding.chain) }
                            if (holding.id == Holding.SOL) Square("Stake", Icons.Earn, Modifier.weight(1f), holding.amount.signum() > 0) { model.openStake(StakeKind.Native) }
                            if (lido != null && holding.mint == null) Square("Stake", Icons.Earn, Modifier.weight(1f), (lido.free?.signum() ?: 0) > 0) { model.openEtherStake(false) }
                            if (holding.solana) Square("Swap", Icons.Swap, Modifier.weight(1f), holding.amount.signum() > 0) { model.openSwap(holding) }
                        }
                        if (stakes != null && pool == null) SolStakes(model, stakes)
                        if (lido != null) EtherWithdrawals(model, lido)
                        Gap(26)
                        Label("Activity", Modifier.padding(start = 4.dp), Type.Section)
                    }
                }
                if (owned) history(model, feed, holding)
                item { Gap(if (docked) 92 else 24) }
            }
            if (docked) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(96.dp).background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Tone.Ground)))
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    AssetButtons(model, holding, owned, pool, lido)
                }
            }
        }
    }
}

internal fun LazyListScope.history(model: AppModel, feed: Feed, holding: Holding) = when (holding.chain) {
    Chain.Bitcoin -> bitcoinActivity(feed, model.hidden, model::openSpeedUp)
    Chain.Litecoin -> litecoinActivity(feed, model.hidden)
    Chain.Ethereum -> ethereumActivity(feed, EthereumAsset.of(holding.mint), model.hidden)
    Chain.Solana -> activity(feed, model.hidden, holding.mint, onlyMint = true)
}

@Composable
internal fun RowScope.AssetButtons(model: AppModel, holding: Holding, owned: Boolean, pool: StakeFlow?, lido: EtherStakeFlow?) {
    when {
        lido != null -> {
            Pill("Unstake", { model.openEtherStake(true) }, Modifier.weight(1f), primary = false)
            Pill("Stake", { model.openEtherStake(false) }, Modifier.weight(1f), enabled = (lido.free?.signum() ?: 0) > 0)
        }
        pool != null -> {
            if (owned) Pill("Unstake", { model.openSwap(holding) }, Modifier.weight(1f), primary = false)
            Pill("Stake", { model.openStake(StakeKind.Liquid) }, Modifier.weight(1f))
        }
        owned -> {
            Pill("Sell", { if (Glassy.on && model.feed?.isCash(holding.mint) == false) model.openSell(holding) else model.openSwap(holding) }, Modifier.weight(1f), primary = false, enabled = holding.amount.signum() > 0)
            Pill("Buy more", { model.buyMore(holding) }, Modifier.weight(1f))
        }
        else -> {
            if (!Glassy.on) holding.info?.volume?.let { volume ->
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Label("Volume today", style = Type.Small)
                    Label(Format.bigUsd(volume), style = Type.Strong)
                }
            }
            Pill("Buy", { if (holding.trusted) model.buyMore(holding) else model.openToken(holding.id) }, Modifier.weight(1f))
        }
    }
}

internal fun explorerPage(model: AppModel, holding: Holding): String? {
    val owner = (if (holding.bitcoin) model.feed?.bitcoinWallet?.latest else model.session?.on(holding.chain)) ?: return null
    return explorer(holding, owner, model.testNetwork)
}

internal fun explorerName(model: AppModel, holding: Holding): String = when (holding.chain) {
    Chain.Bitcoin -> "View on ${BitcoinClient.SITE}"
    Chain.Litecoin -> "View on ${LitecoinClient.site(model.testNetwork)}"
    Chain.Ethereum -> "View on Etherscan"
    Chain.Solana -> "View on Solscan"
}

@Composable
private fun NewHeader(model: AppModel, holding: Holding, context: Context, price: Double?, reading: Reading?) = Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        CoinMark(holding, 48)
        Row(
            Modifier.press { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(explorer(holding, model.session?.address.orEmpty(), model.testNetwork)))) }
                .panel(CircleShape).height(40.dp).padding(horizontal = 16.dp),
            Arrangement.spacedBy(6.dp),
            Alignment.CenterVertically,
        ) {
            Label("Solscan", style = Type.Strong.copy(fontSize = 15.sp), color = Tone.Soft)
            Glyph(Icons.Forward, 15.dp, Tone.Soft)
        }
    }
    Gap(20)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        BasicText(holding.name, Modifier.weight(1f, fill = false), Type.Display.copy(fontSize = 26.sp, lineHeight = 32.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Label(holding.symbol, color = Tone.Mute)
        if (!holding.trusted) Box(Modifier.clip(CircleShape).background(Tone.Alarm).padding(horizontal = 10.dp, vertical = 3.dp)) {
            Label("Unverified", style = Type.Small.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold), color = Tone.Down)
        }
    }
    if (price != null) {
        Label(Format.usd(price), style = Type.Display.copy(fontSize = 34.sp, lineHeight = 42.sp))
        Label(
            reading?.let { "${Format.signedUsd(it.change)} (${Format.percent(it.percent)})" } ?: " ",
            style = Type.Strong.copy(fontSize = 17.sp, lineHeight = 22.sp),
            color = reading?.let { tone(it.percent) } ?: Tone.Mute,
        )
    }
}

@Composable
private fun About(holding: Holding, pool: StakeFlow?) = Details { AboutFacts(holding, pool) }

@Composable
internal fun AboutFacts(holding: Holding, pool: StakeFlow?) {
    val info = holding.info
    if (pool != null) PoolFacts(pool, holding, hidden = false)
    info?.cap?.let { Fact("Market cap", Format.bigUsd(it)) }
    if (Glassy.on) info?.volume?.let { Fact("Volume today", Format.bigUsd(it)) }
    info?.liquidity?.takeIf { it > 0 }?.let { Fact("Liquidity", Format.bigUsd(it)) }
    Fact("Token", Address.short(holding.mint.orEmpty()))
}

@Composable
private fun Header(model: AppModel, holding: Holding, context: Context, price: Double?, reading: Reading?, picked: Reading?) =
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        CoinMark(holding, 52)
        Column(Modifier.weight(1f)) {
            BasicText(holding.name, style = Type.Strong.copy(fontSize = 21.sp, lineHeight = 26.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(
                Modifier.press {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(explorerPage(model, holding) ?: return@press)))
                },
                Arrangement.spacedBy(4.dp),
                Alignment.CenterVertically,
            ) {
                Label(
                    explorerName(model, holding),
                    style = Type.Body.copy(fontSize = 17.sp, lineHeight = 22.sp),
                    color = Tone.Accent,
                )
                Glyph(Icons.Forward, 16.dp, Tone.Accent)
            }
        }
        if (price != null) Column(horizontalAlignment = Alignment.End) {
            Label(Format.usd(price), style = Type.Strong.copy(fontSize = 21.sp, lineHeight = 26.sp))
            if (reading != null) Label(
                Format.percent(reading.percent),
                style = Type.Body.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
                color = tone(reading.percent),
            ) else Label(" ", style = Type.Body.copy(fontSize = 17.sp, lineHeight = 22.sp))
        }
    }

@Composable
private fun Position(model: AppModel, feed: Feed, holding: Holding, pool: StakeFlow?) =
    Column(Modifier.fillMaxWidth().snowcap(28.dp, 7).panel(RoundedCornerShape(28.dp)).padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp)) {
        val hidden = model.hidden
        val value = holding.value
        val change = holding.info?.change
        val today = if (value != null && change != null) value - value / (1 + change / 100) else null
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            CoinMark(holding, 24)
            Label(holding.symbol, Modifier.weight(1f), Type.Strong.copy(fontSize = 17.sp), Tone.Soft)
            if (!holding.trusted) Box(Modifier.clip(CircleShape).background(Tone.Alarm).padding(horizontal = 10.dp, vertical = 3.dp)) {
                Label("Unverified", style = Type.Small.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold), color = Tone.Down)
            }
        }
        Gap(14)
        val amount = "${Format.amount(holding.amount, holding.decimals)} ${holding.symbol}"
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.Top) {
            Column(Modifier.weight(1f)) {
                BasicText(if (hidden) HIDDEN else value?.let(Format::usd) ?: amount, style = Type.Display.copy(fontSize = 30.sp, lineHeight = 36.sp), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(18.sp, 30.sp, 1.sp))
                if (value != null) Label(if (hidden) HIDDEN else amount, style = Type.Body.copy(fontSize = 16.sp), color = Tone.Mute)
            }
            if (today != null && change != null) Column(horizontalAlignment = Alignment.End) {
                Label(if (hidden) HIDDEN else Format.signedUsd(today), style = Type.Display.copy(fontSize = 26.sp, lineHeight = 36.sp), color = tone(change))
                Label(Format.percent(change), style = Type.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Tone.Soft)
            }
        }
        Gap(16)
        Canvas(Modifier.fillMaxWidth().height(1.dp)) {
            drawLine(Tone.Track, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
        }
        Gap(8)
        PositionFacts(model, feed, holding, pool)
    }

@Composable
internal fun PositionFacts(model: AppModel, feed: Feed, holding: Holding, pool: StakeFlow?) {
    val hidden = model.hidden
    val value = holding.value
    val change = holding.info?.change
    val today = if (value != null && change != null) value - value / (1 + change / 100) else null
    if (today != null && change != null) Fact("Today’s return", if (hidden) Format.percent(change) else "${Format.signedUsd(today)} (${Format.percent(change)})", tone(change))
    if (pool != null) PoolFacts(pool, holding, hidden)
    val total = feed.total
    if (value != null && total != null && total > 0) Fact("Share of your wallet", "${"%.1f".format(Locale.US, value / total * 100)}%")
    val pending = feed.pending(holding.chain)
    if (pending != 0L) Fact("Still confirming", if (hidden) HIDDEN else "${if (pending < 0) Format.MINUS else ""}${Format.exact(BigInteger.valueOf(pending), holding.decimals)} ${holding.symbol}", Tone.Accent)
    if (holding.ethereum && holding.mint != null) Fact("Contract", Address.short(EthereumAddress.checksum(holding.mint.orEmpty())))
    Fact(if (holding.solana) "Token" else "Network", if (!holding.solana) holding.chain.name else if (holding.mint == null) "Native SOL" else Address.short(holding.mint ?: ""))
}

@Composable
private fun Square(text: String, icon: ImageVector, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) = Column(
    modifier.press(enabled, onClick = onClick).snowcap(24.dp, text.hashCode()).frost(enabled, 24.dp).panel(RowShape).height(96.dp),
    Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    Glyph(icon, 26.dp, Tone.Soft)
    Label(text, style = Type.Strong.copy(fontSize = 16.sp, lineHeight = 20.sp), color = Tone.Soft)
}

