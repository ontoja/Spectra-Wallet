package pl.adixlink.spectra.ui

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.QrArt
import java.math.BigInteger

private val SquareShape = RoundedCornerShape(16.dp)
private val QrShape = RoundedCornerShape(32.dp)

private fun Chain.coin(): Holding = when (this) {
    Chain.Solana -> Holding.sol(BigInteger.ZERO)
    Chain.Bitcoin -> Holding.btc(BigInteger.ZERO)
    Chain.Litecoin -> Holding.ltc(BigInteger.ZERO)
    Chain.Ethereum -> Holding.eth(EthereumAsset.Eth, BigInteger.ZERO, test = false)
}

private const val FRESH = " A new address appears after each deposit, and your earlier ones keep working."

private fun middle(address: String): String = if (address.length <= 16) address else "${address.take(6)}...${address.takeLast(6)}"

@Composable
fun ReceivePickScreen(model: AppModel) = Page {
    val session = model.session ?: return@Page
    SideBar("Receive", model::back, close = Glassy.on)
    if (Glassy.on) Step("Choose a coin") else Gap(12)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(if (Glassy.on) 0.dp else 10.dp)) {
        NickRow(model)
        ReceiveRow(Chain.Solana, session.address) { model.openReceive(Chain.Solana) }
        if (session.bitcoin != null) model.address(Chain.Bitcoin)?.let { ReceiveRow(Chain.Bitcoin, it) { model.openReceive(Chain.Bitcoin) } }
        session.litecoin?.let { ReceiveRow(Chain.Litecoin, it) { model.openReceive(Chain.Litecoin) } }
        session.ethereum?.let { ReceiveRow(Chain.Ethereum, it) { model.openReceive(Chain.Ethereum) } }
    }
    if (model.testNetwork) Label("This version runs on test networks. Send only test coins here.", Modifier.fillMaxWidth().padding(8.dp), Type.Small, align = TextAlign.Center)
}

