package pl.adixlink.spectra.ui

import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import pl.adixlink.spectra.Screen
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

object Festive {
    var on by mutableStateOf(false)
}

private const val LASTS = 7f
private const val TURN = 2 * PI.toFloat()
private val Snow = Color(0xFFF6F9FF)
private val Shade = Color(0xFFBFCDE3)
private val Wire = Color(0xFF4A4A4A)
private val Bulbs = listOf(Color(0xFFFFC95C), Color(0xFFFF6B5E), Color(0xFF6FD98B), Color(0xFF7FB6FF))
private val Snowy = TABS + Screen.Unlock + Screen.Security

@Composable
private fun rememberClock(running: Boolean): FloatState {
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running || !lively()) return@LaunchedEffect
        var last = 0L
        while (true) withInfiniteAnimationFrameNanos { now ->
            if (last != 0L) clock.floatValue += ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
        }
    }
    return clock
}

private class Flake(random: Random) {
    val x = random.nextFloat()
    val y = random.nextFloat()
    val near = random.nextFloat().let { it * it }
    val phase = random.nextFloat() * TURN
    val pace = 0.5f + random.nextFloat() * 0.7f
}

@Composable
fun Snowfall(screen: Screen) {
    val falling = Festive.on && screen in Snowy
    val shown by animateFloatAsState(if (falling) 1f else 0f, tween(600), label = "snow")
    if (!falling && shown == 0f) return
    val clock = rememberClock(falling)
    val flakes = remember { Random(24).let { random -> List(64) { Flake(random) } } }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
        val time = clock.floatValue
        val room = size.height + 20.dp.toPx()
        flakes.forEach { flake ->
            val fallen = flake.y * room + time * (16 + 34 * flake.near).dp.toPx()
            val sway = sin(time * flake.pace + flake.phase) * (5 + 9 * flake.near).dp.toPx()
            drawCircle(Snow, (1f + 2.2f * flake.near).dp.toPx(), Offset(flake.x * size.width + sway, fallen % room - 10.dp.toPx()), 0.28f + 0.5f * flake.near)
        }
    }
}

fun Modifier.snowcap(corner: Dp, seed: Int = 0): Modifier = drawWithCache {
    if (!Festive.on) return@drawWithCache onDrawWithContent { drawContent() }
    val random = Random(seed)
    val unit = 1.dp.toPx()
    val round = min(corner.toPx(), size.height / 2)
    val from = round * 0.32f
    val to = size.width - from
    val waves = List(3) { i -> Triple((0.045f + 0.035f * i) * (0.8f + 0.4f * random.nextFloat()), random.nextFloat() * TURN, 1f / (1 + i)) }
    val drifts = List(maxOf(2, (size.width / unit / 90).toInt())) { Triple(from + (to - from) * random.nextFloat(), (9 + 12 * random.nextFloat()) * unit, (2.5f + 3.5f * random.nextFloat()) * unit) }
    fun edge(x: Float): Float {
        val inside = min(x, size.width - x)
        return if (inside >= round) 0f else round - sqrt((round * round - (round - inside) * (round - inside)).coerceAtLeast(0f))
    }
    fun taper(x: Float) = sqrt((min(x - from, to - x) / (22 * unit)).coerceIn(0f, 1f))
    fun noise(x: Float) = waves.sumOf { (pace, phase, weight) -> (weight * sin(x / unit * pace + phase)).toDouble() }.toFloat() / 1.83f
    fun heap(x: Float) = edge(x) - taper(x) * (3.6f + 1.1f * noise(x * 0.6f)) * unit
    fun hem(x: Float) = edge(x) + taper(x) * ((3.2f + 2f * noise(x)) * unit + drifts.sumOf { (at, wide, deep) -> ((x - at) / wide).let { deep * exp(-it * it) }.toDouble() }.toFloat())
    val cap = Path().apply {
        moveTo(from, edge(from))
        var x = from
        while (x < to) {
            x = min(x + 2 * unit, to)
            lineTo(x, heap(x))
        }
        while (x > from) {
            x = maxOf(x - 2 * unit, from)
            lineTo(x, hem(x))
        }
        close()
    }
    onDrawWithContent {
        drawContent()
        translate(top = 1.4f * unit) { drawPath(cap, Shade) }
        drawPath(cap, Snow)
    }
}

