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
 * Segunda opinião: ouve as palavras-chave com o Whisper (OpenAI), rodando offline no celular.
 * Acerta mais que o [Spotter] em fala próxima e normal; de longe, o [Spotter] é melhor. O app usa os dois.
 *
 * 1. O detector de fala (Silero) separa os trechos em que alguém fala.
 * 2. O Whisper transcreve cada trecho em português.
 * 3. Se o texto tiver algo parecido com uma palavra-chave, é um chamado.
 *
 * Em falas longas o trecho é transcrito a cada segundo, sem esperar a pessoa parar. Em celular lento, com menos
 * frequência; ou nunca, se [onDemand]: aí ele só confere o que o [Spotter] suspeitou e não teve certeza.
 * O áudio nunca é gravado: cada trecho é descartado depois de transcrito.
 */
class Whisper(
    assets: AssetManager?,
    /** Nulo em celular com pouca memória: só avisa quando há fala. */
    private val asr: OfflineRecognizer?,
    private val words: () -> List<String>,
    /** Cada transcrição: o texto e a palavra-chave encontrada nele (ou nulo). Chamado na thread do Whisper. */
    private val onText: (text: String, word: String?) -> Unit,
    private val sync: Boolean = false,
) : AutoCloseable {
    companion object {
        const val RATE = 16000
        const val SIMILAR = 0.72f      // semelhança mínima com a palavra-chave
        const val SHORT = 3                    // até este tamanho ("oi", "zé"): só a mesma grafia, sem contar acentos
        private const val EXACT = 4            // até este tamanho: uma letra de diferença já é outra palavra
        const val MEDIUM = 5           // até este tamanho: outra palavra que existe no português não conta
        private const val TAIL = 200           // silêncio no fim, em quadros: o padrão (1000) custa 50% mais e acerta o mesmo
        private const val EARLY = RATE         // transcreve a fala em andamento a cada 1 s
        private const val STALE = 6000L        // ms: um chamado descoberto depois disso já não interessa
        private const val LONGEST = RATE * 6   // a checagem antecipada olha no máximo os últimos 6 s

        /** Quanto demora uma transcrição neste celular, em ms (média móvel); 0 = ainda não medido. */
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

        /** Mede a velocidade do celular com um segundo de ruído baixo. A primeira vez só aquece o modelo. */
        fun measure(asr: OfflineRecognizer) {
            val r = java.util.Random(1)
            val noise = FloatArray(RATE) { (r.nextGaussian() * 0.01).toFloat() }
            transcribe(asr, noise)
            cost = 0f
            transcribe(asr, noise)
            Log.i("Fone", "whisper leva ${cost.toInt()} ms por trecho")
        }

        /** Modelo em assets/whisper. Padrão base: roda bem em celulares de entrada (Poco C65); small só se for colocado lá. */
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

        /** O português que o app conhece; sem ele, [likeness] só deixa de descartar palavras parecidas que existem. */
        @Volatile var lexicon: Lexicon? = null

        /**
         * Maior semelhança entre a palavra-chave e qualquer trecho do texto (1 = idêntico), pela grafia e pelo som.
         * Quanto mais curta a palavra, menos diferença se aceita: "saio" não é "Caio", "pedra" não é "Pedro".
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

        /** Minúsculas, sem acentos nem pontuação e sem letras repetidas. */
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

        // frases que o Whisper inventa em silêncio ou ruído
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

    // fala em andamento, para a checagem antecipada
    private val current = FloatArray(LONGEST)
    private var currentLen = 0
    private var sinceEarly = 0
    private var segment = 0
    @Volatile private var calledIn = -1   // trecho em que já houve chamado, para não repetir

    // por último: a thread usa tudo o que está acima
    private val worker = if (sync || asr == null) null else thread(name = "whisper") { work() }

    /** Só transcreve o que vier por [check]. */
    var onDemand = false

    /** Alguém está falando agora. */
    var speech = false
        private set

    /** Com [transcribe] falso, só acompanha se há fala. */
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
            // no máximo metade do tempo transcrevendo a fala em andamento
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

    /** Confere [pcm], onde o [Spotter] suspeitou de [word] sem ter certeza. Passa na frente da fila. */
    fun check(word: String, pcm: ShortArray) {
        if (asr == null) return
        val j = Job(FloatArray(pcm.size) { pcm[it] / 32768f }, false, -1, word)
        if (sync) handle(j) else jobs.offerFirst(j)
    }

    /** Fim do áudio (testes): transcreve o que restou. */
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
        // celular sobrecarregado: descarta o mais antigo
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
            Log.i("Fone", "whisper conferiu a suspeita em ${SystemClock.elapsedRealtime() - t0} ms, chamado=$ok")
            if (ok) onText(text, j.suspect)
            return
        }
        val word = words().firstOrNull { likeness(it, text) >= SIMILAR }
        Log.i("Fone", "whisper ${j.samples.size * 1000 / RATE} ms de fala em ${SystemClock.elapsedRealtime() - t0} ms, chamado=${word != null}")
        if (j.early) {
            // checagem antecipada: só interessa se achou a palavra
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

    /** Filtro de graves + ganho automático: sobe vozes distantes sem distorcer as próximas. */
    private class Gain {
        private var level = 0.012f
        private var last = 1f
        private var x1 = 0f
        private var y1 = 0f

        fun apply(src: ShortArray, dst: FloatArray, n: Int) {
            var sum = 0.0
            for (i in 0 until n) {
                val x = src[i] / 32768f
                y1 = 0.96f * (y1 + x - x1) // corta abaixo de ~100 Hz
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
