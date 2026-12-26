package pl.adixlink.spectra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttemptLimiterTest {
    private class FakeClock(override var elapsed: Long = 1_000_000, override var bootCount: Int = 1) : BootClock
    private class FakeStore(override var attempts: Attempts = Attempts()) : AttemptStore

    private val clock = FakeClock()
    private val store = FakeStore()
    private val limiter = AttemptLimiter(store, clock)
    private val hour = 3_600_000L

    private fun fail(times: Int) = repeat(times) { limiter.begin() }

    @Test
    fun slowsDownAfterFiveMistakes() {
        fail(4)
        assertEquals(0, limiter.waitMillis())
        fail(1)
        assertEquals(30_000, limiter.waitMillis())
        clock.elapsed += 30_000
        assertEquals(0, limiter.waitMillis())
        fail(1)
        assertEquals(60_000, limiter.waitMillis())
        fail(5)
        assertEquals(hour, limiter.waitMillis())
    }

    @Test
    fun rebootDoesNotShortenTheWait() {
        fail(9)
        clock.bootCount = 2
        clock.elapsed = 10_000
        assertEquals(hour - 10_000, limiter.waitMillis())
    }

    @Test
    fun knownPinDoesNotBuyMoreGuesses() {
        var guesses = 0
        val end = clock.elapsed + 24 * hour
        while (clock.elapsed < end) {
            clock.elapsed += limiter.waitMillis() + 3_000
            limiter.begin()
            guesses++
            clock.elapsed += limiter.waitMillis() + 3_000
            limiter.begin()
            limiter.succeed()
        }
        assertTrue("$guesses", guesses < 60)
    }

    @Test
    fun mistakesFadeWithTime() {
        fail(5)
        clock.elapsed += 5 * hour
        fail(1)
        assertEquals(0, limiter.waitMillis())
        assertEquals(1, store.attempts.failures)
    }
}
