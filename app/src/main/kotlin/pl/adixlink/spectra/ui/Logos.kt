package pl.adixlink.spectra.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.Holding

enum class Logo { Solana, Bitcoin, Litecoin, Ethereum, Lido, Usdc, Usdt, Cash }

private val USDC = setOf("EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU")
private const val USDT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"

fun logo(coin: Holding): Logo? = when {
    coin.bitcoin -> Logo.Bitcoin
    coin.litecoin -> Logo.Litecoin
    coin.ethereum -> when (EthereumAsset.find(coin.mint)) {
        EthereumAsset.Eth -> Logo.Ethereum
        EthereumAsset.Steth -> Logo.Lido
        EthereumAsset.Usdc -> Logo.Usdc
        EthereumAsset.Usdt -> Logo.Usdt
        null -> null
    }
    coin.mint == null || coin.mint == Holding.SOL_MINT -> Logo.Solana
    coin.mint in USDC -> Logo.Usdc
    coin.mint == Dollars.LENT && Glassy.on -> Logo.Cash
    coin.mint == USDT -> Logo.Usdt
    else -> null
}

@Composable
fun BuiltInLogo(logo: Logo, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxSize()) {
    when (logo) {
        Logo.Solana -> solana()
        Logo.Bitcoin -> bitcoin()
        Logo.Litecoin -> litecoin()
        Logo.Ethereum -> ethereum(Color(0xFF627EEA))
        Logo.Lido -> ethereum(Color(0xFF00A3FF))
        Logo.Usdc -> usdc()
        Logo.Usdt -> usdt()
        Logo.Cash -> cash()
    }
}

@Composable
fun RemoteLogo(url: String, fallback: @Composable () -> Unit) {
    var loaded by remember(url) { mutableStateOf(false) }
    Box {
        if (!loaded) fallback()
        AsyncImage(
            model = url,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onState = { loaded = it is AsyncImagePainter.State.Success },
        )
    }
}

private fun DrawScope.solana() {
    val w = size.width
    drawCircle(if (Glassy.on) Color(0xFF1C1C20) else Color(0xFF101014))
    val paint = Brush.linearGradient(listOf(Color(0xFF9945FF), Color(0xFF14F195)), Offset(w * 0.25f, w * 0.75f), Offset(w * 0.75f, w * 0.25f))
    val left = w * 0.24f
    val right = w * 0.76f
    val lean = w * 0.09f
    val bar = w * 0.1f
    listOf(0.29f to true, 0.45f to false, 0.61f to true).forEach { (top, forward) ->
        val y = w * top
        val path = Path().apply {
            if (forward) {
                moveTo(left + lean, y)
                lineTo(right, y)
                lineTo(right - lean, y + bar)
                lineTo(left, y + bar)
            } else {
                moveTo(left, y)
                lineTo(right - lean, y)
                lineTo(right, y + bar)
                lineTo(left + lean, y + bar)
            }
            close()
        }
        drawPath(path, paint)
    }
}

private fun DrawScope.bitcoin() {
    val w = size.width
    drawCircle(Color(0xFFF7931A))
    val line = w * 0.085f
    val ink = Color.White
    rotate(14f) {
        fun lobe(top: Float, bottom: Float, reach: Float) = drawPath(
            Path().apply {
                val bend = (bottom - top) / 2 * w
                moveTo(w * 0.36f, w * top)
                lineTo(w * reach - bend, w * top)
                arcTo(Rect(w * reach - 2 * bend, w * top, w * reach, w * bottom), -90f, 180f, false)
                lineTo(w * 0.36f, w * bottom)
            },
            ink,
            style = Stroke(line, join = StrokeJoin.Round),
        )
        lobe(0.31f, 0.49f, 0.64f)
        lobe(0.49f, 0.69f, 0.69f)
        drawLine(ink, Offset(w * 0.41f, w * 0.31f), Offset(w * 0.41f, w * 0.69f), line)
        listOf(0.44f, 0.55f).forEach { x ->
            drawLine(ink, Offset(w * x, w * 0.2f), Offset(w * x, w * 0.31f), line * 0.8f)
            drawLine(ink, Offset(w * x, w * 0.69f), Offset(w * x, w * 0.8f), line * 0.8f)
        }
    }
}

