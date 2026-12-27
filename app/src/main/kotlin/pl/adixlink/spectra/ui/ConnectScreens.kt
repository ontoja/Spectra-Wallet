package pl.adixlink.spectra.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import pl.adixlink.spectra.Approvals
import pl.adixlink.spectra.Change
import pl.adixlink.spectra.ConnectModel
import pl.adixlink.spectra.Dapp
import pl.adixlink.spectra.Look
import pl.adixlink.spectra.Stage
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Danger
import pl.adixlink.spectra.core.EthereumAddress
import pl.adixlink.spectra.core.TypedRisk
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.GuardMode
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Programs
import java.math.BigInteger

@Composable
fun ConnectApp(model: ConnectModel, onClose: () -> Unit) {
    LifecycleResumeEffect(model.closed) {
        if (model.closed) onClose()
        onPauseOrDispose {}
    }
    BackHandler {
        model.approvals.reject()
        onClose()
    }
    val close = {
        model.end()
        onClose()
    }
    Box(Modifier.fillMaxSize().background(Tone.Ground)) {
        AnimatedContent(model.stage, Modifier.fillMaxSize(), { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(120)) }, contentKey = { it::class }) { stage ->
            if (stage == Stage.Unlock) ConnectUnlock(model) else ApprovalContent(model.approvals, stage, close)
        }
    }
}

@Composable
fun ApprovalContent(approvals: Approvals, stage: Stage, close: () -> Unit) = when (stage) {
    Stage.Idle, Stage.Starting, Stage.Unlock -> Waiting("Connecting to the app…")
    Stage.Checking -> Waiting(if (approvals.onEther) "Checking with Ethereum…" else "Checking with Solana…", approvals)
    Stage.Sending -> Waiting(if (approvals.onEther) "Sending to Ethereum…" else "Sending to Solana…", approvals)
    is Stage.Connect -> ConnectAsk(approvals, stage)
    is Stage.Guarding -> GuardAsk(approvals, stage)
    is Stage.Review -> ReviewAsk(approvals, stage)
    is Stage.EtherReview -> EtherReviewAsk(approvals, stage)
    is Stage.EtherTyped -> EtherTypedAsk(approvals, stage)
    is Stage.Message -> MessageAsk(approvals, stage)
    is Stage.Done -> Finished(stage.text, close)
    is Stage.Problem -> Trouble(approvals, stage, close)
}

@Composable
fun BoxScope.ApprovalSheet(approvals: Approvals) {
    val stage = approvals.stage
    val open = stage != Stage.Idle
    BackHandler(open) { approvals.reject() }
    AnimatedVisibility(open, Modifier.matchParentSize(), fadeIn(tween(180)), fadeOut(tween(160))) {
        Box(Modifier.fillMaxSize().background(Scrim).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Reject") { approvals.reject() })
    }
    AnimatedVisibility(
        open,
        Modifier.matchParentSize(),
        slideInVertically(tween(360, easing = Glide)) { it } + fadeIn(tween(160)),
        slideOutVertically(tween(260, easing = Glide)) { it } + fadeOut(tween(200)),
    ) {
        Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 24.dp)) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(Tone.Ground)
                    .clickable(remember { MutableInteractionSource() }, null) {},
            ) {
                Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(40.dp, 5.dp).clip(CircleShape).background(Tone.Raised))
                AnimatedContent(stage, Modifier.fillMaxSize(), { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(120)) }, contentKey = { it::class }) { shown ->
                    ApprovalContent(approvals, shown, approvals::dismiss)
                }
            }
        }
    }
}

@Composable
private fun ConnectUnlock(model: ConnectModel) = Page {
    val activity = LocalActivity.current
    LifecycleResumeEffect(Unit) {
        if (activity != null && model.fingerprintOn) model.unlockWithFingerprint(activity)
        onPauseOrDispose {}
    }
    PinEntry(
        mark = true,
        title = "Enter your PIN",
        note = "${model.dapp?.name ?: "An app"} wants to use your wallet",
        error = model.error,
        busy = model.busy,
        blockedUntil = model.blockedUntil,
        corner = if (model.fingerprintOn && activity != null) {
            { Box(Modifier.size(68.dp).press { model.unlockWithFingerprint(activity) }, Alignment.Center) { Glyph(Icons.Fingerprint, 28.dp, label = "Unlock with fingerprint") } }
        } else null,
        onFull = model::unlock,
    )
}

