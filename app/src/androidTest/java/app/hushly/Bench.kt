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
 * Mede acertos e disparos falsos do Whisper. Os áudios vêm de tools/gerar_audios e ficam em androidTest/assets/bench.
 * Rodar: adb shell am instrument -w app.hushly.test/app.hushly.Bench
 */
class Bench : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val out = StringBuilder("\n")
        try {
            Whisper.lexicon = Lexicon(targetContext.assets)
            val threads = 2
            // um Whisper por thread
            val asrs = ThreadLocal.withInitial { Whisper.whisper(targetContext.assets) }
            val names = context.assets.list("bench")!!.map { it.removeSuffix(".wav") }.sorted()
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
                    Whisper(targetContext.assets, asrs.get()!!, { words }, { t, w -> heard.append(t).append(" | "); if (w != null) hit = true }, sync = true).use { d ->
                        for (i in 0..pcm.size - 640 step 640) d.process(pcm.copyOfRange(i, i + 640), 640)
                        d.flush()
                    }
                    if (hit == (kind == "neg") || name.startsWith("g_")) android.util.Log.i("FoneBench", "$name ${if (hit) "DISPAROU" else "-"} : $heard")
                    hit
                }
            }).map { it.get() }
            pool.shutdown()
            names.zip(results).groupBy { (n, _) -> n.split("__").let { "${it[1]} ${it[0]}" } }.toSortedMap()
                .forEach { (k, v) -> out.append(k.padEnd(22)).append("${v.count { it.second }}/${v.size}\n") }
            out.append("tempo: ${(SystemClock.elapsedRealtime() - t0) / 1000} s\n")
        } catch (e: Throwable) {
            out.append(android.util.Log.getStackTraceString(e))
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("stream", out.toString()) })
    }
}
