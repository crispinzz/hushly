package app.hushly

import android.content.res.AssetManager
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.text.Normalizer
import java.util.concurrent.LinkedBlockingDeque
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Second opinion: listens for the keywords with Whisper (OpenAI), running offline on the phone.
 * More accurate than [Spotter] on nearby, normal speech; from afar, [Spotter] is better. The app uses both.
 *
 * 1. The speech detector (Silero) isolates the segments where someone speaks.
 * 2. Whisper transcribes each segment in Portuguese.
 * 3. If the text contains something close to a keyword, it is a call.
 *
 * In long speech the segment is transcribed every second, without waiting for the person to stop. On a slow phone, less
 * often; or never, if [onDemand]: then it only checks what [Spotter] suspected but was unsure about.
 * Audio is never recorded: each segment is discarded once transcribed.
 */
class Whisper(
    assets: AssetManager?,
    /** Null on phones with little memory: then it only reports whether there is speech. */
    private val asr: OfflineRecognizer?,
    private val words: () -> List<String>,
    /** Each transcription: the text and the keyword found in it (or null). Called on the Whisper thread. */
    private val onText: (text: String, word: String?) -> Unit,
    private val sync: Boolean = false,
) : AutoCloseable {
    companion object {
        const val RATE = 16000
        const val SIMILAR = 0.72f      // minimum similarity to the keyword
        const val SHORT = 3                    // up to this length ("oi", "zé"): same spelling only, ignoring accents
        private const val EXACT = 4            // up to this length: one different letter is already another word
        const val MEDIUM = 5           // up to this length: a different word that exists in Portuguese does not count
        private const val TAIL = 200           // trailing silence, in frames: the default (1000) costs 50% more and is no more accurate
        private const val EARLY = RATE         // transcribes ongoing speech every 1 s
        private const val STALE = 6000L        // ms: a call found later than this no longer matters
        private const val LONGEST = RATE * 6   // the early check looks at the last 6 s at most

        /** How long a transcription takes on this phone, in ms (moving average); 0 = not measured yet. */
        @Volatile var cost = 0f
            private set

        private fun transcribe(asr: OfflineRecognizer, samples: FloatArray): String {
            val t0 = SystemClock.elapsedRealtime()
            val s = asr.createStream()
            try {
                s.acceptWaveform(samples, RATE)
                asr.decode(s)
                return asr.getResult(s).text.trim()
            } finally {
                s.release()
                val ms = (SystemClock.elapsedRealtime() - t0).toFloat()
                cost = if (cost == 0f) ms else cost * 0.8f + ms * 0.2f
            }
        }

        /** Measures phone speed with one second of low noise. The first run only warms up the model. */
        fun measure(asr: OfflineRecognizer) {
            val r = java.util.Random(1)
            val noise = FloatArray(RATE) { (r.nextGaussian() * 0.01).toFloat() }
            transcribe(asr, noise)
            cost = 0f
            transcribe(asr, noise)
            Log.i("Fone", "whisper takes ${cost.toInt()} ms per segment")
        }

        /** Model in assets/whisper. Default is base: runs well on entry-level phones (Poco C65); small only if placed there. */
        fun size(assets: AssetManager?): String {
            val have = assets?.list("whisper").orEmpty()
            return listOf("small", "base").firstOrNull { "$it-encoder.int8.onnx" in have } ?: "base"
        }

        fun whisper(assets: AssetManager?, model: String = size(assets)) = OfflineRecognizer(
            assets,
            OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = "whisper/$model-encoder.int8.onnx",
                        decoder = "whisper/$model-decoder.int8.onnx",
                        language = "pt",
                        tailPaddings = TAIL,
                    ),
                    tokens = "whisper/$model-tokens.txt",
                    modelType = "whisper",
                    numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
                ),
            ),
        )

        /** The Portuguese the app knows; without it, [likeness] just stops rejecting similar words that exist. */
        @Volatile var lexicon: Lexicon? = null

        /**
         * Highest similarity between the keyword and any part of the text (1 = identical), by spelling and by sound.
         * The shorter the word, the less difference is accepted: "saio" is not "Caio", "pedra" is not "Pedro".
         */
        fun likeness(word: String, text: String): Float {
            val sw = squash(word).replace(" ", "")
            if (sw.isEmpty()) return 0f
            val st = squash(text).split(' ').filter { it.isNotEmpty() }
            val pt = Phonetic.key(text).split(' ').filter { it.isNotEmpty() }
            val most = word.trim().count { it == ' ' } + 2
            val lex = lexicon
            var best = 0f
            for (sound in listOf(false, true)) {
                if (sound && sw.length <= SHORT) continue
                val form = if (sound) Phonetic.key(word).replace(" ", "") else sw
                val t = if (sound) pt else st
                if (form.isEmpty()) continue
                for (i in t.indices) for (k in 1..most) if (i + k <= t.size) {
                    val x = t.subList(i, i + k).joinToString("")
                    if (x == form) return 1f
                    if (form.length <= EXACT) continue
                    if (sw.length <= MEDIUM && lex != null && st.size == pt.size && (i until i + k).any { st[it] in lex }) continue
                    best = max(best, 1f - distance(form, x).toFloat() / max(form.length, x.length))
                }
            }
            return best
        }

        /** Lowercase, without accents, punctuation or repeated letters. */
        internal fun squash(s: String): String {
            val plain = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
                .filter { it.isLetter() && it.code < 128 || it == ' ' }
            val out = StringBuilder()
            for (c in plain) if (out.isEmpty() || out.last() != c || c == ' ') out.append(c)
            return out.toString()
        }

        internal fun distance(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1)
                cur[0] = i
                for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = cur
            }
            return prev[b.length]
        }

        // phrases Whisper makes up in silence or noise
        private val GHOSTS = listOf("legenda", "inscrev", "obrigado por assistir", "amara.org", "transcri")
    }

    private class Job(val samples: FloatArray, val early: Boolean, val segment: Int, val suspect: String? = null) {
        val at = SystemClock.elapsedRealtime()
    }

    private val vad = Vad(
        assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = "whisper/silero_vad.onnx", threshold = 0.45f,
                minSilenceDuration = 0.3f, minSpeechDuration = 0.15f, maxSpeechDuration = 8f,
            ),
            sampleRate = RATE,
            numThreads = 1,
        ),
    )
    private val gain = Gain()
    private val jobs = LinkedBlockingDeque<Job>()
    @Volatile private var closed = false

    // ongoing speech, for the early check
    private val current = FloatArray(LONGEST)
    private var currentLen = 0
    private var sinceEarly = 0
    private var segment = 0
    @Volatile private var calledIn = -1   // segment that already triggered a call, to avoid repeating it

    // last: the thread uses everything above
    private val worker = if (sync || asr == null) null else thread(name = "whisper") { work() }

    /** Only transcribes what comes through [check]. */
    var onDemand = false

    /** Someone is speaking right now. */
    var speech = false
        private set

    /** With [transcribe] false, it only tracks whether there is speech. */
    fun process(buf: ShortArray, n: Int, transcribe: Boolean = true) {
        val work = transcribe && !onDemand && asr != null
        if (!work) jobs.removeIf { it.suspect == null || !transcribe }
        val f = FloatArray(n)
        gain.apply(buf, f, n)
        vad.acceptWaveform(f)
        speech = vad.isSpeechDetected()
        if (speech && work) {
            if (currentLen + n > current.size) {
                System.arraycopy(current, n, current, 0, current.size - n)
                currentLen = current.size - n
            }
            System.arraycopy(f, 0, current, currentLen, n)
            currentLen += n
            sinceEarly += n
            // spends at most half the time transcribing ongoing speech
            if (sinceEarly >= max(EARLY, (cost * 2 * RATE / 1000).toInt()) && currentLen >= EARLY && jobs.isEmpty()) {
                sinceEarly = 0
                submit(Job(current.copyOf(currentLen), true, segment))
            }
        }
        while (!vad.empty()) {
            if (work) submit(Job(vad.front().samples, false, segment))
            vad.pop()
            segment++
            currentLen = 0
            sinceEarly = 0
        }
    }

    /** Checks [pcm], where [Spotter] suspected [word] but was unsure. Jumps the queue. */
    fun check(word: String, pcm: ShortArray) {
        if (asr == null) return
        val j = Job(FloatArray(pcm.size) { pcm[it] / 32768f }, false, -1, word)
        if (sync) handle(j) else jobs.offerFirst(j)
    }

    /** End of audio (tests): transcribes what is left. */
    fun flush() {
        vad.flush()
        while (!vad.empty()) {
            submit(Job(vad.front().samples, false, segment))
            vad.pop()
            segment++
        }
    }

    private fun submit(j: Job) {
        if (sync) { handle(j); return }
        // overloaded phone: drop the oldest
        while (jobs.size >= 3) jobs.remove(jobs.firstOrNull { it.suspect == null } ?: jobs.peekFirst() ?: break)
        jobs.offer(j)
    }

    private fun work() {
        while (!closed) {
            val j = try { jobs.take() } catch (e: InterruptedException) { break }
            if (j.samples.isEmpty() || SystemClock.elapsedRealtime() - j.at > STALE) continue
            try { handle(j) } catch (e: Throwable) { Log.e("Fone", "whisper", e) }
        }
    }

    private fun handle(j: Job) {
        val t0 = SystemClock.elapsedRealtime()
        val text = transcribe(asr ?: return, j.samples)
        if (closed || text.isEmpty() || GHOSTS.any { text.lowercase().contains(it) }) return
        if (j.suspect != null) {
            val ok = likeness(j.suspect, text) >= SIMILAR
            Log.i("Fone", "whisper checked the suspicion in ${SystemClock.elapsedRealtime() - t0} ms, called=$ok")
            if (ok) onText(text, j.suspect)
            return
        }
        val word = words().firstOrNull { likeness(it, text) >= SIMILAR }
        Log.i("Fone", "whisper ${j.samples.size * 1000 / RATE} ms of speech in ${SystemClock.elapsedRealtime() - t0} ms, called=${word != null}")
        if (j.early) {
            // early check: only matters if the word was found
            if (word != null && calledIn != j.segment) {
                calledIn = j.segment
                onText(text, word)
            }
            return
        }
        onText(text, if (calledIn == j.segment) null else word)
    }

    override fun close() {
        closed = true
        worker?.interrupt()
        worker?.join(3000)
        vad.release()
    }

    /** Low cut + automatic gain: raises distant voices without distorting nearby ones. */
    private class Gain {
        private var level = 0.012f
        private var last = 1f
        private var x1 = 0f
        private var y1 = 0f

        fun apply(src: ShortArray, dst: FloatArray, n: Int) {
            var sum = 0.0
            for (i in 0 until n) {
                val x = src[i] / 32768f
                y1 = 0.96f * (y1 + x - x1) // cuts below ~100 Hz
                x1 = x
                dst[i] = y1
                sum += y1 * y1
            }
            level = max(sqrt(sum / n).toFloat(), level * 0.985f)
            val target = (0.08f / max(level, 1e-5f)).coerceIn(0.5f, 20f)
            for (i in 0 until n) {
                val g = last + (target - last) * i / n
                dst[i] = (dst[i] * g).coerceIn(-1f, 1f)
            }
            last = target
        }
    }
}