private val Scrim = Color(0xCC000000)

@Composable
fun DappMark(dapp: Dapp?, icon: ImageBitmap?, size: Int) = Box(
    Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.28f).dp)).background(Tone.Surface),
    Alignment.Center,
) {
    if (icon != null) Image(icon, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Label((dapp?.name ?: "?").take(1).uppercase(), style = Type.Strong.copy(fontSize = (size * 0.42f).sp, lineHeight = (size * 0.5f).sp), color = Tone.Soft)
}

@Composable
private fun DappHeader(model: Approvals, size: Int = 72) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val dapp = model.dapp
    DappMark(dapp, model.icon, size)
    Gap(14)
    Label(dapp?.name ?: "Unknown app", style = Type.Title, align = TextAlign.Center)
    val where = listOfNotNull(dapp?.host, dapp?.from?.let { "opened from $it" }, dapp?.desk?.let { "in $it" }).joinToString(", ")
    if (where.isNotEmpty()) Label(where, style = Type.Small, align = TextAlign.Center)
    if (dapp != null && !dapp.verified) Label("Not confirmed by Spectra", style = Type.Small, color = Tone.Down, align = TextAlign.Center)
}

@Composable
private fun ColumnScope.Buttons(no: String, yes: String, enabled: Boolean, model: Approvals, stage: Stage) {
    var calm by remember(stage) { mutableStateOf(false) }
    LaunchedEffect(stage) {
        delay(CALM)
        calm = true
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
        Pill(no, model::reject, Modifier.weight(1f), primary = false)
        Pill(yes, { model.approve(stage) }, Modifier.weight(1f), enabled = enabled && calm)
    }
}

private const val CALM = 500L

@Composable
private fun Warning(text: String) = Row(
    Modifier.fillMaxWidth().clip(CardShape).background(Tone.Alarm).padding(16.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.Top,
) {
    Glyph(Icons.Warning, 22.dp, Tone.Down)
    Label(text, style = Type.Body.copy(fontSize = 15.sp), color = Tone.Ink)
}

@Composable
private fun Ability(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) = Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(Tone.Glass), Alignment.Center) { Glyph(icon, 18.dp, Tone.Accent) }
    Label(text, style = Type.Body)
}

@Composable
private fun WalletRow(model: Approvals) = Row(
    Modifier.fillMaxWidth().panel(CardShape).padding(16.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val address = model.account.orEmpty()
    AddressMark(address, 40)
    Column(Modifier.weight(1f)) {
        Label("Your wallet", style = Type.Strong)
        Label(Address.short(address), style = Type.Small)
    }
    if (model.testNetwork) Box(Modifier.clip(CircleShape).background(Tone.Raised).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Label("Test network", style = Type.Small.copy(fontSize = 13.sp, lineHeight = 17.sp), color = Tone.Soft)
    }
}

@Composable
private fun ConnectAsk(model: Approvals, stage: Stage.Connect) = Page {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(28)
        DappHeader(model)
        Gap(22)
        Headline("Connect to this app?", Modifier.fillMaxWidth(), TextAlign.Center)
        Gap(20)
        Card {
            Ability(Icons.Eye, "See your address and balances")
            Ability(Icons.Check, "Ask you to approve transactions")
            Ability(Icons.Shield, "It can’t move anything without your approval")
        }
        Gap(10)
        WalletRow(model)
        Gap(14)
        val shown = stage.plea.dapp
        Label(
            if (shown.verified) "Check that ${shown.host} is the site you meant to open. Fake sites often copy real ones." else "Spectra can’t confirm who runs ${shown.host ?: "this app"}. Only connect to apps you trust.",
            Modifier.padding(horizontal = 4.dp),
            Type.Small,
        )
    }
    Buttons("Cancel", "Connect", true, model, stage)
}

