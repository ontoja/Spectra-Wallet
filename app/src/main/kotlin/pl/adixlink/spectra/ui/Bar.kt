package pl.adixlink.spectra.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.Screen

private class Tab(val screen: Screen, val name: String)

private val Shown = listOf(
    Tab(Screen.Wallet, "Home"),
    Tab(Screen.Swap, "Swap"),
    Tab(Screen.Activity, "Activity"),
    Tab(Screen.Explore, "Explore"),
)

val TABS = Shown.map { it.screen }

private val Docked = listOf(Screen.Wallet, Screen.Activity)

private val Scrim = Color(0xE6000000)

private class Action(val name: String, val note: String, val icon: ImageVector, val run: (AppModel) -> Unit)

private val Actions = listOf(
    Action("Send", "To any wallet address", Icons.Send) { it.openSend() },
    Action("Receive", "Your addresses and QR codes", Icons.Receive) { it.openReceive() },
    Action("Swap", "One coin for another", Icons.Swap) { it.openTab(Screen.Swap) },
    Action("Scan", "Pay or send with a QR code", Icons.Scan) { it.openScan() },
)

@Composable
fun BarSpace() = Gap(96)

@Composable
fun TopTabs(model: AppModel) = Column(Modifier.arrive(0)) {
    if (Glassy.on) GlassTabs(model) else Row(Modifier.fillMaxWidth().height(58.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.press(onClick = model::openSettings).semantics { contentDescription = "Settings" }) { AddressMark(model.session?.address.orEmpty(), 44, Modifier.santa()) }
        Row(
            Modifier
                .weight(1f)
                .layout { measurable, constraints ->
                    val wide = constraints.maxWidth + 20.dp.roundToPx()
                    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
                    layout(constraints.maxWidth, placeable.height) { placeable.place(0, 0) }
                }
                .horizontalScroll(rememberScrollState()),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Shown.forEach { tab -> TabPill(tab.name, model.screen == tab.screen && model.atRoot) { model.openTab(tab.screen) } }
            SideGap(12)
        }
    }
    Garland()
}

