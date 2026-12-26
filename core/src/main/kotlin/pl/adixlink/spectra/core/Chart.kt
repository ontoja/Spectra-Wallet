package pl.adixlink.spectra.core

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

enum class Range(val label: String, val millis: Long, val step: Long, val candle: Long, val unit: String, val units: Int, val now: String) {
    Hour("1H", HOUR, MINUTE, MINUTE, "minute", 60, "past hour"),
    Day("1D", DAY, 5 * MINUTE, HOUR, "hour", 24, "today"),
    Week("1W", 7 * DAY, HOUR, 4 * HOUR, "day", 7, "this week"),
    Month("1M", 30 * DAY, 4 * HOUR, 12 * HOUR, "day", 30, "this month"),
    Year("1Y", 365 * DAY, DAY, 7 * DAY, "month", 12, "this year");

    val days: Long get() = maxOf(1, millis / DAY)

    fun ago(part: Double): String {
        val count = Math.round(units * part)
        return if (count < 1) "under 1 $unit ago" else "$count $unit${if (count > 1) "s" else ""} ago"
    }
}

class PricePoint(val time: Long, val price: Double)

class ChartPart(val units: Double, val price: Double, val points: List<PricePoint>)

class Bar(val low: Double, val high: Double, val close: Double)

class Reading(val time: Long, val price: Double, start: Double, val age: String) {
    val change: Double = price - start
    val percent: Double = if (start == 0.0) 0.0 else change / start * 100
}

class Chart(val range: Range, val end: Long, val start: Double, val bars: List<Bar>) {
    val low: Double = bars.minOf { it.low }
    val high: Double = bars.maxOf { it.high }

    fun read(index: Int = bars.lastIndex): Reading {
        val past = 1 - index / bars.lastIndex.toDouble()
        return Reading(end - (range.millis * past).toLong(), bars[index].close, start, if (index == bars.lastIndex) range.now else range.ago(past))
    }

    companion object {
        const val BARS = 56
        private const val SAMPLES = 4

        fun build(parts: List<ChartPart>, constant: Double, range: Range, now: Long): Chart {
            val count = BARS * SAMPLES
            val total = DoubleArray(count) { constant }
            parts.forEach { part ->
                var next = 0
                var price = part.points.firstOrNull()?.price ?: part.price
                for (i in 0 until count) {
                    val time = now - range.millis + range.millis * i / (count - 1)
                    while (next < part.points.size && part.points[next].time <= time) price = part.points[next++].price
                    total[i] += part.units * if (i == count - 1) part.price else price
                }
            }
            return Chart(
                range = range,
                end = now,
                start = total.first(),
                bars = List(BARS) { bar ->
                    val from = maxOf(0, bar * SAMPLES - 1)
                    val slice = total.slice(from until (bar + 1) * SAMPLES)
                    Bar(slice.min(), slice.max(), slice.last())
                },
            )
        }
    }
}

class Candle(val time: Long, val open: Double, val high: Double, val low: Double, val close: Double)

class Candles(val range: Range, val end: Long, val slots: Int, val list: List<Candle>) {
    val low: Double = list.minOf { it.low }
    val high: Double = list.maxOf { it.high }

    fun read(index: Int = list.lastIndex): Reading {
        val candle = list[index]
        val past = (end - candle.time - range.candle).coerceAtLeast(0) / range.millis.toDouble()
        return Reading(candle.time, candle.close, list.first().open, if (index == list.lastIndex) range.now else range.ago(past))
    }

    companion object {
        fun build(source: List<Candle>, range: Range, now: Long): Candles? {
            val step = range.candle
            val slots = (range.millis / step).toInt()
            val first = now / step * step - (slots - 1) * step
            val groups = source.groupBy { Math.floorDiv(it.time - first, step) }
            var last = source.lastOrNull { it.time < first }?.close
            val list = (0 until slots).mapNotNull { slot ->
                val part = groups[slot.toLong()]
                val time = first + slot * step
                val before = last
                when {
                    part != null -> Candle(time, part.first().open, part.maxOf { it.high }, part.minOf { it.low }, part.last().close).also { last = it.close }
                    before != null -> Candle(time, before, before, before, before)
                    else -> null
                }
            }
            return if (list.isEmpty()) null else Candles(range, now, slots, list)
        }

        fun points(source: List<Candle>, range: Range): List<PricePoint> =
            source.take(1).map { PricePoint(it.time, it.open) } + source.map { PricePoint(it.time + range.step, it.close) }
    }
}