@Composable
private fun GuardAsk(model: Approvals, stage: Stage.Guarding) = Page {
    val next = stage.plea.next
    val way = if (next.finger) "Touch ID" else "your Mac password"
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(28)
        Step(
            when (next.mode) {
                GuardMode.Phone -> "Ask only on this phone?"
                GuardMode.Touch -> "Approve with $way?"
                GuardMode.Both -> "Ask on both?"
            },
        )
        Label("${stage.plea.dapp.name} asked for this.", style = Type.Body.copy(fontSize = 17.sp, lineHeight = 25.sp), color = Tone.Soft)
        Gap(18)
        when (next.mode) {
            GuardMode.Phone -> Point(Icons.Shield, "Everything waits here", "Your Mac can’t approve anything by itself anymore.")
            GuardMode.Touch -> {
                Point(Icons.Check, "Sites connect right away", "They see your address. They can’t move anything.")
                Point(Icons.Send, "Up to $${next.limit} a day goes out", "Sends, swaps and Spectra Pay you start on the Mac. Spectra has to be open on this phone.")
                Point(Icons.Shield, "The rest still waits here", "Larger amounts, staking, Cash and everything a site asks you to sign.")
                Point(Icons.Warning, "Only on your own Mac", if (next.finger) "Anyone whose finger is saved on it can approve." else "Anyone who knows its password can approve.", Tone.Down)
            }
            GuardMode.Both -> {
                Point(Icons.Laptop, "First on your Mac", "Every request starts with $way.")
                Point(Icons.Check, "Then here", "Nothing happens until you approve it on this phone too.")
            }
        }
        Gap(12)
    }
    Buttons("Cancel", "Allow", true, model, stage)
}

@Composable
private fun ChangeRow(change: Change) = Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    CoinMark(change.coin, 36)
    Column(Modifier.weight(1f)) {
        Label(change.coin.symbol, style = Type.Strong)
        Label(if (change.coin.trusted || change.coin.mint == Programs.STAKE) change.coin.name else "${change.coin.name}, unverified", style = Type.Small, color = if (change.coin.trusted || change.coin.mint == Programs.STAKE) Tone.Mute else Tone.Down)
    }
    Column(horizontalAlignment = Alignment.End) {
        val up = change.amount.signum() > 0
        Label((if (up) "+" else "−") + Format.amount(change.coin.amount, change.coin.decimals) + " " + change.coin.symbol, style = Type.Strong, color = if (up) Tone.Up else Tone.Down)
        change.coin.value?.let { Label(Format.usd(it), style = Type.Small) }
    }
}

@Composable
private fun LookCard(look: Look, index: Int, count: Int) {
    val check = look.check
    if (count > 1) Label("Transaction ${index + 1} of $count", Modifier.padding(start = 4.dp, bottom = 8.dp), Type.Strong, Tone.Soft)
    Card {
        Gap(6)
        Label("Changes to your wallet", style = Type.Small)
        if (look.changes.isEmpty()) Label("No changes to your balances.", Modifier.padding(vertical = 10.dp), Type.Body, Tone.Soft)
        look.changes.forEach { ChangeRow(it) }
        Gap(4)
    }
    val failure = check.failure
    val dangers = check.outcome.dangers
    if (failure != null || dangers.isNotEmpty()) Gap(10)
    when {
        Danger.WalletTakenOver in dangers || Danger.AccountGivenAway in dangers -> Warning("Spectra blocked this. It would give control of your wallet or tokens to someone else.")
        failure != null && index == 0 -> Warning("Solana would reject this: $failure")
        failure != null -> Warning("Spectra couldn’t check this one, so it could move anything in your wallet. It may depend on the one before it. Approve only if you trust the app.")
        look.approval -> Warning("This lets someone else spend your tokens later. Approve only if you expected that.")
    }
    if (look.lasting && failure == null) {
        Gap(10)
        Warning("This approval never expires. The app can keep it and use it days later, when the result may be different.")
    }
}