@Composable
private fun GlassTabs(model: AppModel) = Row(Modifier.knobs().height(58.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Box(Modifier.press(onClick = model::openSettings).santa().panel(CircleShape, Tone.Knob).size(48.dp), Alignment.Center) { Glyph(Icons.Sliders, 20.dp, label = "Settings") }
    Row(Modifier.weight(1f).panel(CircleShape, Tone.Knob).height(48.dp).padding(4.dp)) {
        Shown.forEach { tab ->
            val on = model.screen == tab.screen && model.atRoot
            val back by animateColorAsState(if (on) Tone.Lit else Tone.Lit.copy(alpha = 0f), label = "tab")
            Box(
                Modifier.weight(1f).semantics { selected = on }.press(role = Role.Tab) { model.openTab(tab.screen) }.clip(CircleShape).background(back).fillMaxHeight(),
                Alignment.Center,
            ) { Label(tab.name, style = Type.Strong.copy(fontSize = 15.sp, lineHeight = 20.sp), color = if (on) Tone.Ink else Tone.Soft) }
        }
    }
}

@Composable
private fun TabPill(name: String, on: Boolean, onClick: () -> Unit) {
    val back by animateColorAsState(if (on) Tone.Accent else Tone.Surface, label = "tab")
    val ink by animateColorAsState(if (on) Tone.OnAccent else Tone.Soft, label = "tab ink")
    Box(
        Modifier.semantics { selected = on }.press(role = Role.Tab, onClick = onClick).clip(CircleShape).background(back).height(46.dp).padding(horizontal = 20.dp),
        Alignment.Center,
    ) { Label(name, style = Type.Strong.copy(fontSize = 17.sp, lineHeight = 22.sp), color = ink) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.Dock(model: AppModel, unlocking: Boolean, open: Boolean, onOpen: (Boolean) -> Unit) {
    val shown = model.atRoot && model.screen in Docked && !WindowInsets.isImeVisible
    LaunchedEffect(model.screen, shown) { onOpen(false) }
    val wait = if (unlocking) 420 else 90
    if (Glassy.on) {
        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), fadeIn(tween(240, wait)), fadeOut(tween(140))) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to Tone.Ground)).navigationBarsPadding().height(96.dp))
        }
        Floating(open && shown, { onOpen(false) }) {
            Actions.forEachIndexed { i, action ->
                FloatRow(action.icon, action.name, action.note, Actions.lastIndex - i) {
                    onOpen(false)
                    action.run(model)
                }
            }
        }
    } else {
        BackHandler(open && shown) { onOpen(false) }
        AnimatedVisibility(open && shown, Modifier.matchParentSize(), fadeIn(tween(180)), fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize().background(Scrim).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close") { onOpen(false) })
        }
    }
    AnimatedVisibility(
        shown,
        Modifier.align(Alignment.BottomCenter),
        fadeIn(tween(240, wait)) + slideInVertically(tween(420, wait, Glide)) { it / 2 },
        fadeOut(tween(140)) + slideOutVertically(tween(220, easing = Glide)) { it / 2 },
    ) {
        Column(Modifier.safeDrawingPadding().padding(start = 20.dp, end = 20.dp, bottom = 12.dp).fillMaxWidth(), horizontalAlignment = Alignment.End) {
            if (!Glassy.on) Actions.forEachIndexed { i, action ->
                val delay = (Actions.lastIndex - i) * 35
                AnimatedVisibility(
                    open,
                    enter = fadeIn(tween(160, delay)) + scaleIn(spring(0.7f, 600f), 0.6f, TransformOrigin(1f, 1f)) + slideInVertically(tween(260, delay, Glide)) { it / 2 },
                    exit = fadeOut(tween(110)) + scaleOut(tween(140), 0.85f, TransformOrigin(1f, 1f)),
                ) {
                    Row(
                        Modifier.padding(bottom = 16.dp).press {
                            onOpen(false)
                            action.run(model)
                        },
                        Arrangement.spacedBy(16.dp),
                        Alignment.CenterVertically,
                    ) {
                        Label(action.name, style = Type.Display.copy(fontSize = 24.sp, lineHeight = 30.sp))
                        Box(Modifier.size(58.dp).clip(CircleShape).background(Tone.Accent), Alignment.Center) { Glyph(action.icon, 24.dp, Tone.OnAccent) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (Glassy.on) 10.dp else 12.dp), Alignment.CenterVertically) {
                val fade by animateFloatAsState(if (open) 0f else 1f, tween(160), label = "search")
                Row(
                    Modifier.weight(1f).graphicsLayer { alpha = fade }.press(!open, onClick = model::openSearch).panel(CircleShape).height(58.dp).padding(horizontal = 20.dp),
                    Arrangement.spacedBy(12.dp),
                    Alignment.CenterVertically,
                ) {
                    Glyph(Icons.Search, 22.dp, Tone.Soft)
                    Label("Search tokens", style = Type.Body.copy(fontSize = if (Glassy.on) 17.sp else 18.sp, lineHeight = 24.sp), color = if (Glassy.on) Tone.Off else Tone.Mute)
                }
                val turn by animateFloatAsState(if (open) 45f else 0f, spring(0.6f, 500f), label = "turn")
                val back by animateColorAsState(if (open) Tone.Raised else Tone.Accent, label = "fab")
                Box(Modifier.size(58.dp).press { onOpen(!open) }.clip(CircleShape).background(back), Alignment.Center) {
                    Glyph(Icons.Plus, 28.dp, if (open) Tone.Ink else Tone.OnAccent, if (open) "Close actions" else "More actions", Modifier.graphicsLayer { rotationZ = turn })
                }
            }
        }
    }
}
