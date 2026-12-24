package app.hushly

import android.media.audiofx.Visualizer
import android.util.Log
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Com música no alto-falante, o cancelador de eco do Android deixa uma sobra que ainda dá para entender.
 * Este filtro mede o quanto o celular está tocando e quanto disso costuma chegar ao microfone, e só deixa
 * passar o que se destaca dessa sobra: alguém falando perto. O resto vira silêncio.
 *
 * O som sai com 240 ms de atraso, para o começo da palavra não ser cortado. Usar em uma única thread.
 */
class EchoGate(private val margin: Float = MARGIN) : AutoCloseable {
    companion object {
        private const val MARGIN = 10f    // dB acima da sobra esperada
        private const val DELAY = 6       // blocos de 40 ms
        private const val HOLD = 20       // blocos abertos depois do último destaque
        private const val HISTORY = 250   // 10 s
        private const val WARMUP = 25     // 1 s fechado, até conhecer a sobra
        private const val QUIET = -70f    // dB: abaixo disso o celular não está tocando nada
    }

    private val player: Visualizer? = try {
        Visualizer(0).apply {
            measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
            enabled = true
        }
    } catch (e: RuntimeException) {
        Log.w("Fone", "sem medição do que toca", e) // o filtro segue, comparando só com o próprio microfone
        null
    }
    private val measure = Visualizer.MeasurementPeakRms()

    private val queue = ArrayDeque<ShortArray>()
    private val played = FloatArray(12) { -96f } // meio segundo: cobre o atraso do alto-falante ao microfone
    private val leaks = FloatArray(HISTORY)
    private var count = 0
    private var blocks = 0
    private var usual = 0f
    private var hold = 0
    private val log = StringBuilder()

    /** Troca o conteúdo de [buf] pelo som filtrado. */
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

    /** Volume do que o celular toca, em dB, ou 0 se não der para medir. */
    private fun playing(): Float {
        val p = player ?: return 0f
        val ok = try { p.getMeasurementPeakRms(measure) == Visualizer.SUCCESS } catch (e: IllegalStateException) { false }
        return if (ok) measure.mRms / 100f else 0f
    }

    /** O microfone ([mic], dB) ouve mais do que a música ([out], dB) explica? */
    internal fun pass(mic: Float, out: Float): Boolean {
        played[blocks % played.size] = out
        blocks++
        val ref = played.max()
        log.append("${mic.toInt()}/${out.toInt()} ")
        if (blocks % 25 == 0) { Log.d("FoneNivel", "$log usual=$usual hold=$hold"); log.clear() }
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