@Composable
fun Garland() {
    if (!Festive.on) return
    val clock = rememberClock(true)
    Canvas(Modifier.bleed(20.dp).fillMaxWidth().height(30.dp)) {
        val time = clock.floatValue
        val spans = maxOf(3, (size.width / 104.dp.toPx()).toInt())
        val wide = size.width / spans
        val top = 3.dp.toPx()
        val sag = 11.dp.toPx()
        fun drop(part: Float) = top + sag * 4 * part * (1 - part)
        val wire = Path().apply {
            moveTo(0f, top)
            repeat(spans) { i -> quadraticTo((i + 0.5f) * wide, top + sag * 2, (i + 1f) * wide, top) }
        }
        drawPath(wire, Wire, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
        repeat(spans) { i ->
            repeat(4) { j ->
                val part = (j + 0.5f) / 4
                val number = i * 4 + j
                val color = Bulbs[number % Bulbs.size]
                val light = 0.62f + 0.38f * sin(time * 1.7f + number * 1.9f)
                val at = Offset((i + part) * wide, drop(part) + 5.dp.toPx())
                drawLine(Wire, Offset(at.x, drop(part)), at, 3.dp.toPx())
                drawCircle(color, 8.dp.toPx(), at, 0.2f * light)
                drawCircle(color, 3.6.dp.toPx(), at, 0.45f + 0.55f * light)
            }
        }
    }
}

private class Shard(random: Random) {
    val angle = random.nextFloat() * TURN
    val reach = 90 + 210 * random.nextFloat()
    val size = 5 + 9 * random.nextFloat()
    val spin = (random.nextFloat() - 0.5f) * 2.4f
    val fall = 26 + 46 * random.nextFloat()
    val phase = random.nextFloat() * TURN
}

private fun DrawScope.crystal(at: Offset, radius: Float, turn: Float, color: Color, alpha: Float) = repeat(6) { i ->
    val angle = turn + i * TURN / 6
    fun point(length: Float, way: Float = angle, from: Offset = at) = Offset(from.x + cos(way) * length, from.y + sin(way) * length)
    val line = radius * 0.16f
    drawLine(color, at, point(radius), line, StrokeCap.Round, alpha = alpha)
    val fork = point(radius * 0.58f)
    drawLine(color, fork, point(radius * 0.34f, angle + 0.9f, fork), line, StrokeCap.Round, alpha = alpha)
    drawLine(color, fork, point(radius * 0.34f, angle - 0.9f, fork), line, StrokeCap.Round, alpha = alpha)
}

@Composable
fun Flurry(from: Offset?, playing: Boolean) {
    if (!Festive.on || from == null || !playing || !lively()) return
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) { clock.animateTo(LASTS, tween((LASTS * 1000).toInt(), easing = LinearEasing)) }
    val shards = remember { Random(12).let { random -> List(46) { Shard(random) } } }
    Canvas(Modifier.fillMaxSize()) {
        val time = clock.value
        val out = 1 - exp(-2.6f * time)
        val room = size.height + 40.dp.toPx()
        shards.forEach { shard ->
            val drift = shard.fall.dp.toPx() * maxOf(0f, time - 0.5f)
            val x = from.x + cos(shard.angle) * shard.reach.dp.toPx() * out + sin(time * 0.9f + shard.phase) * 10.dp.toPx() * out
            val y = from.y + sin(shard.angle) * shard.reach.dp.toPx() * out + drift
            crystal(Offset(x, (y + 20.dp.toPx()).mod(room) - 20.dp.toPx()), shard.size.dp.toPx(), shard.spin * time + shard.phase, Snow, minOf(time * 5, (LASTS - time) / 2, 0.9f).coerceAtLeast(0f))
        }
    }
}

private val Red = Color(0xFFE5484D)
private val Gold = Color(0xFFF5C25B)

fun Modifier.santa(): Modifier = drawWithContent {
    drawContent()
    if (!Festive.on) return@drawWithContent
    val unit = size.width / 44f
    rotate(-16f, Offset(14 * unit, 6 * unit)) {
        val hat = Path().apply {
            moveTo(0f, 7 * unit)
            cubicTo(3 * unit, -5 * unit, 13 * unit, -13 * unit, 25 * unit, -9 * unit)
            cubicTo(33 * unit, -7 * unit, 35 * unit, -1 * unit, 34 * unit, 4 * unit)
            cubicTo(31 * unit, -1 * unit, 28 * unit, -2 * unit, 25 * unit, -1 * unit)
            cubicTo(28 * unit, 2 * unit, 29 * unit, 4 * unit, 29 * unit, 7 * unit)
            close()
        }
        drawPath(hat, Red)
        drawRoundRect(Shade, Offset(-2.5f * unit, 5.2f * unit), Size(34 * unit, 7.4f * unit), CornerRadius(3.7f * unit))
        drawRoundRect(Snow, Offset(-2.5f * unit, 4.2f * unit), Size(34 * unit, 7.4f * unit), CornerRadius(3.7f * unit))
        drawCircle(Shade, 4.2f * unit, Offset(34.4f * unit, 6 * unit))
        drawCircle(Snow, 4.2f * unit, Offset(34 * unit, 5.2f * unit))
    }
}

