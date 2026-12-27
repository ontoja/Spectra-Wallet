package pl.adixlink.spectra.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.Computer
import pl.adixlink.spectra.Pairing
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.GuardMode

@Composable
private fun Mark(icon: ImageVector, size: Int, back: Color = if (Glassy.on) Tone.Deep else Tone.Glass, ink: Color = if (Glassy.on) Tone.OnDeep else Tone.Accent) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(back), Alignment.Center) { Glyph(icon, (size * 0.44f).dp, ink) }

@Composable
fun ComputersScreen(model: AppModel) = Page {
    val computers = model.computers
    val list = computers?.list
    SideBar("Computers", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        when {
            list == null -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), Alignment.Center) { Pulse() }
            list.isEmpty() -> {
                Step("Spectra on your Mac")
                Label("Use your wallet on any site in Safari. Your keys stay on this phone.", style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp), color = Tone.Soft)
                Gap(18)
                Point(Icons.Laptop, "Open the extension", "Click the Spectra icon in Safari and it shows a code.")
                Point(Icons.Scan, "Scan the code", "This connects the two. You do it once.")
                Point(Icons.Check, "Approve here", "Sites on the computer ask, and you answer on this phone.")
            }
            else -> {
                Gap(10)
                list.forEach { ComputerRow(it, it.id in computers.online) { model.openComputer(it) } }
                Gap(14)
                Label("A connected computer sees your balance and can ask you to approve things. Tap it to see its sites and how you approve.", style = Type.Small)
            }
        }
        Gap(12)
    }
    if (list != null) Pill(if (list.isEmpty()) "Scan the code" else "Connect another", model::openScan, primary = list.isEmpty())
}

@Composable
private fun ComputerRow(computer: Computer, online: Boolean, onOpen: () -> Unit) = Row(
    Modifier.press(onClick = onOpen).fillMaxWidth().padding(vertical = 12.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    Mark(Icons.Laptop, 48)
    Column(Modifier.weight(1f)) {
        Label(computer.name, style = Type.Strong)
        val sites = when (computer.sites.size) {
            0 -> "No sites yet"
            1 -> "1 site"
            else -> "${computer.sites.size} sites"
        }
        Label(if (online) "Open now, ${sites.replaceFirstChar { it.lowercase() }}" else sites, style = Type.Small, color = if (online) Tone.Up else Tone.Mute)
    }
    Glyph(Icons.Forward)
}

@Composable
private fun Small(text: String, onClick: () -> Unit) = Box(Modifier.press(onClick = onClick).clip(CircleShape).background(Tone.Button).padding(horizontal = 16.dp, vertical = 11.dp)) { Label(text, style = Type.Strong.copy(fontSize = 14.sp, lineHeight = 18.sp)) }

@Composable
fun OneComputerScreen(model: AppModel, id: String) = Page {
    val computers = model.computers
    val computer = computers?.list?.firstOrNull { it.id == id }
    SideBar(computer?.name ?: "Computer", model::back)
    if (computer == null) return@Page
    val guard = computer.guard
    val way = if (guard.finger) "Touch ID" else "Mac password"
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(10)
        Fact("You approve with", when (guard.mode) {
            GuardMode.Phone -> "This phone"
            GuardMode.Touch -> way
            GuardMode.Both -> "$way and this phone"
        })
        if (guard.mode == GuardMode.Touch) {
            Fact("Daily limit", "$${guard.limit}")
            Fact("Left today", Format.usd(computer.left))
        }
        Gap(6)
        Label(if (guard.mode == GuardMode.Touch) "Larger amounts, staking, Cash and what sites ask you to sign still wait here." else "Change it in Spectra’s settings on your Mac.", style = Type.Small)
        if (guard.mode != GuardMode.Phone) {
            Gap(14)
            Small("Ask only on this phone") { computers.askHere(computer) }
        }
        Gap(28)
        Label("Connected sites", Modifier.semantics { heading() }, Type.Title)
        Gap(6)
        if (computer.sites.isEmpty()) Label("Sites you connect to show up here.", style = Type.Small)
        computer.sites.reversed().forEach { site -> SettingRow(site.removePrefix("https://")) { Small("Disconnect") { computers.leave(computer, site) } } }
        Gap(12)
    }
    Pill("Disconnect this computer", { model.disconnect(computer) }, primary = false)
}

@Composable
fun PairScreen(model: AppModel) = Page {
    val computers = model.computers ?: return@Page
    AnimatedContent(computers.pairing, Modifier.fillMaxSize(), { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(120)) }, contentKey = { it::class }) { now ->
        Column(Modifier.fillMaxSize()) {
            when (now) {
                Pairing.Asking -> Asking(model)
                Pairing.Waiting -> Middle {
                    Pulse()
                    Gap(24)
                    Label("Connecting to your computer", style = Type.Body.copy(fontSize = 17.sp), color = Tone.Soft)
                }
                is Pairing.Done -> {
                    Middle {
                        Mark(Icons.Check, 108)
                        Gap(28)
                        Label("Connected", Modifier.semantics { heading() }, Type.Step, align = TextAlign.Center)
                        Gap(12)
                        Label("${now.name} can use this wallet now. Every request waits for you here.", style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp), color = Tone.Soft, align = TextAlign.Center)
                    }
                    Pill("Done", model::pairDone)
                }
                is Pairing.Failed -> {
                    Middle {
                        Mark(Icons.Warning, 108, Tone.Alarm, Tone.Down)
                        Gap(28)
                        Label("Not connected", Modifier.semantics { heading() }, Type.Step, align = TextAlign.Center)
                        Gap(12)
                        Label(now.reason, style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp), color = Tone.Soft, align = TextAlign.Center)
                    }
                    Pill("Back", model::pairDone, primary = false)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Middle(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.Center, Alignment.CenterHorizontally, content)

@Composable
private fun ColumnScope.Asking(model: AppModel) {
    SideBar("", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Step("Connect this computer?")
        Gap(4)
        Point(Icons.Eye, "It sees your balance", "Also when this phone is locked. Anyone who opens that browser can see it.")
        Point(Icons.Shield, "It can’t move anything", "Sites and transfers wait until you approve them on this phone.")
        Point(Icons.Warning, "Only your own extension", "Did a website or another person show you this code? Then stop here.", Tone.Down)
        Gap(12)
    }
    Pill("Connect", model::pairAsked)
    Gap(8)
    Pill("Cancel", model::back, primary = false)
}
