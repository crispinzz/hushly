package app.hushly

import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Detects the keywords in 16 kHz mono audio, even when spoken from afar (Vosk).
 *
 * 1. Automatic gain amplifies faint voices.
 * 2. A light, sensitive recognizer that only knows the keywords raises suspicions.
 * 3. The full vocabulary listens again to the last 2.4 s and confirms. If it does not hear the word, the clip goes to
 *    [onDoubt], for [Whisper] to settle.
 *
 * None of this runs in silence, to save battery: the recognizer only gets sound that stands out from the background,
 * starting slightly before it.
 *
 * Parameters were chosen by measuring with androidTest/Bench. Use from a single thread.
 * Already tried with no gain: shortening stretched vowels, deepening high voices and waiting for the word to end.
 *
 * @param alias spellings Vosk knows (see [Lexicon.spellings]) and the keyword for each
 * @param onDoubt receives the suspected word and the audio clip in which it was not confirmed
 */
class Spotter(
    model: Model, private val alias: Map<String, String>,
    private val onDoubt: (word: String, pcm: ShortArray) -> Unit = { _, _ -> },
) : AutoCloseable {
    companion object {
        const val RATE = 16000
        private const val HOLD = 3          // consecutive blocks to raise a suspicion
        private const val TAIL = 6          // blocks to wait, to hear the end of the word
        private const val COOLDOWN = 12     // blocks until a new suspicion is accepted
        private const val OPTIONS = 10      // full-vocabulary hypotheses considered
        private const val STANDS_OUT = 1.3f // how far sound must exceed the background to wake the recognizer
        private const val BEFORE = 25       // earlier blocks it also receives
        private const val AFTER = 75        // blocks until it sleeps after the last standout
    }

    private val spotter = Recognizer(model, RATE.toFloat(), JSONArray(alias.keys.toList() + "[unk]").toString())
    private val checker = Recognizer(model, RATE.toFloat()).apply { setMaxAlternatives(OPTIONS) }
    private val gain = Gain()
    private val recent = ShortArray(RATE * 12 / 5)
    private var loud = ShortArray(0)
    private var hits = 0
    private var suspect: String? = null
    private var wait = 0
    private var floor = 1000f
    private val before = ArrayDeque<ShortArray>()
    private var open = 0

    /** Returns the word detected in this block (40 ms), or null. */
    fun process(buf: ShortArray, n: Int): String? {
        if (loud.size < n) loud = ShortArray(n)
        val rms = gain.apply(buf, loud, n)
        floor = min(max(rms, 1f), floor * 1.002f)
        System.arraycopy(recent, n, recent, 0, recent.size - n)
        System.arraycopy(loud, 0, recent, recent.size - n, n)

        if (rms > floor * STANDS_OUT) open = AFTER
        if (open == 0) {
            before.addLast(loud.copyOf(n))
            if (before.size > BEFORE) before.removeFirst()
            if (wait > -COOLDOWN) wait--
            return null
        }
        open--
        while (before.isNotEmpty()) before.removeFirst().let { hear(it, it.size) }
        hear(loud, n)
        val s = suspect
        if (s == null || wait > 0) return null
        suspect = null
        val t0 = SystemClock.elapsedRealtime()
        val ok = confirm(s)
        Log.i("Fone", "vosk suspicion confirmed=$ok in ${SystemClock.elapsedRealtime() - t0} ms")
        if (!ok) {
            onDoubt(s, recent.copyOf())
            return null
        }
        spotter.reset()
        hits = 0
        return s
    }

    /** Forgets what it heard: a name from a finished call must not trigger again. */
    fun reset() {
        spotter.reset()
        recent.fill(0)
        before.clear()
        open = 0
        hits = 0
        suspect = null
    }

    private fun hear(pcm: ShortArray, n: Int) {
        val final = spotter.acceptWaveForm(pcm, n)
        val text = if (final) JSONObject(spotter.result).optString("text") else JSONObject(spotter.partialResult).optString("partial")
        val word = if (text.isBlank()) null else alias.entries.firstOrNull { " $text ".contains(" ${it.key} ") }?.value
        hits = if (word != null) hits + 1 else 0
        if (wait > -COOLDOWN) wait--
        if (word != null && (hits >= HOLD || final) && suspect == null && wait <= -COOLDOWN) {
            suspect = word
            wait = TAIL
            open = max(open, TAIL + 1) // do not sleep before checking
        }
        if (final) hits = 0
    }

    /** Did the full vocabulary hear the word too? Short words fit inside others, so they must be the best hypothesis. */
    private fun confirm(word: String): Boolean {
        checker.reset()
        checker.acceptWaveForm(recent, recent.size)
        val alt = JSONObject(checker.finalResult).optJSONArray("alternatives") ?: return false
        val options = if (Whisper.squash(word).length <= Whisper.SHORT) 1 else OPTIONS
        return (0 until minOf(options, alt.length())).any {
            Whisper.likeness(word, alt.getJSONObject(it).optString("text")) >= Whisper.SIMILAR
        }
    }

    override fun close() {
        spotter.close()
        checker.close()
    }

    /** Low cut + automatic gain: raises distant voices without distorting nearby ones. */
    private class Gain {
        private var level = 400f
        private var last = 1f
        private var x1 = 0f
        private var y1 = 0f

        /** Returns the original loudness of the block, without the lows. */
        fun apply(src: ShortArray, dst: ShortArray, n: Int): Float {
            val hp = FloatArray(n)
            var sum = 0.0
            for (i in 0 until n) {
                val x = src[i].toFloat()
                y1 = 0.96f * (y1 + x - x1) // cuts below ~100 Hz
                x1 = x
                hp[i] = y1
                sum += y1 * y1
            }
            val rms = sqrt(sum / n).toFloat()
            level = max(rms, level * 0.985f)
            val target = (2500f / max(level, 1f)).coerceIn(0.5f, 30f)
            for (i in 0 until n) {
                val g = last + (target - last) * i / n
                dst[i] = (hp[i] * g).coerceIn(-32767f, 32767f).toInt().toShort()
            }
            last = target
            return rms
        }
    }
}