@Composable
private fun ReceiveRow(chain: Chain, address: String, onOpen: () -> Unit) {
    if (Glassy.on) return CalmReceiveRow(chain, address, onOpen)
    Row(
    Modifier.fillMaxWidth().press(onClick = onOpen).semantics { contentDescription = "Receive on ${chain.name}" }.panel(RowShape).height(88.dp).padding(start = 16.dp, end = 16.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val (copied, copy) = rememberCopied(address)
    CoinMark(chain.coin(), 52)
    Column(Modifier.weight(1f)) {
        Label(chain.name, style = Type.Strong.copy(fontSize = 19.sp, lineHeight = 24.sp))
        Label(if (copied) "Address copied" else Address.short(address), style = Type.Body.copy(fontSize = 16.sp), color = if (copied) Tone.Accent else Tone.Mute)
    }
    Square(Icons.Receive, "Show the ${chain.name} QR code", onOpen)
    Square(Icons.Copy, "Copy the ${chain.name} address", copy)
}
}

@Composable
private fun NickRow(model: AppModel) {
    val book = model.book ?: return
    LaunchedEffect(book) { book.refresh() }
    if (book.own == null) return
    val nick = book.nick
    val share = rememberShareNick(nick.orEmpty())
    val open = if (nick == null) model::openNick else share
    val shape = if (Glassy.on) Modifier.height(80.dp) else Modifier.panel(RowShape).height(88.dp).padding(horizontal = 16.dp)
    Row(Modifier.fillMaxWidth().press(onClick = open).semantics { contentDescription = if (nick == null) "Pick a nick" else "Share $nick" }.then(shape), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        NickMark(if (Glassy.on) 50 else 52)
        Column(Modifier.weight(1f)) {
            Label(nick ?: "Pick a nick", style = Type.Name)
            Label(if (nick == null) "Friends type it instead of your address" else "Works for every coin in Spectra", style = Type.Small)
        }
        if (nick == null) Glyph(Icons.Forward, 20.dp, Tone.Mute)
        else if (Glassy.on) Box(Modifier.clip(CircleShape).background(Tone.Surface).size(48.dp), Alignment.Center) { Glyph(Icons.Share, 20.dp) }
        else Box(Modifier.clip(SquareShape).background(Tone.Raised).size(50.dp), Alignment.Center) { Glyph(Icons.Share, 22.dp) }
    }
}

@Composable
private fun CalmReceiveRow(chain: Chain, address: String, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().press(onClick = onOpen).semantics { contentDescription = "Receive on ${chain.name}" }.height(80.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    val (copied, copy) = rememberCopied(address)
    CoinMark(chain.coin(), 50)
    Column(Modifier.weight(1f)) {
        Label(chain.name, style = Type.Name)
        Label(if (copied) "Address copied" else Address.short(address), style = Type.Small, color = if (copied) Tone.Accent else Tone.Mute)
    }
    Box(Modifier.press(onClick = copy).clip(CircleShape).background(Tone.Surface).size(48.dp), Alignment.Center) {
        Glyph(if (copied) Icons.Check else Icons.Copy, 20.dp, if (copied) Tone.Accent else Tone.Ink, "Copy the ${chain.name} address")
    }
}

@Composable
private fun Square(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) =
    Box(Modifier.press(onClick = onClick).clip(SquareShape).background(Tone.Raised).size(50.dp), Alignment.Center) { Glyph(icon, 22.dp, Tone.Ink, label) }

private fun advice(model: AppModel, chain: Chain): String = when {
    chain == Chain.Ethereum && model.testNetwork -> "Ethereum’s Hoodi test network. Send only test ETH here."
    chain == Chain.Ethereum -> "Send only ETH, stETH, USDC and USDT on the Ethereum network. Coins sent on Base, Arbitrum, BNB Chain or another network won’t show up here."
    chain == Chain.Bitcoin && model.testNetwork -> "Bitcoin’s Signet test network. Send only test BTC here." + if (model.freshBitcoin) FRESH else ""
    chain == Chain.Bitcoin -> "Send only BTC on the Bitcoin network here." + if (model.freshBitcoin) FRESH else ""
    chain == Chain.Litecoin && model.testNetwork -> "Litecoin test network. Send only test LTC here."
    chain == Chain.Litecoin -> "Send only LTC on the Litecoin network here."
    model.testNetwork -> "Solana test network. Send only test SOL here."
    else -> "Send only SOL and Solana tokens here."
}

@Composable
fun ReceiveScreen(model: AppModel, chain: Chain) = Page {
    val address = model.address(chain) ?: return@Page
    val context = LocalContext.current
    val art = remember(address) { QrArt.of(address) }
    val (copied, copy) = rememberCopied(address)
    fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, address)
        context.startActivity(Intent.createChooser(send, null))
    }
    val nick = model.book?.nick
    val shareNick = rememberShareNick(nick.orEmpty())
    val shareLabel = if (nick != null && nick.length <= 11) "Share $nick" else "Share nick"
    val rules = advice(model, chain).let { if (nick != null && it.startsWith("Send only")) "From another wallet, s" + it.drop(1) else it }
    if (Glassy.on && nick != null) {
        SideBar("Receive", model::back)
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            BigNick(nick)
            Label("Works for every coin in Spectra", style = Type.Body, color = Tone.Soft)
            Gap(if (lowScreen()) 20 else 32)
            Box(Modifier.weight(1f, fill = false).sizeIn(maxWidth = 280.dp, maxHeight = 280.dp).aspectRatio(1f).semantics { contentDescription = "QR code with your ${chain.name} address" }) { Code(art, chain) }
            Gap(if (lowScreen()) 18 else 28)
            Label(chain.name, Modifier.semantics { heading() }, Type.Figure)
            Gap(4)
            Label(Address.short(address), style = Type.Strong, color = Tone.Soft)
            Gap(12)
            Label(rules, Modifier.padding(horizontal = 16.dp), Type.Small.copy(lineHeight = 21.sp), align = TextAlign.Center)
        }
        Gap(12)
        return@Page Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill(if (copied) "Copied" else "Copy address", copy, Modifier.weight(1f), primary = false)
            Pill(shareLabel, shareNick, Modifier.weight(1.2f), icon = Icons.Share)
        }
    }
    if (Glassy.on) {
        SideBar("Receive", model::back)
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f, fill = false).sizeIn(maxWidth = 300.dp, maxHeight = 300.dp).aspectRatio(1f).semantics { contentDescription = "QR code with your ${chain.name} address" }) { Code(art, chain) }
            Gap(38)
            Label(chain.name, Modifier.semantics { heading() }, Type.Step.copy(fontSize = 34.sp, lineHeight = 40.sp))
            Gap(6)
            Label(Address.short(address), style = Type.Name, color = Tone.Soft)
            Gap(12)
            Label(advice(model, chain), Modifier.padding(horizontal = 16.dp), Type.Small.copy(lineHeight = 21.sp), align = TextAlign.Center)
        }
        Gap(12)
        return@Page Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("Share", ::share, Modifier.weight(1f), primary = false, icon = Icons.Share)
            Pill(if (copied) "Copied" else "Copy address", copy, Modifier.weight(1.5f), icon = if (copied) Icons.Check else Icons.Copy)
        }
    }
    var whole by rememberSaveable(address) { mutableStateOf(false) }
    val turn by animateFloatAsState(if (whole) 180f else 0f, label = "turn")
    SideBar("Receive", model::back)
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        if (nick != null) {
            BigNick(nick)
            Label("Works for every coin in Spectra", style = Type.Body, color = Tone.Mute)
            Gap(18)
        }
        Box(
            Modifier.weight(1f, fill = false).aspectRatio(1f, matchHeightConstraintsFirst = true).panel(QrShape).padding(28.dp)
                .semantics { contentDescription = "QR code with your ${chain.name} address" },
        ) { Code(art, chain) }
        Gap(18)
        Row(
            Modifier.fillMaxWidth().press { whole = !whole }.semantics { contentDescription = if (whole) "Hide the whole address" else "Show the whole address" }.padding(horizontal = 4.dp, vertical = 10.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Label(chain.name, style = Type.Strong.copy(fontSize = 18.sp))
            Label("•", style = Type.Body, color = Tone.Mute)
            Label(middle(address), style = Type.Body.copy(fontSize = 18.sp), color = Tone.Soft)
            Spacer(Modifier.weight(1f))
            Glyph(Icons.Down, 22.dp, Tone.Mute, modifier = Modifier.graphicsLayer { rotationZ = turn })
        }
        AnimatedVisibility(whole) {
            Label(address, Modifier.fillMaxWidth().padding(horizontal = 4.dp), Type.Body.copy(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium))
        }
        Label(
            rules,
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            Type.Small,
        )
    }
    Gap(12)
    Pill(if (copied) "Address copied" else "Copy address", copy)
    Gap(10)
    if (nick != null) Pill(shareLabel, shareNick, primary = false) else Pill("Share", ::share, primary = false)
}

