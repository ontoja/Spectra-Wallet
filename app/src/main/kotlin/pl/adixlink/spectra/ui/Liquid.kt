package pl.adixlink.spectra.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.toSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

private const val COLUMNS = 40
private const val TURN = 2 * PI.toFloat()

private class Drip(val at: Float, val width: Float, val reach: Float, val phase: Float) {
    var length = 0f
    var speed = 0f
}

class Liquid(private val density: Float) {
    private val heights = FloatArray(COLUMNS + 1) { -REST * density }
    private val speeds = FloatArray(COLUMNS + 1)
    private val drips = listOf(
        Drip(0.08f, 14f, 84f, 0.4f),
        Drip(0.29f, 19f, 150f, 2.1f),
        Drip(0.48f, 12f, 66f, 4.4f),
        Drip(0.68f, 22f, 184f, 1.2f),
        Drip(0.89f, 15f, 108f, 3.3f),
    )
    private val body = Path()
    private var time = 0f
    private var frame by mutableLongStateOf(0)
    var size by mutableStateOf(Size.Zero)
    var covers by mutableStateOf(false)
        private set

    val resting: Boolean get() = heights.all { it < -REST * density * 0.6f } && drips.all { it.length < density }

    fun step(seconds: Float, poured: Float) {
        if (size.height == 0f) return
        repeat(3) { advance(seconds / 3, poured) }
        covers = heights.min() >= size.height
        shape()
        frame++
    }

    private fun advance(dt: Float, poured: Float) {
        time += dt
        val open = sqrt(sin(poured.coerceIn(0f, 1f) * PI.toFloat()).coerceAtLeast(0f))
        val level = -REST * density + (size.height + (REST + SPARE) * density) * poured
        val before = heights.copyOf()
        for (i in 0..COLUMNS) {
            val x = i / COLUMNS.toFloat()
            val wave = 13 * sin(TURN * x * 1.15f + time * 2.1f) + 7 * sin(TURN * x * 2.6f - time * 3.1f + 1)
            val pull = PULL * (1 + 0.22f * sin(TURN * x * 1.7f + 0.8f))
            val left = before[(i - 1).coerceAtLeast(0)]
            val right = before[(i + 1).coerceAtMost(COLUMNS)]
            speeds[i] += ((level + wave * open * density - before[i]) * pull + (left + right - 2 * before[i]) * TENSION - speeds[i] * DRAG) * dt
            heights[i] = before[i] + speeds[i] * dt
        }
        for (drip in drips) {
            val falling = speeds[(drip.at * COLUMNS).toInt()].coerceIn(-1400 * density, 1400 * density)
            val aim = (drip.reach * density * open * (0.8f + 0.2f * sin(time * 1.3f + drip.phase)) + falling * 0.05f * open).coerceAtLeast(0f)
            drip.speed += ((aim - drip.length) * 46 - drip.speed * 9) * dt
            drip.length = (drip.length + drip.speed * dt).coerceAtLeast(0f)
        }
    }

    private fun level(x: Float): Float {
        val spot = (x / size.width * COLUMNS).coerceIn(0f, COLUMNS.toFloat())
        val i = spot.toInt().coerceAtMost(COLUMNS - 1)
        return heights[i] + (heights[i + 1] - heights[i]) * (spot - i)
    }

    private fun edge(x: Float): Float {
        var y = level(x)
        for (drip in drips) {
            val width = drip.width * density
            val away = abs(x - drip.at * size.width) / width
            val tip = (width * 0.95f).coerceAtMost(drip.length * 0.6f)
            y += drip.length * 0.3f * exp(-away * away * 0.16f)
            y += (drip.length * 0.7f - tip).coerceAtLeast(0f) * exp(-(away * 0.9f).pow(4))
            if (away < 1) y += tip * sqrt(1 - away * away)
        }
        return y
    }

    private fun shape() {
        body.rewind()
        body.moveTo(0f, -1f)
        val gap = 1.5f * density
        var x = 0f
        var y = edge(0f)
        body.lineTo(0f, y)
        while (x < size.width) {
            val nextX = (x + gap).coerceAtMost(size.width)
            val nextY = edge(nextX)
            body.quadraticTo(x, y, (x + nextX) / 2, (y + nextY) / 2)
            x = nextX
            y = nextY
        }
        body.lineTo(size.width, y)
        body.lineTo(size.width, -1f)
        body.close()
    }

    fun DrawScope.pour(color: Color, blend: BlendMode = BlendMode.SrcOver) {
        if (frame == 0L) return
        drawPath(body, color, blendMode = blend)
    }

    private companion object {
        const val REST = 40f
        const val SPARE = 70f
        const val PULL = 120f
        const val TENSION = 420f
        const val DRAG = 11f
    }
}

@Composable
fun rememberLiquid(key: Any, poured: () -> Float): Liquid {
    val density = LocalDensity.current.density
    val liquid = remember(key, density) { Liquid(density) }
    LaunchedEffect(liquid) {
        snapshotFlow { poured() > 0f }.distinctUntilChanged().collectLatest { wet ->
            var last = 0L
            while (wet || !liquid.resting) withInfiniteAnimationFrameNanos { now ->
                if (last != 0L) liquid.step(((now - last) / 1e9f).coerceAtMost(0.034f), poured())
                last = now
            }
        }
    }
    return liquid
}

fun Modifier.liquid(liquid: Liquid, color: Color): Modifier = onSizeChanged { liquid.size = it.toSize() }.drawBehind { with(liquid) { pour(color) } }

@Composable
fun Modifier.soaked(liquid: Liquid, color: Color): Modifier {
    var place by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { place = it.positionInRoot() }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            translate(-place.x, -place.y) { with(liquid) { pour(color, BlendMode.SrcAtop) } }
        }
}
