package pl.adixlink.spectra.ui

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import pl.adixlink.spectra.core.Vault

@Composable
fun ColumnScope.PinEntry(
    title: String,
    note: String,
    error: String?,
    busy: Boolean,
    blockedUntil: Long = 0,
    attempt: Any = Unit,
    mark: Boolean = false,
    crown: (@Composable ColumnScope.(Int) -> Unit)? = null,
    corner: (@Composable () -> Unit)? = null,
    onFull: (String) -> Unit,
) {
    var pin by remember(attempt) { mutableStateOf("") }
    val haptics = LocalHapticFeedback.current
    val wait by produceState(0L, blockedUntil) {
        do {
            value = maxOf(0, blockedUntil - SystemClock.elapsedRealtime())
            delay(200)
        } while (value > 0)
    }
    LaunchedEffect(busy) { if (!busy) pin = "" }
    val open = !busy && wait == 0L
    val wrong = pin.isEmpty() && error != null

    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        if (mark) {
            Brand(64, Modifier.leave(-24).santa())
            Gap(28)
        }
        crown?.invoke(this, pin.length)
        Headline(title, Modifier.leave(-24), TextAlign.Center)
        Gap(22)
        Row(Modifier.leave(-24).clearAndSetSemantics {}, Arrangement.spacedBy(14.dp)) {
            repeat(Vault.PIN_LENGTH) { i -> Dot(i < pin.length, wrong) }
        }
        Gap(18)
        val status = when {
            wait > 0 -> "Too many tries. Wait ${clock(wait)}."
            busy -> "Checking"
            wrong -> error.orEmpty()
            pin.isEmpty() -> note
            else -> "${pin.length} of ${Vault.PIN_LENGTH} digits"
        }
        Label(
            status,
            Modifier.leave(-24).padding(horizontal = 12.dp).defaultMinSize(minHeight = 44.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = if (wait > 0 || wrong) Tone.Down else Tone.Mute,
            align = TextAlign.Center,
        )
    }
    Gap(8)
    val add = { digit: Int ->
        haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
        if (pin.length < Vault.PIN_LENGTH) {
            pin += digit
            if (pin.length == Vault.PIN_LENGTH) onFull(pin)
        }
    }
    Column(Modifier.leave(120).graphicsLayer { alpha = if (open) 1f else 0.4f }, Arrangement.spacedBy(6.dp)) {
        listOf(1..3, 4..6, 7..9).forEach { digits ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { digits.forEach { digit -> Key(open, { add(digit) }) { Label("$digit", style = Type.Key) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f).height(64.dp), Alignment.Center) { corner?.invoke() }
            Key(open, { add(0) }) { Label("0", style = Type.Key) }
            Box(Modifier.weight(1f).press(open && pin.isNotEmpty()) { pin = pin.dropLast(1) }.height(64.dp), Alignment.Center) { Glyph(Icons.Delete, 26.dp, label = "Delete") }
        }
    }
}

@Composable
private fun Dot(filled: Boolean, wrong: Boolean) {
    val fill by animateColorAsState(if (filled) Tone.Accent else Color.Transparent, label = "dot")
    val grow by animateFloatAsState(if (filled) 1.15f else 1f, spring(0.4f, 700f), label = "grow")
    Box(
        Modifier
            .size(14.dp)
            .graphicsLayer {
                scaleX = grow
                scaleY = grow
            }
            .clip(CircleShape)
            .background(fill)
            .border(2.dp, if (filled) Tone.Accent else if (wrong) Tone.Down else Tone.Track, CircleShape),
    )
}

@Composable
private fun RowScope.Key(enabled: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) =
    Box(Modifier.weight(1f).press(enabled, onClick = onClick).panel(CircleShape).height(64.dp), Alignment.Center) { content() }

private fun clock(millis: Long): String {
    val seconds = (millis + 999) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
