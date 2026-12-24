package app.hushly

import java.text.Normalizer

/**
 * Phonetic key for Brazilian Portuguese: spellings that sound the same become the same text.
 * "Felipe", "Phelipe" → "felipi"; "Rafael", "Rafaeu" → "rafaeu"; "Thaís", "Tais" → "tais".
 *
 * Used to compare what the recognizer wrote with the keyword by sound rather than by letter:
 * Whisper often misspells names even when it hears them right.
 */
object Phonetic {
    private const val VOWEL = "aeiouEO" // E and O: stressed final vowel ("zé", "vovó"), which does not become i/u

    fun key(s: String): String {
        val low = s.lowercase().replace('ç', 's').filter { it.isLetter() || it == ' ' }.split(' ').joinToString(" ") { w ->
            when (w.lastOrNull()) {
                'é', 'ê' -> w.dropLast(1) + 'E'
                'ó', 'ô' -> w.dropLast(1) + 'O'
                else -> w
            }
        }
        val plain = Normalizer.normalize(low, Normalizer.Form.NFD)
            .filter { it.isLetter() && it.code < 128 || it == ' ' }
        return plain.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { word(it) }
    }

    private fun word(w0: String): String {
        var w = w0
            .replace("ph", "f").replace("th", "t").replace("sch", "x")
            .replace("ch", "x").replace("sh", "x")
            .replace("lh", "li").replace("nh", "ni")
            .replace('y', 'i').replace('w', 'u')
            .replace("k", "K").replace("que", "Ke").replace("qui", "Ki").replace("qu", "cu") // K and G: hard sound
            .replace("gue", "Ge").replace("gui", "Gi")
        val o = StringBuilder()
        for (i in w.indices) {
            val c = w[i]
            val next = w.getOrNull(i + 1)
            val soft = next == 'e' || next == 'i' || next == 'E'
            when {
                c == 'h' -> {}                                         // h is silent
                c == 'c' && soft -> o.append('s')                      // ce, ci → se, si
                c == 'c' -> o.append('k')
                c == 'g' && soft -> o.append('j')                      // ge, gi → je, ji
                c in "KGEO" -> o.append(c.lowercaseChar())
                c == 'z' && i > 0 -> o.append('s')
                c == 'x' && i > 0 && w[i - 1] == 'e' && next != null && next in VOWEL -> o.append('z') // exame
                c == 'l' && (next == null || next !in VOWEL) -> o.append('u') // Rafael → rafaeu
                c == 'm' && (next == null || next !in VOWEL) -> o.append('n') // nasal
                c == 'e' && next == null -> o.append('i')              // unstressed ending: Felipe → felipi
                c == 'o' && next == null -> o.append('u')              // Paulo → paulu
                else -> o.append(c)
            }
        }
        // Does not merge e→i/o→u inside a word: measured in tools/treino, that quadrupled false triggers
        // ("ela abriu" ~ "Gabriel") and gained almost no hits.
        w = o.toString()
        val out = StringBuilder()
        for (c in w) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }
}
