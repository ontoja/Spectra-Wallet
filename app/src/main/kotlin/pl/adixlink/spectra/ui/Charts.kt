package pl.adixlink.spectra.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.withTimeoutOrNull
import pl.adixlink.spectra.core.Candles
import pl.adixlink.spectra.core.Chart
import kotlin.math.abs

val CHART_EDGE = 14.dp

private val Dash = floatArrayOf(5f, 5f)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.level(y: Float) =
    drawLine(Tone.Track, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(Dash[0].dp.toPx(), Dash[1].dp.toPx())))

@Composable
fun LineChart(chart: Chart?, picked: Int?, modifier: Modifier = Modifier) {
    val reveal = remember(chart?.range, chart == null) { Animatable(0f) }
    LaunchedEffect(reveal) { reveal.animateTo(1f, tween(800, easing = Glide)) }
    val focus by animateFloatAsState(if (picked != null) 1f else 0f, spring(stiffness = Spring.StiffnessMediumLow), label = "focus")
    Canvas(modifier.fillMaxWidth()) {
        val line = 2.5.dp.toPx()
        if (chart == null) {
            drawLine(Tone.Track, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), line, StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 8.dp.toPx())))
            return@Canvas
        }
        val bars = chart.bars
        val edge = CHART_EDGE.toPx()
        val span = chart.high - chart.low
        val step = size.width / (bars.size - 1)
        fun y(price: Double) = if (span > 0) edge + ((chart.high - price) / span).toFloat() * (size.height - 2 * edge) else size.height / 2
        val path = Path().apply {
            bars.forEachIndexed { i, bar -> if (i == 0) moveTo(0f, y(bar.close)) else lineTo(i * step, y(bar.close)) }
        }
        val color = if (bars.last().close >= chart.start) Tone.Up else Tone.Down
        val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val at = picked?.coerceIn(0, bars.lastIndex)
        level(y(bars.last().close))
        clipRect(right = size.width * reveal.value + line) {
            if (at == null) drawPath(path, color, style = stroke)
            else {
                val x = at * step
                clipRect(right = x) { drawPath(path, color, style = stroke) }
                clipRect(left = x) { drawPath(path, color.copy(alpha = lerp(1f, 0.28f, focus)), style = stroke) }
            }
        }
        if (at != null) {
            val x = at * step
            val point = Offset(x, y(bars[at].close))
            drawLine(Tone.Track, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            drawCircle(Tone.Ground, 8.dp.toPx(), point)
            drawCircle(color, 5.dp.toPx(), point)
        } else if (reveal.value >= 1f) {
            val end = Offset(size.width, y(bars.last().close))
            beacon(end, color)
        }
    }
}

@Composable
fun CandleSticks(candles: Candles, picked: Int?, modifier: Modifier = Modifier) {
    val rise = remember(candles.range) { Animatable(0f) }
    LaunchedEffect(rise) { rise.animateTo(1f, tween(700, easing = LinearEasing)) }
    val strength by animateFloatAsState(if (picked != null) 1f else 0f, spring(stiffness = Spring.StiffnessMediumLow), label = "focus")
    Canvas(modifier.fillMaxWidth()) {
        val step = size.width / candles.slots
        val body = minOf(step * 0.66f, 10.dp.toPx())
        val wick = 1.5.dp.toPx()
        val edge = CHART_EDGE.toPx()
        val span = candles.high - candles.low
        val shift = candles.slots - candles.list.size
        fun y(price: Double) = if (span > 0) edge + ((candles.high - price) / span).toFloat() * (size.height - 2 * edge) else size.height / 2
        candles.list.lastOrNull()?.let { level(y(it.close)) }
        candles.list.forEachIndexed { i, candle ->
            val grown = FastOutSlowInEasing.transform((rise.value * 1.6f - (i + shift) / candles.slots.toFloat() * 0.6f).coerceIn(0f, 1f))
            val x = (i + shift + 0.5f) * step
            val middle = y((candle.open + candle.close) / 2)
            fun grow(price: Double) = lerp(middle, y(price), grown)
            val focus = if (i == picked) strength else 0f
            val wide = body + focus * minOf(step * 0.34f, 4.dp.toPx())
            val color = (if (candle.close < candle.open) Tone.Down else Tone.Up).copy(alpha = grown * lerp(1f, 0.38f, strength - focus))
            if (focus > 0) drawRect(Tone.Track.copy(alpha = focus), Offset(x - 0.5.dp.toPx(), 0f), Size(1.dp.toPx(), size.height))
            val high = grow(candle.high)
            drawRoundRect(color, Offset(x - wick / 2, high), Size(wick, maxOf(grow(candle.low) - high, wick)), CornerRadius(wick / 2))
            val top = grow(maxOf(candle.open, candle.close))
            val height = maxOf(grow(minOf(candle.open, candle.close)) - top, 2.dp.toPx())
            drawRoundRect(color, Offset(x - wide / 2, top), Size(wide, height), CornerRadius(minOf(2.dp.toPx(), wide / 2)))
        }
    }
}

@Composable
fun Modifier.scrub(enabled: Boolean = true, onMove: (Float?) -> Unit): Modifier {
    val move by rememberUpdatedState(onMove)
    if (!enabled) return this
    return systemGestureExclusion().pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val slop = viewConfiguration.touchSlop
            var x = down.position.x
            val mine = withTimeoutOrNull(120) {
                var answer: Boolean? = null
                while (answer == null) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    if (change == null || change.changedToUp() || change.isConsumed) {
                        answer = false
                        continue
                    }
                    val way = change.position - down.position
                    x = change.position.x
                    if (abs(way.x) > slop && abs(way.x) > abs(way.y)) {
                        change.consume()
                        answer = true
                    } else if (abs(way.y) > slop) answer = false
                }
                answer
            } ?: true
            if (!mine) return@awaitEachGesture
            try {
                move((x / size.width).coerceIn(0f, 1f))
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                    move((change.position.x / size.width).coerceIn(0f, 1f))
                }
            } finally {
                move(null)
            }
        }
    }
}
