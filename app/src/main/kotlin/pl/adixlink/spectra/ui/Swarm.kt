package pl.adixlink.spectra.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import pl.adixlink.spectra.core.QrPoint
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val MOST = 560
private const val BAND = 36
private const val TICK_WIDTH = 0.105f
private const val GOLDEN = 2.3999632f
private val Tick = listOf(Offset(-0.4f, 0.03f), Offset(-0.11f, 0.32f), Offset(0.44f, -0.29f))

private class Dot(val from: Offset, val to: Offset, val far: Float, val tick: Float?)

class Swarm(squares: List<QrPoint>, private val across: Int) {
    private val dots = pair(squares)

    private fun pair(squares: List<QrPoint>): List<Dot> {
        val count = minOf(squares.size, MOST)
        val starts = List(count) { squares[it * squares.size / count] }.map { Offset(it.x * 2 - 1, it.y * 2 - 1) }.sortedBy { it.getDistanceSquared() }
        val ends = List(count) {
            val reach = sqrt((it + 0.5f) / count)
            Offset(cos(it * GOLDEN) * reach, sin(it * GOLDEN) * reach)
        }
        return starts.chunked(BAND).zip(ends.chunked(BAND)) { from, to ->
            from.sortedBy { it.angle() }.zip(to.sortedBy { it.angle() }) { a, b -> Dot(a, b, b.getDistance(), b.alongTick()) }
        }.flatten()
    }

    fun draw(scope: DrawScope, corners: List<Offset>, center: Offset, reach: Float, bloom: Float, leave: Float) = with(scope) {
        val square = (corners[1] - corners[0]).getDistance() / across
        val tone = Tone.Accent
        dots.forEach { dot ->
            val born = span(bloom, dot.far * 0.12f, 0.16f)
            if (born <= 0f) return@forEach
            val flight = Glide.transform(span(bloom, 0.2f + (1 - dot.far) * 0.14f, 0.42f))
            val lit = if (dot.tick == null) 0f else span(bloom, 0.7f + dot.tick * 0.16f, 0.1f)
            val out = leave * leave
            val start = lerp(lerp(corners[0], corners[1], (dot.from.x + 1) / 2), lerp(corners[3], corners[2], (dot.from.x + 1) / 2), (dot.from.y + 1) / 2)
            val end = center + dot.to * (reach * (1 + out * (0.5f + dot.far)))
            val arc = sin(flight * PI.toFloat())
            val spot = center + (lerp(start, end, flight) - center).turned(arc * 0.9f + (1 - flight) * flight * dot.far) * (1 + arc * 0.22f)
            val small = 1.7.dp.toPx() + dot.far * 0.5.dp.toPx()
            val swell = sin(lit * PI.toFloat()) * 1.6.dp.toPx()
            val size = square * 0.46f * born * (1 - flight) + (small + lit * 1.9.dp.toPx() + swell) * flight
            val dim = 1 - flight * (1 - lit) * 0.5f
            drawCircle(lerp(tone, Tone.Ink, maxOf(lit, (1 - born) * 0.8f)), size * (1 - out * 0.6f), spot, dim * (1 - leave))
        }
    }
}

private fun span(at: Float, start: Float, length: Float) = ((at - start) / length).coerceIn(0f, 1f)

private fun Offset.angle() = atan2(y, x)

private fun Offset.turned(by: Float) = Offset(x * cos(by) - y * sin(by), x * sin(by) + y * cos(by))

private fun Offset.alongTick(): Float? {
    val whole = Tick.zipWithNext { a, b -> (b - a).getDistance() }
    var passed = 0f
    Tick.zipWithNext().forEachIndexed { i, (a, b) ->
        val line = b - a
        val part = (((this - a).x * line.x + (this - a).y * line.y) / line.getDistanceSquared()).coerceIn(0f, 1f)
        if ((this - (a + line * part)).getDistance() < TICK_WIDTH) return (passed + part * whole[i]) / whole.sum()
        passed += whole[i]
    }
    return null
}
