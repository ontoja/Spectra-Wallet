package pl.adixlink.spectra.core

data class Attempts(val failures: Int = 0, val at: Long = 0, val boot: Int = 0)

interface AttemptStore {
    var attempts: Attempts
}

interface BootClock {
    val elapsed: Long
    val bootCount: Int
}

class AttemptLimiter(private val store: AttemptStore, private val clock: BootClock) {
    fun waitMillis(): Long {
        val saved = store.attempts
        return maxOf(0, since(saved) + delay(saved.failures) - clock.elapsed)
    }

    fun begin() = save(current() + 1)

    fun succeed() = save(maxOf(0, current() - 1))

    private fun current(): Int {
        val saved = store.attempts
        val forgiven = (clock.elapsed - since(saved)) / HOUR
        return maxOf(0, saved.failures - forgiven.toInt())
    }

    private fun since(saved: Attempts) = if (saved.boot == clock.bootCount) minOf(saved.at, clock.elapsed) else 0

    private fun save(failures: Int) {
        store.attempts = Attempts(failures, clock.elapsed, clock.bootCount)
    }

    private fun delay(failures: Int): Long = when {
        failures < 5 -> 0
        failures == 5 -> 30 * SECOND
        failures == 6 -> 60 * SECOND
        failures == 7 -> 5 * 60 * SECOND
        failures == 8 -> 15 * 60 * SECOND
        else -> HOUR
    }

    private companion object {
        const val SECOND = 1000L
        const val HOUR = 3600 * SECOND
    }
}
