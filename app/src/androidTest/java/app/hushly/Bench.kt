package app.hushly

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Measures hits and false triggers of the engines the app uses: Vosk, with Whisper as the tie-breaker. The clips come from tools/gerar_audios and live in androidTest/assets/bench.
 * Run: adb shell am instrument -w [-e step 10] [-e whisper all] app.hushly.test/app.hushly.Bench
 * "step 10" uses one clip out of ten; "whisper all" also transcribes all speech, as on a fast phone.
 */
class Bench : Instrumentation() {
    private var step = 1
    private var everything = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        step = arguments?.getString("step")?.toInt() ?: 1
        everything = arguments?.getString("whisper") == "all"
        start()
    }

    override fun onStart() {
        val out = StringBuilder("\n")
        try {
            val lexicon = Lexicon(targetContext.assets).also { Whisper.lexicon = it }
            Engine.init(targetContext) // copies the Vosk model to disk the first time
            while (!Engine.loaded) Thread.sleep(200)
            val vosk = Engine.vosk!!
            val threads = 2
            // one Whisper per thread
            val asrs = ThreadLocal.withInitial { Whisper.whisper(targetContext.assets) }
            val names = context.assets.list("bench")!!.map { it.removeSuffix(".wav") }.sorted().filterIndexed { i, _ -> i % step == 0 }
            val all = names.filter { "__pos__" in it }.map { it.split("__")[2] }.distinct()
            val t0 = SystemClock.elapsedRealtime()
            val pool = Executors.newFixedThreadPool(threads)
            val results = pool.invokeAll(names.map { name ->
                Callable {
                    val (_, kind, word) = name.split("__")
                    val b = context.assets.open("bench/$name.wav").use { it.readBytes() }
                    val pcm = ShortArray((b.size - 44) / 2)
                    ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
                    val words = if (kind == "pos") listOf(word) else all
                    var hit = false
                    val heard = StringBuilder()
                    val alias = lexicon.spellings(words).flatMap { (w, forms) -> forms.map { it to w } }.toMap()
                    Whisper(targetContext.assets, asrs.get()!!, { words }, { t, w -> heard.append(t).append(" | "); if (w != null) hit = true }, sync = true).use { d ->
                        d.onDemand = !everything
                        Spotter(vosk, alias) { w, window -> d.check(w, window) }.use { v ->
                            for (i in 0..pcm.size - 640 step 640) {
                                val block = pcm.copyOfRange(i, i + 640)
                                if (v.process(block, 640) != null) hit = true
                                d.process(block, 640)
                            }
                        }
                        if (everything) d.flush()
                    }
                    if (hit == (kind == "neg") || name.startsWith("g_")) android.util.Log.i("FoneBench", "$name ${if (hit) "TRIGGERED" else "-"} : $heard")
                    hit
                }
            }).map { it.get() }
            pool.shutdown()
            names.zip(results).groupBy { (n, _) -> n.split("__").let { "${it[1]} ${it[0]}" } }.toSortedMap()
                .forEach { (k, v) -> out.append(k.padEnd(22)).append("${v.count { it.second }}/${v.size}\n") }
            out.append("time: ${(SystemClock.elapsedRealtime() - t0) / 1000} s\n")
        } catch (e: Throwable) {
            out.append(android.util.Log.getStackTraceString(e))
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("stream", out.toString()) })
    }
}
