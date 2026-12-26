package pl.adixlink.spectra.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger

class NumbersTest {
    private fun raw(text: String) = BigInteger(text)

    @Test
    fun formatsMoney() {
        assertEquals("$3,571.62", Format.usd(3571.621))
        assertEquals("$0.00", Format.usd(0.0))
        assertEquals("$0.000001773", Format.usd(0.0000017731298))
        assertEquals("$0.421", Format.usd(0.4211))
        assertEquals("$0.50", Format.usd(0.5))
        assertEquals("−$1.80", Format.signedUsd(-1.8))
        assertEquals("+2.4%", Format.percent(2.41))
        assertEquals("0.0%", Format.percent(-0.02))
        assertEquals("24.1", Format.amount(raw("24100000000"), 9))
        assertEquals("1,200,000.12", Format.amount(raw("120000012999"), 5))
        assertEquals("0.000001234", Format.amount(raw("1234"), 9))
        assertEquals("0.1234", Format.amount(raw("123456789"), 9))
        assertEquals("1", Format.amount(raw("1"), 0))
        assertEquals("1,234.567890123", Format.exact(raw("1234567890123"), 9))
        assertEquals("100", Format.typed(raw("100000000000"), 9))
    }

    @Test
    fun readsTypedAmountsExactly() {
        assertEquals(raw("1"), Format.parse("0.000000001", 9))
        assertEquals(raw("500000000"), Format.parse("0.5", 9))
        assertEquals(raw("12000000000"), Format.parse("12.", 9))
        assertEquals(BigInteger.ZERO, Format.parse("", 9))
    }

    @Test
    fun chartStartsInThePastAndEndsNow() {
        val now = Range.Day.millis * 100
        val points = List(289) { PricePoint(now - Range.Day.millis + it * 300_000L, 100.0 + it) }
        val chart = Chart.build(listOf(ChartPart(2.0, 500.0, points)), 10.0, Range.Day, now)
        assertEquals(Chart.BARS, chart.bars.size)
        assertEquals(210.0, chart.start, 0.001)
        assertEquals(1010.0, chart.bars.last().close, 0.001)
        assertEquals(800.0, chart.read().change, 0.001)
        assertEquals("today", chart.read().age)
        assertEquals("24 hours ago", chart.read(0).age)
        assertEquals("12 hours ago", chart.read(27).age)
        assertEquals(now, chart.read().time)
        assertEquals(now - Range.Day.millis, chart.read(0).time)
    }

    @Test
    fun groupsPricesIntoCandles() {
        val hour = Range.Day.candle
        val now = Range.Day.millis * 100 + hour / 2
        val start = now / hour * hour - 2 * hour
        val source = listOf(
            Candle(start, 10.0, 12.0, 9.0, 11.0),
            Candle(start + Range.Day.step, 11.0, 15.0, 10.0, 14.0),
            Candle(start + 2 * hour, 14.0, 14.5, 7.0, 8.0),
        )
        val candles = Candles.build(source, Range.Day, now)!!
        assertEquals(24, candles.slots)
        assertEquals(3, candles.list.size)
        val (first, quiet, last) = candles.list
        assertEquals(listOf(10.0, 15.0, 9.0, 14.0), listOf(first.open, first.high, first.low, first.close))
        assertEquals(listOf(14.0, 14.0, 14.0, 14.0), listOf(quiet.open, quiet.high, quiet.low, quiet.close))
        assertEquals(8.0, last.close, 0.0)
        assertEquals(-20.0, candles.read().percent, 0.001)
        assertEquals("today", candles.read().age)
        assertEquals("2 hours ago", candles.read(0).age)
        assertEquals(null, Candles.build(emptyList(), Range.Day, now))
        assertEquals(60, Candles.build(listOf(Candle(0, 1.0, 1.0, 1.0, 1.0)), Range.Hour, now)!!.list.size)
    }

    @Test
    fun turnsAShareOfTheBalanceIntoARoundAmount() {
        assertEquals("0.61", Format.share(raw("1234000000"), 9, 0.5f))
        assertEquals("500000", Format.share(raw("100000000000"), 5, 0.5f))
        assertEquals("0.00061", Format.share(raw("1234000"), 9, 0.5f))
        assertEquals("1.234", Format.share(raw("1234000000"), 9, 1f))
        assertEquals("0", Format.share(raw("1234000000"), 9, 0f))
        assertEquals("1", Format.share(raw("3"), 0, 0.5f))
    }
}
