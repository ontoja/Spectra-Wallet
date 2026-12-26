package pl.adixlink.spectra.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.CoinFlow
import pl.adixlink.spectra.SendStage
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.CoinTarget
import java.math.BigInteger

private fun CoinFlow.exact(units: Long) = "${Format.exact(BigInteger.valueOf(units), holding.decimals)} ${holding.symbol}"

private fun btc(satoshis: Long) = "${Format.exact(BigInteger.valueOf(satoshis), Holding.BTC_DECIMALS)} BTC"

@Composable
fun CoinSendScreen(model: AppModel) = Page {
    val flow = model.coinSending ?: return@Page
    val recipient = flow.recipient
    val sent = model.feed?.sentTo(flow.network.chain).orEmpty()
    SideBar("Send ${flow.holding.symbol}", model::back)
    RecipientPage(
        text = flow.to,
        recipient = recipient,
        coin = flow.network.holding(BigInteger.ZERO),
        recent = sent.take(6),
        description = "${flow.holding.name} address",
        note = when {
            flow.problem != null -> flow.problem
            flow.to.isEmpty() -> null
            recipient == null -> (flow.target as? CoinTarget.Wrong)?.complaint
            recipient in sent -> "You sent to this address before."
            else -> "Check the whole address, not just both ends."
        },
        problem = flow.problem != null || flow.to.length >= WHOLE && recipient == null,
        busy = flow.checking,
        onChange = { flow.address(it) },
        onScan = model::openScan,
        read = { text -> (flow.network.read(text) as? CoinTarget.Valid)?.address ?: text },
        onRecent = { address ->
            flow.address(address)
            model.continueCoin()
        },
        onContinue = model::continueCoin,
        at = { model.feed?.sentAt(flow.network.chain, it) },
        name = flow.name,
    )
}

@Composable
fun CoinAmountScreen(model: AppModel) = Page {
    val flow = model.coinSending ?: return@Page
    val holding = flow.holding
    val recipient = flow.recipient ?: return@Page
    val over = flow.loaded && flow.amount > flow.available
    SideBar("Send", model::back, flow.called) { SpeedButton(model) }
    SendPad(
        input = flow.input,
        coin = holding,
        available = flow.available,
        over = over,
        hidden = model.hidden,
        note = flow.problem,
        quiet = when {
            !flow.loaded -> "Loading your ${holding.symbol}"
            flow.waiting > 0 && !model.hidden -> "${flow.exact(flow.waiting)} is still confirming and can’t be sent yet."
            else -> null
        },
        several = model.feed?.assets.orEmpty().count { it.amount.signum() > 0 } > 1,
        onCoin = model::changeAsset,
        onKey = flow::press,
        onErase = flow::erase,
        onShare = flow::share,
        onMax = flow::useMax,
        onToggle = flow::toggle,
        to = recipient,
        named = flow.name.found,
    )
    Gap(8)
    Pill(
        if (Glassy.on) sendAction(flow.checking, flow.amount, over, holding) else when {
            flow.checking -> "Checking"
            over -> "Not enough ${holding.symbol}"
            flow.amount.signum() == 0 -> "Enter an amount"
            else -> "Review"
        },
        model::reviewCoin,
        enabled = flow.amount.signum() > 0 && !over && !flow.checking,
    )
}

@Composable
fun CoinReviewScreen(model: AppModel) = Page {
    val flow = model.coinSending ?: return@Page
    val plan = flow.plan ?: return@Page
    val holding = flow.holding
    val to = flow.recipient ?: return@Page
    if (Glassy.on) {
        SideBar("Review", model::back)
        val left = BigInteger.valueOf((holding.amount.toLong() - plan.amount - plan.fee).coerceAtLeast(0))
        return@Page CalmReview(
            holding,
            holding.usd(BigInteger.valueOf(plan.amount)),
            flow.exact(plan.amount),
            to,
            to in model.feed?.sentTo(flow.network.chain).orEmpty(),
            flow.pace.label,
            model::openSpeed,
            listOf(
                "Network fee" to cost(holding.price?.let { it * plan.fee / 100_000_000.0 }, flow.exact(plan.fee)),
                "Left in ${holding.name}" to if (model.hidden) HIDDEN else holding.usd(left) ?: flow.exact(left.toLong()),
            ),
            null,
            flow.checking,
            model::confirmCoin,
            flow.problem,
            flow.name.found,
            model.fromComputer,
        )
    }
    SideBar("Review send", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        BigWorth(holding.usd(BigInteger.valueOf(plan.amount)), flow.exact(plan.amount))
        ReviewRow("Recipient", recipientLine(to, flow.name.found)) {
            Label(to, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium))
            Gap(6)
            Label(if (model.testNetwork) "On the ${holding.name} test network." else "On the ${holding.name} network.", style = Type.Small, color = Tone.Mute)
        }
        Line()
        ReviewRow("Speed", "${flow.pace.label}, ${flow.pace.note.lowercase()}", description = "Speed, ${flow.pace.label}", onClick = model::openSpeed)
        Line()
        ReviewRow("Network fee", "${holding.symbol} • " + feeWorth(holding.price?.let { it * plan.fee / 100_000_000.0 }, flow.exact(plan.fee))) {
            Fact("Network fee", flow.exact(plan.fee))
            if (plan.change > 0) Fact("Change back to you", if (model.hidden) HIDDEN else flow.exact(plan.change))
            Fact("Left in your wallet", if (model.hidden) HIDDEN else flow.exact((holding.amount.toLong() - plan.amount - plan.fee).coerceAtLeast(0)))
        }
        Line()
        ReviewRow("Sending", flow.exact(plan.amount))
        Gap(12)
    }
    Label("Checked before signing. You can’t undo a transaction once it’s sent.", Modifier.fillMaxWidth().padding(horizontal = 8.dp), Type.Small, align = TextAlign.Center)
    Gap(12)
    HoldButton(if (flow.checking) "Checking" else "Hold to send", !flow.checking, model::confirmCoin)
}

