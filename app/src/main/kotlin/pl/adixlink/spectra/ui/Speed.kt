package pl.adixlink.spectra.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.EthereumFlow
import pl.adixlink.spectra.EthereumPace
import pl.adixlink.spectra.CoinFlow
import pl.adixlink.spectra.CoinPace
import pl.adixlink.spectra.SLIPPAGES
import pl.adixlink.spectra.SendFlow
import pl.adixlink.spectra.eth
import pl.adixlink.spectra.core.Format
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Speed
import java.math.BigInteger
import java.math.BigDecimal

private val Scrim = Color(0xB3000000)
private val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val LevelShape = RoundedCornerShape(18.dp)

private fun sol(lamports: Long) = "${Format.exact(BigInteger.valueOf(lamports), Holding.SOL_DECIMALS)} SOL"

val Speed.label: String
    get() = when (this) {
        Speed.Normal -> "Normal"
        Speed.Fast -> "Fast"
        Speed.Turbo -> "Turbo"
    }

private val Speed.note: String
    get() = when (this) {
        Speed.Normal -> "The fee most transactions pay now"
        Speed.Fast -> "Five times that, for busy moments"
        Speed.Turbo -> "25 times that, when it has to land"
    }

@Composable
fun SpeedButton(model: AppModel) {
    val coin = model.coinSending
    if (coin != null) return Round(Icons.Gauge, "Speed, ${coin.pace.label}", lit = coin.pace != CoinPace.Normal, onClick = model::openSpeed)
    val ethereum = model.ethereumSending
    if (ethereum != null) return Round(Icons.Gauge, "Speed, ${ethereum.pace.label}", lit = ethereum.pace != EthereumPace.Normal, onClick = model::openSpeed)
    val lit = model.speed != Speed.Normal || model.pushing
    Round(Icons.Gauge, "Speed, ${model.speed.label}${if (model.pushing) ", through Jito" else ""}", lit = lit, onClick = model::openSpeed)
}

@Composable
fun BoxScope.SpeedSheet(model: AppModel) {
    val open = model.tuning && (model.sending != null || model.coinSending != null || model.ethereumSending != null)
    if (Glassy.on) return FloatingSpeeds(model, open)
    BackHandler(open, model::closeSpeed)
    AnimatedVisibility(open, Modifier.matchParentSize(), fadeIn(tween(180)), fadeOut(tween(160))) {
        Box(Modifier.fillMaxSize().background(Scrim).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = model::closeSpeed))
    }
    AnimatedVisibility(open, Modifier.align(Alignment.BottomCenter), slideInVertically(tween(380, easing = Glide)) { it }, slideOutVertically(tween(240, easing = Glide)) { it }) {
        val coin = model.coinSending
        if (coin != null) return@AnimatedVisibility CoinSpeeds(model, coin)
        val ethereum = model.ethereumSending
        if (ethereum != null) return@AnimatedVisibility EthereumSpeeds(model, ethereum)
        val flow = model.sending ?: return@AnimatedVisibility
        Column(
            Modifier.fillMaxWidth().panel(SheetShape).clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(36.dp, 4.dp).clip(CircleShape).background(Tone.Track))
            Gap(18)
            Label("How fast it goes", style = Type.Section)
            Gap(4)
            Label("A higher fee gets your transaction into a block sooner when Solana is busy.", style = Type.Small)
            Gap(14)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Speed.entries.forEach { level -> Level(level, level == model.speed, flow) { model.chooseSpeed(level) } }
            }
            Gap(10)
            Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 68.dp).padding(start = 16.dp, end = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label("Push through Jito", style = Type.Strong)
                    Label(
                        when {
                            !flow.pushes -> "Jito only works on the real network, not on the test one."
                            !model.pushing -> "Sends it straight to Jito validators with a tip, ahead of the queue."
                            else -> flow.tip?.let { "Tip now, on top of the fee: ${sol(it)}" } ?: "Reading the current tip"
                        },
                        style = Type.Small,
                    )
                }
                Toggle(model.pushing, "Push through Jito", flow.pushes, model::togglePush)
            }
            Gap(14)
            Pill("Done", model::closeSpeed)
        }
    }
}

private val CoinFlow.calm: String get() = "${network.chain.name} isn’t busy, so every speed costs the same right now."

