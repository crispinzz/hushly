package app.hushly

import android.content.res.AssetManager
import java.io.InputStream

/**
 * As 99 mil palavras que o Vosk conhece, com a chave fonética de cada uma (gerado por tools/treino/vocabulario.py).
 *
 * O Vosk é surdo para o que não está aqui: "joao" sem acento não existe, "joão" sim. Também serve para saber se o que
 * foi ouvido já é outra palavra do português. Guarda só um número por palavra (400 KB), para caber em celular fraco.
 */
class Lexicon(private val open: () -> InputStream) {
    constructor(assets: AssetManager) : this({ assets.open("vocabulario.txt") })

    private val known: IntArray

    init {
        var a = IntArray(100_000)
        var n = 0
        each { _, w ->
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = Whisper.squash(w).hashCode()
        }
        known = a.copyOf(n).apply { sort() }
    }

    private inline fun each(f: (key: String, word: String) -> Unit) = open().bufferedReader(Charsets.UTF_8).useLines { ls ->
        for (l in ls) {
            val t = l.indexOf('\t')
            if (t > 0) f(l.substring(0, t), l.substring(t + 1))
        }
    }

    /** [squashed] é uma palavra do português, já sem acentos (ver [Whisper.squash])? */
    operator fun contains(squashed: String) = known.binarySearch(squashed.hashCode()) >= 0

    /**
     * Grafias que o Vosk conhece e que soam como cada palavra-chave: "joao" → "joão", "Felipe" → "felipe", "filipe".
     * Vazio se ele não conhece nenhuma ("Kauã"): aí só o Whisper ouve. Percorre o arquivo uma vez para todas.
     */
    fun spellings(words: List<String>, limit: Int = 6): Map<String, List<String>> {
        class Part(token: String) {
            val squashed = Whisper.squash(token)
            val key = Phonetic.key(token)
            val same = ArrayList<String>()
            val sound = ArrayList<String>()
            val near = ArrayList<String>()
        }

        val parts = words.associateWith { w -> w.lowercase().split(' ').filter { it.isNotEmpty() }.map { Part(it) } }
        val all = parts.values.flatten()
        each { k, w ->
            for (p in all) {
                if (k.isEmpty() || p.key.isEmpty() || fold(k[0]) != fold(p.key[0])) continue
                val short = p.squashed.length <= Whisper.SHORT
                when {
                    if (short) Whisper.squash(w) == p.squashed else k == p.key ->
                        (if (Whisper.squash(w) == p.squashed) p.same else p.sound) += w
                    p.squashed.length > Whisper.MEDIUM && sameFold(k, p.key) -> p.near += w
                }
            }
        }
        return parts.mapValues { (_, ps) ->
            val forms = ps.map { (it.same + it.sound + it.near).take(limit) }
            when {
                forms.isEmpty() || forms.any { it.isEmpty() } -> emptyList()
                forms.size == 1 -> forms[0]
                // nome composto: troca uma parte por vez
                else -> (listOf(forms.joinToString(" ") { it[0] }) + forms.flatMapIndexed { n, f ->
                    f.drop(1).map { x -> forms.mapIndexed { m, g -> if (m == n) x else g[0] }.joinToString(" ") }
                }).take(limit)
            }
        }
    }

    /** No meio da palavra, "e"/"i" e "o"/"u" se confundem: Felipe, Filipe. */
    private fun fold(c: Char) = when (c) { 'e' -> 'i'; 'o' -> 'u'; else -> c }

    private fun sameFold(a: String, b: String) = a.length == b.length && a.indices.all { fold(a[it]) == fold(b[it]) }
}