@Composable
fun CoinResultScreen(model: AppModel) = Page {
    val flow = model.coinSending ?: return@Page
    val plan = flow.plan ?: return@Page
    val to = flow.recipient ?: return@Page
    val context = LocalContext.current
    val what = flow.exact(plan.amount)
    if (Glassy.on) {
        val short = round(flow.holding.usd(BigInteger.valueOf(plan.amount)) ?: what)
        Result(
            flow.stage,
            doing = "Sending $short" to "$what to ${flow.called}",
            done = "$short is on its way" to "$what to ${flow.called}. ${flow.holding.name} confirms it in ${flow.network.patience}.",
            failed = "Not sent",
            unclear = "The connection dropped while sending $what. Check your ${flow.holding.symbol} activity before you send again.",
            coin = flow.holding,
        )
        return@Page ResultButtons(flow.stage, flow.explorer(), model::back)
    }
    Result(
        flow.stage,
        doing = "Sending" to "$what is on its way to ${flow.called}.",
        done = "Sent" to "$what is on its way to ${flow.called}. ${flow.holding.name} confirms it in ${flow.network.patience}.",
        failed = "Not sent",
        unclear = "The connection dropped while sending $what. Check your ${flow.holding.symbol} activity before you send again.",
    )
    val link = flow.explorer()
    if (link != null && (flow.stage == SendStage.Sent || flow.stage == SendStage.Unclear)) ExplorerLink(flow.network.site, link)
    Pill("Back to wallet", model::back)
}

@Composable
internal fun ExplorerLink(site: String, link: String, color: Color = Tone.Accent) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().press { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }.padding(vertical = 12.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        Label("View on $site", style = Type.Body.copy(fontSize = 17.sp), color = color)
        Glyph(Icons.Forward, 16.dp, color)
    }
}

@Composable
fun SpeedUpScreen(model: AppModel) = Page {
    val flow = model.speeding ?: return@Page
    SideBar("Speed up", model::back)
    val sent = flow.sent
    val plan = flow.plan
    if (sent == null || plan == null) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Label(flow.problem ?: "Checking your transaction", style = Type.Body.copy(fontSize = 17.sp, lineHeight = 24.sp), color = if (flow.problem == null) Tone.Mute else Tone.Ink, align = TextAlign.Center)
        }
        if (flow.problem != null) Pill("Close", model::back, primary = false)
        return@Page
    }
    val extra = plan.fee - sent.fee
    val price = model.feed?.bitcoin?.price
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        BigWorth(null, "+${btc(extra)}")
        Label("The same payment goes out again with a higher fee and replaces the one that is waiting. The recipient gets the same amount, once.", Modifier.fillMaxWidth().padding(horizontal = 12.dp), Type.Small, align = TextAlign.Center)
        Gap(16)
        ReviewRow("Recipient", Address.short(sent.to)) {
            Label(sent.to, style = Type.Body.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium))
        }
        Line()
        ReviewRow("Recipient gets", if (model.hidden) HIDDEN else btc(sent.pay.value))
        Line()
        ReviewRow("Fee now", btc(sent.fee))
        Line()
        ReviewRow("New fee", "BTC • " + feeWorth(price?.let { it * plan.fee / 100_000_000.0 }, btc(plan.fee))) {
            Fact("New fee", btc(plan.fee))
            Fact("Added", btc(extra))
        }
        Gap(12)
    }
    Label("If the first one confirms before this, you pay only its fee.", Modifier.fillMaxWidth().padding(horizontal = 8.dp), Type.Small, align = TextAlign.Center)
    Gap(12)
    HoldButton("Hold to speed up", true, model::confirmSpeedUp)
}

@Composable
fun SpeedUpResultScreen(model: AppModel) = Page {
    val flow = model.speeding ?: return@Page
    Result(
        flow.stage,
        doing = "Speeding up" to "Sending your payment again with a higher fee.",
        done = "Sped up" to "Your payment now pays a higher fee, so miners should pick it up sooner.",
        failed = "Not sped up",
        unclear = "The connection dropped. Your payment is safe either way: only one of the two can go through. Check your BTC activity in a moment.",
    )
    val link = flow.explorer()
    if (Glassy.on) return@Page ResultButtons(flow.stage, link, model::back)
    if (link != null && (flow.stage == SendStage.Sent || flow.stage == SendStage.Unclear)) ExplorerLink(flow.site, link)
    Pill("Back to wallet", model::back)
}

private const val WHOLE = 25
