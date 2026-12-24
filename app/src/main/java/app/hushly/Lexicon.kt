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
}