private fun DrawScope.litecoin() {
    val w = size.width
    drawCircle(Color(0xFF345D9D))
    val line = w * 0.1f
    val ink = Color.White
    drawLine(ink, Offset(w * 0.44f, w * 0.24f), Offset(w * 0.38f, w * 0.72f), line, StrokeCap.Round)
    drawLine(ink, Offset(w * 0.38f, w * 0.72f), Offset(w * 0.7f, w * 0.72f), line, StrokeCap.Round)
    drawLine(ink, Offset(w * 0.28f, w * 0.55f), Offset(w * 0.58f, w * 0.42f), line * 0.85f, StrokeCap.Round)
}

private fun DrawScope.ethereum(back: Color) {
    val w = size.width
    drawCircle(back)
    fun facet(alpha: Float, vararg points: Pair<Float, Float>) = drawPath(
        Path().apply {
            points.forEachIndexed { index, (x, y) -> if (index == 0) moveTo(w * x, w * y) else lineTo(w * x, w * y) }
            close()
        },
        Color.White.copy(alpha = alpha),
    )
    facet(0.75f, 0.5f to 0.15f, 0.5f to 0.42f, 0.29f to 0.51f)
    facet(1f, 0.5f to 0.15f, 0.71f to 0.51f, 0.5f to 0.42f)
    facet(0.6f, 0.5f to 0.42f, 0.5f to 0.635f, 0.29f to 0.51f)
    facet(0.8f, 0.5f to 0.42f, 0.71f to 0.51f, 0.5f to 0.635f)
    facet(0.75f, 0.29f to 0.56f, 0.5f to 0.685f, 0.5f to 0.86f)
    facet(1f, 0.71f to 0.56f, 0.5f to 0.86f, 0.5f to 0.685f)
}

private fun DrawScope.usdc() {
    val w = size.width
    drawCircle(Color(0xFF2775CA))
    val ink = Color.White
    val ring = Stroke(w * 0.055f, cap = StrokeCap.Round)
    drawArc(ink, 115f, 130f, false, Offset(w * 0.17f, w * 0.17f), Size(w * 0.66f, w * 0.66f), style = ring)
    drawArc(ink, -65f, 130f, false, Offset(w * 0.17f, w * 0.17f), Size(w * 0.66f, w * 0.66f), style = ring)
    val line = w * 0.07f
    val s = Stroke(line, cap = StrokeCap.Round)
    drawArc(ink, -20f, -230f, false, Offset(w * 0.39f, w * 0.33f), Size(w * 0.22f, w * 0.17f), style = s)
    drawArc(ink, 160f, -230f, false, Offset(w * 0.39f, w * 0.5f), Size(w * 0.22f, w * 0.17f), style = s)
    drawLine(ink, Offset(w * 0.5f, w * 0.27f), Offset(w * 0.5f, w * 0.73f), line, StrokeCap.Round)
}

private val Dollar = PathParser().parsePathString("M65 36c-2-6-8-9-15-9-9 0-15 4-15 11 0 16 31 8 31 24 0 7-7 11-16 11-8 0-14-3-16-10M50 18v64").toPath()

private fun DrawScope.cash() {
    drawCircle(Tone.Accent)
    scale(size.width / 100, size.width / 100, Offset.Zero) { drawPath(Dollar, Tone.OnAccent, style = Stroke(7f, cap = StrokeCap.Round)) }
}

private fun DrawScope.usdt() {
    val w = size.width
    drawCircle(Color(0xFF26A17B))
    val ink = Color.White
    drawLine(ink, Offset(w * 0.27f, w * 0.29f), Offset(w * 0.73f, w * 0.29f), w * 0.12f, StrokeCap.Butt)
    drawLine(ink, Offset(w * 0.5f, w * 0.29f), Offset(w * 0.5f, w * 0.76f), w * 0.13f, StrokeCap.Butt)
    drawOval(ink, Offset(w * 0.2f, w * 0.43f), Size(w * 0.6f, w * 0.14f), style = Stroke(w * 0.05f))
}
