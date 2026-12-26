package pl.adixlink.spectra.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import pl.adixlink.spectra.Screen

object Glassy {
    var on by mutableStateOf(true)
}

private val Dim = listOf(Screen.Scan, Screen.Browser, Screen.Pay, Screen.PayResult)

private fun DrawScope.glow(strength: Float, color: Color = Tone.Light) {
    if (strength == 0f) return
    val center = Offset(size.width / 2, (-20).dp.toPx())
    val reach = size.width * 0.92f
    val brush = Brush.radialGradient(
        0f to color.copy(alpha = 0.43f * strength),
        0.52f to color.copy(alpha = 0.145f * strength),
        1f to color.copy(alpha = 0f),
        center = center,
        radius = reach,
    )
    scale(1f, 0.92f, center) { drawCircle(brush, reach, center) }
}

@Composable
fun Glow(screen: Screen, alarm: Boolean = false) {
    if (!Glassy.on) return
    val strength by animateFloatAsState(if (screen.starry || screen in Dim) 0f else 1f, tween(420), label = "glow")
    val color by animateColorAsState(if (alarm) Tone.Down else Tone.Light, tween(420), label = "hue")
    Canvas(Modifier.fillMaxSize()) { glow(strength, color) }
}

fun Modifier.ground(): Modifier = drawBehind {
    drawRect(Tone.Ground)
    if (Glassy.on) glow(1f)
}

fun Modifier.panel(shape: Shape, back: Color = Tone.Surface): Modifier = clip(shape).background(back)

fun Modifier.blurred(amount: () -> Float): Modifier = graphicsLayer {
    val radius = 9.dp.toPx() * amount()
    renderEffect = if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Clamp) else null
}

fun spread(top: Int = 12): PaddingValues = if (Glassy.on) PaddingValues(top = top.dp) else PaddingValues()

fun Modifier.sheet(list: LazyListState): Modifier =
    if (!Glassy.on) this
    else graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val fade = 28.dp.toPx()
        if (list.canScrollBackward) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, fade), Offset.Zero, Size(size.width, fade), blendMode = BlendMode.DstIn)
        if (list.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - fade, size.height), Offset(0f, size.height - fade), Size(size.width, fade), blendMode = BlendMode.DstIn)
    }