@Composable
private fun CoinSpeeds(model: AppModel, flow: CoinFlow) = Speeds(model, "${if (flow.flat) flow.calm else "A higher fee gets your ${flow.holding.symbol} into a block sooner."} ${flow.network.rhythm}") {
    CoinPace.entries.forEach { pace ->
        Choice(pace.label, pace.note, flow.fee(pace)?.let { "${Format.exact(BigInteger.valueOf(it), flow.holding.decimals)} ${flow.holding.symbol}" } ?: "", pace == flow.pace) { model.chooseCoinPace(pace) }
    }
}

@Composable
private fun EthereumSpeeds(model: AppModel, flow: EthereumFlow) = Speeds(model, "A higher tip gets your transaction into a block sooner. An Ethereum block comes every 12 seconds.") {
    EthereumPace.entries.forEach { pace -> Choice(pace.label, pace.note, flow.fee(pace)?.let(::eth) ?: "", pace == flow.pace) { model.chooseEthereumPace(pace) } }
}

@Composable
private fun Speeds(model: AppModel, note: String, choices: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().panel(SheetShape).clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
) {
    Box(Modifier.align(Alignment.CenterHorizontally).size(36.dp, 4.dp).clip(CircleShape).background(Tone.Track))
    Gap(18)
    Label("How fast it goes", style = Type.Section)
    Gap(4)
    Label(note, style = Type.Small)
    Gap(14)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { choices() }
    Gap(14)
    Pill("Done", model::closeSpeed)
}

@Composable
private fun Level(level: Speed, on: Boolean, flow: SendFlow, onClick: () -> Unit) = Choice(level.label, level.note, flow.fee(level)?.let(::sol) ?: "", on, onClick)

@Composable
private fun Choice(name: String, note: String, fee: String, on: Boolean, onClick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .semantics {
            selected = on
            contentDescription = "$name speed"
        }
        .press(role = Role.RadioButton, onClick = onClick)
        .clip(LevelShape)
        .background(if (on) Tone.Glass else Tone.Faint)
        .defaultMinSize(minHeight = 64.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Label(name, style = Type.Strong, color = if (on) Tone.Accent else Tone.Ink)
        Label(note, style = Type.Small)
    }
    Label(fee, style = Type.Body.copy(fontSize = 14.sp), color = if (on) Tone.Ink else Tone.Mute)
    Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) Tone.Accent else Tone.Track), Alignment.Center) { if (on) Glyph(Icons.Check, 14.dp, Tone.OnAccent) }
}

private fun SlipChoice.note(): String = when (bps) {
    null -> "Jupiter sets a limit for each trade from how the price moves now"
    50 -> "For calm pairs with a lot of trading"
    100 -> "A little more room when prices move fast"
    else -> "For new tokens and memecoins, with more price risk"
}

private class SlipChoice(val bps: Int?, val label: String)

@Composable
fun BoxScope.SwapSettingsSheet(model: AppModel) {
    val open = model.swapTuning && model.swapping != null
    if (Glassy.on) return FloatingSlippage(model, open)
    BackHandler(open, model::closeSwapSettings)
    AnimatedVisibility(open, Modifier.matchParentSize(), fadeIn(tween(180)), fadeOut(tween(160))) {
        Box(Modifier.fillMaxSize().background(Scrim).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = model::closeSwapSettings))
    }
    AnimatedVisibility(open, Modifier.align(Alignment.BottomCenter), slideInVertically(tween(380, easing = Glide)) { it }, slideOutVertically(tween(240, easing = Glide)) { it }) {
        Column(
            Modifier.fillMaxWidth().panel(SheetShape).clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(36.dp, 4.dp).clip(CircleShape).background(Tone.Track))
            Gap(18)
            Label("Slippage", style = Type.Section)
            Gap(4)
            Label("How far the price may move before the swap is canceled instead of going through at a worse price.", style = Type.Small)
            Gap(14)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf(SlipChoice(null, "Auto")) + SLIPPAGES.map { SlipChoice(it, "${BigDecimal(it).movePointLeft(2).stripTrailingZeros().toPlainString()}%") }).forEach { choice ->
                    val on = choice.bps == model.slippage
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .semantics {
                                selected = on
                                contentDescription = "${choice.label} slippage"
                            }
                            .press(role = Role.RadioButton) { model.chooseSlippage(choice.bps) }
                            .clip(LevelShape)
                            .background(if (on) Tone.Glass else Tone.Faint)
                            .defaultMinSize(minHeight = 64.dp)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        Arrangement.spacedBy(12.dp),
                        Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Label(choice.label, style = Type.Strong, color = if (on) Tone.Accent else Tone.Ink)
                            Label(choice.note(), style = Type.Small)
                        }
                        Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) Tone.Accent else Tone.Track), Alignment.Center) { if (on) Glyph(Icons.Check, 14.dp, Tone.OnAccent) }
                    }
                }
            }
            Gap(14)
            Pill("Done", model::closeSwapSettings)
        }
    }
}

