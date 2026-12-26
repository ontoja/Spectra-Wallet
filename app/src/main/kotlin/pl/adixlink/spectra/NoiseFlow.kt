package pl.adixlink.spectra

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.adixlink.spectra.core.Noise
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.min

enum class NoiseStage { Offer, Lay, Gather, Done, Failed }

class NoiseFlow(private val source: GrainSource, private val main: Executor, private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val noise = Noise()
    private var before: ShortArray? = null
    private var spent = 0L
    private var seen = 0L
    private var closed = false
    private var running = false

    var stage by mutableStateOf(NoiseStage.Offer)
        private set
    var part by mutableFloatStateOf(0f)
        private set
    var specks by mutableStateOf(FloatArray(SPECKS * SPECKS))
        private set
    var pool: ByteArray? = null
        private set

    private val reading: Boolean get() = stage == NoiseStage.Lay || stage == NoiseStage.Gather

    fun begin() {
        if (stage != NoiseStage.Offer) return
        stage = NoiseStage.Lay
        resume()
    }

    fun resume() {
        if (closed || running || !reading) return
        running = true
        seen = 0
        source.start(::take, ::fail)
    }

    fun pause() {
        if (!running) return
        running = false
        source.stop()
    }

    fun close() {
        pause()
        synchronized(noise) {
            closed = true
            noise.wipe()
            before?.fill(0)
            before = null
        }
        pool?.fill(0)
        pool = null
    }

    private fun take(grain: Grain) {
        synchronized(noise) {
            if (closed || pool != null) return
            val dark = grain.light < if (seen > 0) STAY else ENTER
            if (!dark) {
                seen = 0
                main.execute { if (reading && running) stage = NoiseStage.Lay }
                return
            }
            val now = clock()
            if (seen > 0) spent += (now - seen).coerceIn(0, LONGEST_MILLIS)
            seen = now
            noise.add(grain.samples)
            val done = min(noise.part, spent.toFloat() / DARK_MILLIS).coerceIn(0f, 1f)
            val shown = show(grain.samples)
            val failed = done < 1f && spent > PATIENCE_MILLIS
            if (done >= 1f) pool = noise.take()
            main.execute {
                if (closed || !reading || (!running && done < 1f)) return@execute
                part = done
                specks = shown
                stage = if (done >= 1f) NoiseStage.Done else if (failed) NoiseStage.Failed else NoiseStage.Gather
                if (!reading) pause()
            }
        }
    }

    private fun fail() = main.execute {
        if (closed || !reading) return@execute
        stage = NoiseStage.Failed
        pause()
    }

    private fun show(samples: ShortArray): FloatArray {
        val side = CameraGrain.SIDE
        val now = ShortArray(SPECKS * SPECKS) { samples[(it / SPECKS * side / SPECKS) * side + it % SPECKS * side / SPECKS] }
        val old = before ?: now
        val gaps = FloatArray(now.size) { abs(now[it] - old[it]).toFloat() }
        val usual = gaps.average().toFloat().coerceAtLeast(0.5f)
        before = now
        return FloatArray(now.size) { (gaps[it] / (usual * 2.6f)).coerceIn(0f, 1f) }
    }

    companion object {
        const val SPECKS = 24
        private const val ENTER = 1f
        private const val STAY = 1.4f
        private const val DARK_MILLIS = 6_000f
        private const val PATIENCE_MILLIS = 20_000L
        private const val LONGEST_MILLIS = 250L
    }
}
