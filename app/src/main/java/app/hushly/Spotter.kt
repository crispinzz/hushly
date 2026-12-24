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
 * Detecta as palavras-chave em áudio mono de 16 kHz, mesmo ditas de longe (Vosk).
 *
 * 1. O ganho automático amplifica vozes fracas.
 * 2. Um reconhecedor leve e sensível, que só conhece as palavras-chave, levanta suspeitas.
 * 3. O vocabulário completo reouve os últimos 2,4 s e confirma. Se ele não ouvir a palavra, o trecho vai para
 *    [onDoubt], para o [Whisper] desempatar.
 *
 * No silêncio nada disso roda, para poupar bateria: o reconhecedor só recebe o som que se destaca do fundo, a partir
 * de um pouco antes dele.
 *
 * Os parâmetros foram escolhidos medindo com androidTest/Bench. Usar em uma única thread.
 * Já testado sem ganho: encurtar vogais esticadas, engrossar vozes finas e esperar o fim da palavra.
 *
 * @param alias grafias que o Vosk conhece (ver [Lexicon.spellings]) e a palavra-chave de cada uma
 * @param onDoubt recebe a palavra suspeita e o trecho de áudio em que ela não foi confirmada
 */
class Spotter(
    model: Model, private val alias: Map<String, String>,
    private val onDoubt: (word: String, pcm: ShortArray) -> Unit = { _, _ -> },
) : AutoCloseable {
    companion object {
        const val RATE = 16000
        private const val HOLD = 3          // blocos seguidos para virar suspeita
        private const val TAIL = 6          // blocos de espera, para ouvir o fim da palavra
        private const val COOLDOWN = 12     // blocos até aceitar nova suspeita
        private const val OPTIONS = 10      // hipóteses do vocabulário completo consideradas
        private const val STANDS_OUT = 1.3f // quanto o som precisa superar o fundo para ligar o reconhecedor
        private const val BEFORE = 25       // blocos anteriores que ele também recebe
        private const val AFTER = 75        // blocos até desligar depois do último destaque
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

    /** Devolve a palavra detectada neste bloco (40 ms), ou nulo. */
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
        Log.i("Fone", "vosk suspeita confirmada=$ok em ${SystemClock.elapsedRealtime() - t0} ms")
        if (!ok) {
            onDoubt(s, recent.copyOf())
            return null
        }
        spotter.reset()
        hits = 0
        return s
    }

    /** Esquece o que ouviu: o nome de um chamado que já passou não pode chamar de novo. */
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
            open = max(open, TAIL + 1) // não dorme antes de conferir
        }
        if (final) hits = 0
    }

    /** O vocabulário completo também ouviu a palavra? Palavras curtas cabem dentro de outras: têm de ser a melhor hipótese. */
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

    /** Filtro de graves + ganho automático: sobe vozes distantes sem distorcer as próximas. */
    private class Gain {
        private var level = 400f
        private var last = 1f
        private var x1 = 0f
        private var y1 = 0f

        /** Devolve o volume original do bloco, sem graves. */
        fun apply(src: ShortArray, dst: ShortArray, n: Int): Float {
            val hp = FloatArray(n)
            var sum = 0.0
            for (i in 0 until n) {
                val x = src[i].toFloat()
                y1 = 0.96f * (y1 + x - x1) // corta abaixo de ~100 Hz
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