private val Paces = listOf(Icons.Clock, Icons.Chevrons, Icons.Zap)

@Composable
private fun Pace(order: Int, name: String, note: String, fee: String?, on: Boolean, last: Int, onClick: () -> Unit) =
    FloatRow(Paces[order], name, note, last - order, on, "$name speed", end = { if (fee != null) Label(fee, style = Type.Small.copy(fontWeight = FontWeight.SemiBold), color = if (on) Tone.Ink else Tone.Soft) }, onClick = onClick)

@Composable
private fun BoxScope.FloatingSpeeds(model: AppModel, open: Boolean) = Floating(open, model::closeSpeed, "Close") {
    val coin = model.coinSending
    val ethereum = model.ethereumSending
    val flow = model.sending
    when {
        coin != null -> {
            if (coin.flat) FloatHead("Same price", coin.calm, CoinPace.entries.size)
            CoinPace.entries.forEach { pace ->
                Pace(pace.ordinal, pace.label, pace.note, coin.fee(pace)?.let { fee -> cost(coin.holding.price?.let { it * fee / 100_000_000.0 }, "${Format.exact(BigInteger.valueOf(fee), coin.holding.decimals)} ${coin.holding.symbol}") }, pace == coin.pace, 2) {
                    model.closeSpeed()
                    model.chooseCoinPace(pace)
                }
            }
        }
        ethereum != null -> EthereumPace.entries.forEach { pace ->
            Pace(pace.ordinal, pace.label, pace.note, ethereum.fee(pace)?.let { fee -> cost(model.feed?.etherPrice?.let { it * ether(fee) }, eth(fee)) }, pace == ethereum.pace, 2) {
                model.closeSpeed()
                model.chooseEthereumPace(pace)
            }
        }
        flow != null -> {
            val price = model.feed?.holding(Holding.SOL)?.price
            Speed.entries.forEach { level ->
                val note = when (level) {
                    Speed.Normal -> "The usual fee"
                    Speed.Fast -> "For busy moments"
                    Speed.Turbo -> "When it has to land"
                }
                Pace(level.ordinal, level.label, note, flow.fee(level)?.let { fee -> cost(price?.let { it * fee / 1e9 }, sol(fee)) }, level == model.speed, 3) {
                    model.closeSpeed()
                    model.chooseSpeed(level)
                }
            }
            val note = when {
                !flow.pushes -> "Only on the real network"
                !model.pushing -> "Ahead of the queue"
                else -> flow.tip?.let { tip -> "Tip ${cost(price?.let { it * tip / 1e9 }, sol(tip))} on top of the fee" } ?: "Reading the current tip"
            }
            FloatRow(Icons.Send, "Push through Jito", note, 0, end = { Toggle(model.pushing, "Push through Jito", flow.pushes, model::togglePush) })
        }
    }
}

@Composable
private fun BoxScope.FloatingSlippage(model: AppModel, open: Boolean) = Floating(open, model::closeSwapSettings, "Close") {
    val choices = listOf(
        Triple(null as Int?, "Set for each swap from the price now", Icons.Spark),
        Triple(50, "For calm pairs", Icons.Wave),
        Triple(100, "When prices move fast", Icons.Waves),
        Triple(300, "For new tokens, with more price risk", Icons.Tides),
    )
    FloatHead("Slippage", "How far the price may move before the swap is canceled.", choices.size)
    choices.forEachIndexed { i, (bps, note, icon) ->
        val name = bps?.let(::slipped) ?: "Auto"
        FloatRow(icon, name, note, choices.lastIndex - i, bps == model.slippage, "$name slippage") {
            model.closeSwapSettings()
            model.chooseSlippage(bps)
        }
    }
}
