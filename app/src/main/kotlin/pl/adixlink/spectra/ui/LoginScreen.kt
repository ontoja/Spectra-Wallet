package pl.adixlink.spectra.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.LoginFlow
import pl.adixlink.spectra.core.Address

@Composable
fun LoginScreen(model: AppModel) = Page {
    val kept = remember { arrayOfNulls<LoginFlow>(1) }
    model.loggingIn?.let { kept[0] = it }
    val flow = kept[0] ?: return@Page
    val context = LocalContext.current
    val activity = LocalActivity.current
    val request = flow.request
    var refused by remember(flow) { mutableStateOf(false) }
    fun blocked() = flow.link.nearby && Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        refused = !allowed
        if (allowed) flow.load()
    }
    LaunchedEffect(flow) { if (blocked()) ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }
    val trouble = if (refused) "Allow “Nearby devices” so Spectra can reach this page on your network." else flow.trouble?.text
    val again = refused || flow.trouble?.again == true
    fun leave() {
        val outside = flow.fromBrowser
        model.leaveLogin()
        if (outside) activity?.moveTaskToBack(true)
    }

    SideBar("Sign in", { model.leaveLogin() }, close = true)
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.Center, Alignment.CenterHorizontally) {
        when {
            trouble != null -> {
                Box(Modifier.size(84.dp).clip(CircleShape).background(Tone.Alarm), Alignment.Center) { Glyph(Icons.Close, 38.dp, Tone.Down) }
                Gap(26)
                Headline(trouble, align = TextAlign.Center)
            }
            flow.done -> {
                Box(Modifier.size(84.dp).panel(CircleShape), Alignment.Center) { Glyph(Icons.Check, 38.dp) }
                Gap(26)
                Headline("You’re signed in", align = TextAlign.Center)
            }
            request == null -> {
                Pulse(Modifier.size(84.dp))
                Gap(26)
                Headline("Opening the sign-in", align = TextAlign.Center)
            }
            else -> {
                Label("Does the other screen show this number?", style = Type.Body, color = Tone.Mute, align = TextAlign.Center)
                Gap(8)
                Label(request.code, style = Type.Amount, align = TextAlign.Center)
                Gap(28)
                Column(Modifier.fillMaxWidth().panel(RoundedCornerShape(22.dp)).padding(20.dp), Arrangement.spacedBy(14.dp)) {
                    Column {
                        Label("Page", style = Type.Small, color = Tone.Mute)
                        Label(flow.link.host, style = Type.Strong)
                    }
                    Column {
                        Label("Wallet", style = Type.Small, color = Tone.Mute)
                        Label(Address.short(flow.address), style = Type.Strong)
                    }
                    if (flow.payouts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label("The page also gets your addresses", style = Type.Small, color = Tone.Mute)
                        flow.payouts.forEach { payout ->
                            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                Label(payout.chain.name, style = Type.Strong)
                                Label(Address.short(payout.address), style = Type.Strong)
                            }
                        }
                    }
                }
                Gap(16)
                Label("Approve only if you opened this page yourself. Whoever shows the code gets into your store’s dashboard. No money moves.", style = Type.Small, color = Tone.Mute, align = TextAlign.Center)
            }
        }
    }
    when {
        trouble != null -> {
            if (again) {
                Pill("Try again", { if (blocked()) ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) else flow.load() })
                Gap(8)
            }
            Pill("Back to wallet", { model.leaveLogin() }, primary = !again)
        }
        flow.done -> Pill(if (flow.fromBrowser) "Back to the page" else "Done", ::leave)
        else -> {
            Pill(if (flow.signing) "Signing in" else "Approve", { model.confirmLogin(activity) }, enabled = flow.ready)
            Gap(8)
            Pill("Don’t approve", ::leave, primary = false)
        }
    }
}
