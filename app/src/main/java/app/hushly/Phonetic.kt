package app.hushly

import java.text.Normalizer

/**
 * Chave fonética do português do Brasil: grafias que soam igual viram o mesmo texto.
 * "Felipe", "Phelipe" → "felipi"; "Rafael", "Rafaeu" → "rafaeu"; "Thaís", "Tais" → "tais".
 *
 * Serve para comparar o que o reconhecedor escreveu com a palavra-chave pelo som, e não pela letra:
 * o Whisper costuma errar a grafia de nomes mesmo quando ouve certo.
 */
object Phonetic {
    private const val VOWEL = "aeiouEO" // E e O: vogal final tônica ("zé", "vovó"), que não vira i/u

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
            .replace("k", "K").replace("que", "Ke").replace("qui", "Ki").replace("qu", "cu") // K e G: som forte
            .replace("gue", "Ge").replace("gui", "Gi")
        val o = StringBuilder()
        for (i in w.indices) {
            val c = w[i]
            val next = w.getOrNull(i + 1)
            val soft = next == 'e' || next == 'i' || next == 'E'
            when {
                c == 'h' -> {}                                         // h é mudo
                c == 'c' && soft -> o.append('s')                      // ce, ci → se, si
                c == 'c' -> o.append('k')
                c == 'g' && soft -> o.append('j')                      // ge, gi → je, ji
                c in "KGEO" -> o.append(c.lowercaseChar())
                c == 'z' && i > 0 -> o.append('s')
                c == 'x' && i > 0 && w[i - 1] == 'e' && next != null && next in VOWEL -> o.append('z') // exame
                c == 'l' && (next == null || next !in VOWEL) -> o.append('u') // Rafael → rafaeu
                c == 'm' && (next == null || next !in VOWEL) -> o.append('n') // nasal
                c == 'e' && next == null -> o.append('i')              // final átono: Felipe → felipi
                c == 'o' && next == null -> o.append('u')              // Paulo → paulu
                else -> o.append(c)
            }
        }
        // Não une e→i/o→u no meio da palavra: medido no tools/treino, isso quadruplicava os disparos falsos
        // ("ela abriu" ~ "Gabriel") e quase não ganhava acertos.
        w = o.toString()
        val out = StringBuilder()
        for (c in w) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }
}

/**
 * Grafias alternativas de uma palavra-chave, para a gramática do Vosk.
 * O Vosk só reconhece palavras do seu vocabulário e ignora as outras: se "Phelipe" não existe nele,
 * "felipe" ou "filipe" provavelmente existem. Inclui a original. No máximo [limit] formas.
 */
fun Phonetic.spellings(word: String, limit: Int = 12): List<String> {
    val base = word.lowercase().trim()
    val plain = java.text.Normalizer.normalize(base, java.text.Normalizer.Form.NFD).filter { it.code < 128 }
    // palavras curtas ("oi"): qualquer troca vira outra palavra comum ("ui", "oe"); só a original
    if (plain.replace(" ", "").length <= 3) return listOf(base, plain).distinct()
    val swaps = listOf(
        "ph" to "f", "th" to "t", "y" to "i", "w" to "u", "k" to "c", "ll" to "l", "nn" to "n", "tt" to "t",
        "ss" to "s", "z" to "s", "s" to "z", "i" to "e", "e" to "i", "u" to "o", "o" to "u", "h" to "",
    )
    val out = LinkedHashSet<String>()
    out += base
    out += plain
    var frontier = listOf(plain)
    repeat(2) {
        // troca uma ocorrência por vez: "felipe" → "filipe", "felipi"
        frontier = frontier.flatMap { f ->
            swaps.flatMap { (a, b) ->
                generateSequence(f.indexOf(a)) { i -> f.indexOf(a, i + 1).takeIf { it >= 0 } }
                    .takeWhile { it >= 0 }.map { i -> f.substring(0, i) + b + f.substring(i + a.length) }.toList()
            }
        }.distinct()
            .filter { it.isNotBlank() && it !in out }
            .sortedBy { Whisper.distance(Phonetic.key(it), Phonetic.key(plain)) } // primeiro as que soam igual
        out += frontier.take(limit)
    }
    // até uma letra de diferença no som: "felipe" → "filipe", mas não grafias que soam como outra palavra
    val k = Phonetic.key(plain)
    return out.filter { it == base || it == plain || Whisper.distance(Phonetic.key(it), k) <= 1 }.take(limit)
}