@Composable
private fun ReviewAsk(model: Approvals, stage: Stage.Review) = Page {
    val looks = stage.looks
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(16)
        DappHeader(model, 56)
        Gap(18)
        Headline(if (looks.size == 1) "Review transaction" else "Review ${looks.size} transactions", Modifier.fillMaxWidth(), TextAlign.Center)
        Gap(18)
        if (stage.changed) {
            Warning("The result changed since you opened this. Read it again before you approve.")
            Gap(12)
        }
        looks.forEachIndexed { index, look ->
            LookCard(look, index, looks.size)
            Gap(12)
        }
        Details {
            val sol = Holding.sol(BigInteger.valueOf(stage.fee))
            Fact("Network fee", if (stage.fee == 0L) "Paid by the app" else "${Format.amount(sol.amount, sol.decimals)} SOL")
            Fact("Programs", looks.flatMap { it.programs }.distinct().joinToString(", ").ifEmpty { "None" })
            Fact("Then", if (stage.plea.send != null) "Spectra sends it" else "The app sends it")
            if (model.testNetwork) Fact("Network", "Test network")
        }
        Gap(12)
        Label("Simulated on the current state of Solana. The result can change before it lands.", Modifier.padding(horizontal = 4.dp), Type.Small)
    }
    Buttons("Reject", "Approve", stage.allowed, model, stage)
}

@Composable
private fun EtherReviewAsk(model: Approvals, stage: Stage.EtherReview) = Page {
    val site = stage.site
    val effects = site.effects
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(16)
        DappHeader(model, 56)
        Gap(18)
        Headline(if (stage.allowed.isEmpty()) "Review transaction" else "Allow spending?", Modifier.fillMaxWidth(), TextAlign.Center)
        Gap(18)
        Card {
            Gap(6)
            Label("Changes to your wallet", style = Type.Small)
            if (stage.changes.isEmpty() && effects.leaving + effects.arriving == 0) Label(if (site.silent) "Spectra can’t tell what this changes." else "No changes to your balances.", Modifier.padding(vertical = 10.dp), Type.Body, Tone.Soft)
            stage.changes.forEach { ChangeRow(it) }
            if (effects.leaving > 0) Label("−${nfts(effects.leaving)}", Modifier.padding(vertical = 10.dp), Type.Strong, Tone.Down)
            if (effects.arriving > 0) Label("+${nfts(effects.arriving)}", Modifier.padding(vertical = 10.dp), Type.Strong, Tone.Up)
            Gap(4)
        }
        if (stage.blocked) {
            Gap(10)
            Warning("Spectra blocked this. It would let a private wallet, not an app, take your tokens. Fake sites steal this way.")
        } else stage.allowed.forEach {
            Gap(10)
            Warning("${Address.short(EthereumAddress.checksum(it.spender))} could take ${it.what} later, without asking again. Approve only if you expected that.")
        }
        if (site.silent) {
            Gap(10)
            Warning("Your balances stay the same, but this could give the app a permission it uses later. Approve only if you know what it does.")
        }
        if (site.lent) {
            Gap(10)
            Warning("You send ${Format.close(site.tx.value, Holding.ETH_DECIMALS)} ETH with this. It should come back, but the app could keep it.")
        }
        Gap(12)
        Details {
            if (site.tx.value.signum() > 0) Fact("You send", "${Format.close(site.tx.value, Holding.ETH_DECIMALS)} ETH")
            Fact("Network fee", "${Format.close(site.fee, Holding.ETH_DECIMALS)} ETH")
            Fact(if (site.contract) "App contract" else "To", Address.short(EthereumAddress.checksum(site.tx.to)))
            if (model.testNetwork) Fact("Network", "Test network")
        }
        Gap(12)
        Label("Simulated on the current state of Ethereum. The result can change before it lands.", Modifier.padding(horizontal = 4.dp), Type.Small)
    }
    Buttons("Reject", "Approve", !stage.blocked, model, stage)
}

private fun nfts(count: Int) = if (count == 1) "1 NFT" else "$count NFTs"

