package pl.adixlink.spectra.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.log2
import kotlin.math.min

class Noise {
    private val digest = MessageDigest.getInstance("SHA-512")
    private val seen = IntArray(2 * WIDEST + 1)
    private var last: ShortArray? = null

    var bits = 0.0
        private set

    val part: Float get() = (bits / ENOUGH).coerceIn(0.0, 1.0).toFloat()
    val enough: Boolean get() = bits >= ENOUGH

    fun add(frame: ShortArray): Double {
        val before = last
        val bytes = ByteBuffer.allocate(frame.size * 2)
        bytes.asShortBuffer().put(frame)
        digest.update(bytes.array())
        bytes.array().fill(0)
        last = frame.copyOf()
        if (before == null || before.size != frame.size) return 0.0
        val gained = worth(before, frame)
        before.fill(0)
        bits += gained
        return gained
    }

    fun take(): ByteArray {
        val pool = digest.digest()
        wipe()
        return pool
    }

    fun wipe() {
        last?.fill(0)
        last = null
        seen.fill(0)
        digest.reset()
        bits = 0.0
    }

    private fun worth(before: ShortArray, frame: ShortArray): Double {
        seen.fill(0)
        for (i in frame.indices) seen[(frame[i] - before[i]).coerceIn(-WIDEST, WIDEST) + WIDEST]++
        val each = -log2(seen.max().toDouble() / frame.size)
        return if (each < LEAST) 0.0 else min(frame.size * each / CAUTION, MOST)
    }

    companion object {
        const val ENOUGH = 4096.0
        private const val WIDEST = 255
        private const val LEAST = 0.8
        private const val CAUTION = 64.0
        private const val MOST = 64.0
    }
}
