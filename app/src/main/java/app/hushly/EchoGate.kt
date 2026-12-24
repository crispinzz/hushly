package app.hushly

import android.media.audiofx.Visualizer
import android.util.Log
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * With music on the speaker, Android's echo canceller leaves a residue that is still intelligible.
 * This filter measures how loud the phone is playing and how much of that usually reaches the microphone, and only
 * lets through what stands out from that residue: someone speaking nearby. The rest becomes silence.
 *
 * Sound comes out 240 ms late, so the start of a word is not cut off. Use from a single thread.
 */
class EchoGate(private val margin: Float = MARGIN) : AutoCloseable {
    companion object {
        private const val MARGIN = 10f    // dB above the expected residue
        private const val DELAY = 6       // 40 ms blocks
        private const val HOLD = 20       // blocks kept open after the last standout
        private const val HISTORY = 250   // 10 s
        private const val WARMUP = 25     // 1 s closed, until the residue is known
        private const val QUIET = -70f    // dB: below this the phone is not playing anything
    }

    private val player: Visualizer? = try {
        Visualizer(0).apply {
            measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
            enabled = true
        }
    } catch (e: RuntimeException) {
        Log.w("Fone", "cannot measure playback", e) // the filter keeps going, comparing only with the microphone itself
        null
    }
    private val measure = Visualizer.MeasurementPeakRms()

    private val queue = ArrayDeque<ShortArray>()
    private val played = FloatArray(12) { -96f } // half a second: covers the speaker-to-microphone delay
    private val leaks = FloatArray(HISTORY)
    private var count = 0
    private var blocks = 0
    private var usual = 0f
    private var hold = 0

    /** Replaces the contents of [buf] with the filtered sound. */
    fun process(buf: ShortArray, n: Int) {
        var sum = 0.0
        for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
        val mic = 20 * log10(max(sqrt(sum / n), 1.0) / 32768).toFloat()
        if (pass(mic, playing())) hold = HOLD + DELAY

        queue.addLast(buf.copyOf(n))
        val out = if (queue.size > DELAY) queue.removeFirst() else null
        if (out != null && hold > 0) out.copyInto(buf, 0, 0, minOf(n, out.size)) else buf.fill(0, 0, n)
        if (hold > 0) hold--
    }

    /** Loudness of what the phone is playing, in dB, or 0 if it cannot be measured. */
    private fun playing(): Float {
        val p = player ?: return 0f
        val ok = try { p.getMeasurementPeakRms(measure) == Visualizer.SUCCESS } catch (e: IllegalStateException) { false }
        return if (ok) measure.mRms / 100f else 0f
    }

    /** Does the microphone ([mic], dB) hear more than the music ([out], dB) explains? */
    internal fun pass(mic: Float, out: Float): Boolean {
        played[blocks % played.size] = out
        blocks++
        val ref = played.max()
        if (ref < QUIET) return true
        val leak = mic - ref
        leaks[count % HISTORY] = leak
        count++
        if (count <= WARMUP || count % 5 == 0) {
            val known = leaks.copyOf(minOf(count, HISTORY)).apply { sort() }
            usual = known[known.size * 6 / 10]
        }
        return count > WARMUP && leak > usual + margin
    }

    override fun close() { player?.release() }
}