@Composable
private fun EtherTypedAsk(model: Approvals, stage: Stage.EtherTyped) = Page {
    val data = stage.plea.data
    val risk = data.risk
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(16)
        DappHeader(model, 56)
        Gap(18)
        Headline(
            when (risk) {
                is TypedRisk.Spending -> "Allow spending?"
                is TypedRisk.Payment -> "Send ${stage.what}?"
                TypedRisk.Selling -> "Sign a sell order?"
                else -> "Sign message"
            },
            Modifier.fillMaxWidth(),
            TextAlign.Center,
        )
        Gap(18)
        val blocked = stage.blocked
        val warning = when {
            blocked != null -> blocked
            risk is TypedRisk.Spending -> "${risk.spender?.let(Address::short) ?: "Someone"} could take ${stage.what} later, without asking again. Sign only if you expected that."
            risk is TypedRisk.Payment -> "This isn’t just a message. Once you sign, ${stage.what} can leave your wallet for ${Address.short(risk.to)} without asking you again."
            risk == TypedRisk.Selling -> "This lets someone buy your NFT or tokens at the price below. If you’re not selling anything, reject it."
            risk == TypedRisk.WalletControl -> "This can hand control of a wallet to someone else. Sign only if you know exactly what it does."
            data.contract != null -> "Spectra doesn’t know this kind of message. It could work like a permission, so sign only if you know what it does."
            else -> null
        }
        if (warning != null) {
            Warning(warning)
            Gap(10)
        }
        if (data.cut) {
            Warning("This message is too long to show in full. Sign only if you trust the app.")
            Gap(10)
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).panel(CardShape).verticalScroll(rememberScrollState()).padding(18.dp)) {
            Label(data.primary, style = Type.Strong)
            Gap(8)
            data.facts.forEach { fact ->
                Column(Modifier.fillMaxWidth().padding(start = (fact.depth.coerceAtMost(4) * 12).dp, top = 6.dp, bottom = 6.dp)) {
                    Label(fact.name, style = Type.Small)
                    if (fact.value.isNotEmpty()) Label(fact.value, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 20.sp))
                }
            }
        }
        Gap(12)
        Details {
            data.app?.let { Fact("App", it) }
            data.contract?.let { Fact("Contract", Address.short(it)) }
        }
        Gap(12)
        WalletRow(model)
        Gap(12)
        Label(if (risk == null) "Signing is free, but the app can use your signature later. Sign only if you trust it." else "Signing is free, but this message works like a permission.", Modifier.padding(horizontal = 4.dp), Type.Small)
    }
    Buttons("Reject", "Sign", stage.blocked == null, model, stage)
}

@Composable
private fun MessageAsk(model: Approvals, stage: Stage.Message) = Page {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(16)
        DappHeader(model, 56)
        Gap(18)
        Headline(if (stage.signIn != null) "Sign in to ${stage.signIn}" else "Sign message", Modifier.fillMaxWidth(), TextAlign.Center)
        Gap(18)
        stage.warning?.let {
            Warning(it)
            Gap(10)
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).panel(CardShape).verticalScroll(rememberScrollState()).padding(18.dp)) {
            val text = stage.text
            if (text != null) Label(text, Modifier.semantics { contentDescription = "Message" }, Type.Body.copy(fontSize = 15.sp))
            else Label(stage.hex, style = Type.Small.copy(fontSize = 13.sp), color = Tone.Soft)
        }
        Gap(12)
        WalletRow(model)
        Gap(12)
        Label("Signing a message is free and doesn’t move anything from your wallet.", Modifier.padding(horizontal = 4.dp), Type.Small)
    }
    Buttons("Cancel", "Sign", true, model, stage)
}

@Composable
private fun Waiting(text: String, model: Approvals? = null) = Page {
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        if (model?.dapp != null) {
            DappMark(model.dapp, model.icon, 56)
            Gap(28)
        }
        Pulse()
        Gap(22)
        Label(text, style = Type.Body, color = Tone.Soft, align = TextAlign.Center)
    }
}

@Composable
private fun Finished(text: String, close: () -> Unit) = Page {
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Tone.Glass), Alignment.Center) { Glyph(Icons.Check, 32.dp, Tone.Accent) }
        Gap(22)
        Label(text, Modifier.padding(horizontal = 16.dp), Type.Body.copy(fontSize = 17.sp), align = TextAlign.Center)
    }
    Pill("Close", close, primary = false)
}

@Composable
private fun Trouble(model: Approvals, stage: Stage.Problem, close: () -> Unit) = Page {
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Tone.Alarm), Alignment.Center) { Glyph(Icons.Close, 32.dp, Tone.Down) }
        Gap(22)
        Label(stage.text, Modifier.padding(horizontal = 16.dp), Type.Body.copy(fontSize = 17.sp), align = TextAlign.Center)
    }
    if (stage.retry) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Pill("Reject", model::reject, Modifier.weight(1f), primary = false)
        Pill("Try again", model::retry, Modifier.weight(1f))
    } else Pill("Close", close, primary = false)
}
