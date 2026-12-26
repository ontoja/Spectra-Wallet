package pl.adixlink.spectra.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private val Deep = Color(0xFF1D3B50)
private val Pale = Color(0xFFEAF7FF)
private val Rime = Color(0xFFD9F1FF)

private fun chill(cold: Float): ColorMatrix {
    val weights = floatArrayOf(0.213f, 0.715f, 0.072f)
    val low = floatArrayOf(Deep.red, Deep.green, Deep.blue)
    val high = floatArrayOf(Pale.red, Pale.green, Pale.blue)
    return ColorMatrix().apply {
        for (row in 0..2) {
            for (column in 0..2) this[row, column] = (if (row == column) 1 - cold else 0f) + cold * (high[row] - low[row]) * weights[column]
            this[row, 4] = cold * low[row] * 255
        }
    }
}

@Composable
fun Modifier.frost(enabled: Boolean, corner: Dp, faded: Float = 0.4f, stirs: Boolean = true): Modifier {
    if (!Festive.on) return graphicsLayer { alpha = if (enabled) 1f else faded }
    val cold by animateFloatAsState(if (enabled) 0f else 1f, tween(if (enabled) 260 else 420, easing = Glide), label = "frost")
    val shiver = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    return graphicsLayer { translationX = sin(shiver.value * 26f) * shiver.value * 5.dp.toPx() }
        .then(
            if (enabled || !stirs) Modifier else Modifier.pointerInput(Unit) {
                detectTapGestures {
                    haptics.performHapticFeedback(HapticFeedbackType.Reject)
                    scope.launch {
                        shiver.snapTo(1f)
                        shiver.animateTo(0f, tween(380, easing = LinearEasing))
                    }
                }
            },
        )
        .drawWithCache {
            val layer = obtainGraphicsLayer()
            val unit = 1.dp.toPx()
            val round = min(corner.toPx(), size.height / 2)
            val random = Random((size.width * 7 + size.height).toInt())
            val body = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(round))) }
            val ferns = Path()
            fun fern(x: Float, y: Float, way: Float, length: Float) {
                val tip = Offset(x + cos(way) * length, y + sin(way) * length)
                ferns.moveTo(x, y)
                ferns.lineTo(tip.x, tip.y)
                repeat(3) { i ->
                    val at = 0.32f + 0.22f * i
                    val twig = length * (0.38f - 0.09f * i)
                    listOf(-0.95f, 0.95f).forEach { side ->
                        ferns.moveTo(x + cos(way) * length * at, y + sin(way) * length * at)
                        ferns.lineTo(x + cos(way) * length * at + cos(way + side) * twig, y + sin(way) * length * at + sin(way + side) * twig)
                    }
                }
            }
            val large = size.height >= 38 * unit
            val reach = min(size.width * 0.24f, 62 * unit)
            if (large) repeat(5) { i ->
                val low = i % 2 == 0
                val y = if (low) size.height else 0f
                val turn = (0.35f + 0.5f * random.nextFloat()) * if (low) -1 else 1
                val length = (15 + 17 * random.nextFloat()) * unit
                val spot = reach * (i + random.nextFloat() * 0.6f) / 5
                fern(spot, y, turn, length)
                fern(size.width - spot, y, PI.toFloat() - turn, length)
            }
            val streaks = Path().apply {
                listOf(0.60f to 0.07f, 0.70f to 0.025f).forEach { (from, wide) ->
                    val slant = size.height * 0.5f
                    moveTo(size.width * from + slant, 0f)
                    lineTo(size.width * (from + wide) + slant, 0f)
                    lineTo(size.width * (from + wide) - slant, size.height)
                    lineTo(size.width * from - slant, size.height)
                    close()
                }
            }
            val icicles = Path().apply {
                val from = round * 0.8f
                val count = ((size.width - 2 * from) / (17 * unit)).toInt()
                if (large) repeat(count) { i ->
                    if (random.nextFloat() < 0.35f) return@repeat
                    val x = from + (i + 0.2f + 0.6f * random.nextFloat()) * 17 * unit
                    val half = (1.8f + 1.4f * random.nextFloat()) * unit
                    val long = (4 + 7 * random.nextFloat()) * unit
                    moveTo(x - half, size.height - 1.2f * unit)
                    quadraticTo(x - half * 0.3f, size.height + long * 0.4f, x, size.height + long)
                    quadraticTo(x + half * 0.3f, size.height + long * 0.4f, x + half, size.height - 1.2f * unit)
                    close()
                }
            }
            onDrawWithContent {
                val now = cold
                if (now <= 0f) return@onDrawWithContent drawContent()
                layer.record { this@onDrawWithContent.drawContent() }
                layer.colorFilter = ColorFilter.colorMatrix(chill(now))
                drawLayer(layer)
                drawPath(icicles, Rime, now * 0.9f)
                clipPath(body) {
                    drawPath(streaks, Pale, now * 0.13f)
                    drawPath(ferns, Pale, now * 0.5f, Stroke(1.1f * unit, cap = StrokeCap.Round))
                }
                val rim = 1.3f * unit
                drawRoundRect(Rime, Offset(rim / 2, rim / 2), Size(size.width - rim, size.height - rim), CornerRadius(round), Stroke(rim), now * 0.6f)
            }
        }
}