fun Modifier.bauble(): Modifier = drawWithContent {
    drawContent()
    if (!Festive.on) return@drawWithContent
    val unit = size.width / 46f
    val middle = size.width / 2
    drawCircle(Gold, 2.6f * unit, Offset(middle, -4.6f * unit), style = Stroke(1.5f * unit))
    drawRoundRect(Gold, Offset(middle - 5.5f * unit, -2.6f * unit), Size(11 * unit, 5.4f * unit), CornerRadius(1.6f * unit))
    drawArc(Snow, 200f, 46f, false, Offset(5 * unit, 5 * unit), Size(36 * unit, 36 * unit), 0.55f, Stroke(2.6f * unit, cap = StrokeCap.Round))
}

fun DrawScope.beacon(at: Offset, color: Color) {
    if (!Festive.on) {
        drawCircle(color.copy(alpha = 0.25f), 8.dp.toPx(), at)
        drawCircle(color, 4.dp.toPx(), at)
        return
    }
    drawCircle(Gold, 13.dp.toPx(), at, 0.22f)
    val star = Path().apply {
        repeat(10) { i ->
            val far = (if (i % 2 == 0) 8.5f else 3.8f).dp.toPx()
            val angle = -TURN / 4 + i * TURN / 10
            val point = Offset(at.x + cos(angle) * far, at.y + sin(angle) * far)
            if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
        }
        close()
    }
    drawPath(star, Gold)
}

fun DrawScope.candy(from: Float, to: Float, alpha: Float) {
    if (!Festive.on || to <= from) return
    val step = 13.dp.toPx()
    clipRect(from, 0f, to, size.height) {
        var x = -size.height
        var red = true
        while (x < size.width + size.height) {
            val stripe = Path().apply {
                moveTo(x, size.height)
                lineTo(x + size.height, 0f)
                lineTo(x + size.height + step, 0f)
                lineTo(x + step, size.height)
                close()
            }
            drawPath(stripe, if (red) Red else Snow, alpha)
            red = !red
            x += step
        }
    }
}

@Composable
fun Drift(screen: Screen) {
    val lying = Festive.on && screen in Snowy
    val shown by animateFloatAsState(if (lying) 1f else 0f, tween(600), label = "drift")
    if (!lying && shown == 0f) return
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
        val unit = 1.dp.toPx()
        fun hill(tall: Float, wave: Float, phase: Float) = Path().apply {
            moveTo(0f, size.height)
            var x = 0f
            while (x <= size.width + 4 * unit) {
                lineTo(x, size.height - (tall + wave * sin(x / size.width * TURN * 1.3f + phase)) * unit)
                x += 4 * unit
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(hill(62f, 10f, 0.6f), Color(0xFF16202C))
        listOf(0.05f to 30f, 0.13f to 42f, 0.45f to 26f, 0.83f to 44f, 0.93f to 32f).forEach { (place, tall) ->
            val ground = size.height - 56 * unit
            repeat(3) { i ->
                val wide = tall * (0.62f - 0.14f * i) * unit
                val low = ground - tall * 0.27f * i * unit
                val high = low - tall * 0.46f * unit
                val tier = Path().apply {
                    moveTo(place * size.width - wide / 2, low)
                    lineTo(place * size.width, high)
                    lineTo(place * size.width + wide / 2, low)
                    close()
                }
                drawPath(tier, Color(0xFF1C3A30))
                val cap = Path().apply {
                    moveTo(place * size.width - wide * 0.2f, high + (low - high) * 0.4f)
                    lineTo(place * size.width, high)
                    lineTo(place * size.width + wide * 0.2f, high + (low - high) * 0.4f)
                    quadraticTo(place * size.width, high + (low - high) * 0.62f, place * size.width - wide * 0.2f, high + (low - high) * 0.4f)
                    close()
                }
                drawPath(cap, Shade, 0.75f)
            }
        }
        drawPath(hill(40f, 8f, 2.7f), Color(0xFF243242))
    }
}