@Composable
private fun Code(art: QrArt, chain: Chain) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    val module = maxWidth / art.size
    Canvas(Modifier.fillMaxSize()) {
        val cell = size.minDimension / art.size
        val ink = Tone.Ink
        for (y in 0 until art.size) for (x in 0 until art.size) {
            if (art.dot(x, y)) drawCircle(ink, QrArt.DOT * cell, Offset((x + 0.5f) * cell, (y + 0.5f) * cell))
        }
        art.corners.forEach { (fx, fy) ->
            val corner = Offset(fx * cell, fy * cell)
            drawRoundRect(ink, corner + Offset(cell / 2, cell / 2), Size(6 * cell, 6 * cell), CornerRadius(1.1f * cell), style = Stroke(cell))
            drawRoundRect(ink, corner + Offset(2 * cell, 2 * cell), Size(3 * cell, 3 * cell), CornerRadius(0.8f * cell))
        }
    }
    if (art.logo > 0 && Glassy.on) CoinMark(chain.coin(), (module * (art.logo - 1.5f)).value.toInt())
    else if (art.logo > 0) Box(Modifier.size(module * (art.logo - 1)).clip(RoundedCornerShape(28)).background(Tone.Raised), Alignment.Center) {
        CoinMark(chain.coin(), (module * (art.logo - 1) * 0.7f).value.toInt())
    }
}
