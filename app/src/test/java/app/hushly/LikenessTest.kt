package app.hushly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

private val lexicon by lazy { Lexicon { File("src/main/assets/vocabulario.txt").inputStream() } }

class LikenessTest {
    @Before fun carregar() { Whisper.lexicon = lexicon }

    private val SIMILAR = 0.72f

    @Test fun grafiasQueSoamIgual() {
        assertEquals(Phonetic.key("Felipe"), Phonetic.key("Phelipe"))
        assertTrue(Phonetic.key("Felipe") != Phonetic.key("ela abriu"))
        assertEquals(Phonetic.key("Rafael"), Phonetic.key("rafaeu"))
        assertEquals(Phonetic.key("Thaís"), Phonetic.key("tais"))
        assertEquals(Phonetic.key("Conceição"), Phonetic.key("consseisao"))
        assertEquals(Phonetic.key("Kauã"), Phonetic.key("cauã"))
    }

    @Test fun chamadosReconhecidos() {
        for ((w, t) in listOf("Felipe" to "ô filipe vem cá", "Rafael" to "rafaeu", "Thaís" to "ei tais",
            "Felipe" to "o Felipe disse que", "Gabriel" to "gabrieu"))
            assertTrue("$w em '$t'", Whisper.likeness(w, t) >= SIMILAR)
    }

    @Test fun naoConfundeOutrasPalavras() {
        for ((w, t) in listOf("Felipe" to "vamos almoçar agora", "Rafael" to "o carro está na garagem",
            "Thaís" to "que dia é hoje", "Gabriel" to "liga a televisão"))
            assertTrue("$w em '$t'", Whisper.likeness(w, t) < SIMILAR)
    }

    @Test fun palavraCurtaSoIgual() {
        for (t in listOf("Oi!", "Oiii, tudo bem?", "ele disse oi")) assertTrue(t, Whisper.likeness("oi", t) == 1f)
        for (t in listOf("foi ontem", "dois", "boi", "ei", "depois")) assertTrue(t, Whisper.likeness("oi", t) < 0.6f)
    }

    /** Disparos falsos encontrados na medição de 24/12/2026. */
    @Test fun palavraParecidaNaoEChamado() {
        for ((w, t) in listOf("Zé" to "que você se vai", "Thaís" to "mais tarde os pais", "Pedro" to "a pedra caiu",
            "Caio" to "eu saio", "Gabriel" to "ela abriu a porta", "Felipe" to "feliz natal", "oi" to "coitado"))
            assertTrue("$w em '$t'", Whisper.likeness(w, t) < SIMILAR)
        for ((w, t) in listOf("Zé" to "Ô Zé, vem cá", "José" to "José, vem", "joao" to "João!", "mae" to "mãe", "Gabriel" to "gabrieu"))
            assertTrue("$w em '$t'", Whisper.likeness(w, t) >= SIMILAR)
    }

    /** Casos gerados por tools/treino/paridade.py: o Python que mede e o Kotlin do app têm de concordar. */
    @Test fun igualAoPython() {
        val linhas = javaClass.getResourceAsStream("/paridade.tsv")!!.bufferedReader(Charsets.UTF_8).readLines()
        assertTrue(linhas.size > 100)
        for (l in linhas) {
            val p = l.split("\t")
            if (p[0] == "L") assertEquals(l, p[3].toFloat(), Whisper.likeness(p[1], p[2]), 0.0001f)
            else assertEquals(l, p[2].split("|").filter { it.isNotEmpty() }, lexicon.spellings(listOf(p[1]))[p[1]])
        }
    }
}

class SpellingsTest {
    /** O Vosk é surdo para grafias fora do vocabulário dele. */
    @Test fun soGrafiasQueOVoskConhece() {
        val v = lexicon.spellings(listOf("Felipe", "joao", "mae", "oi", "Kauã", "ana clara"))
        assertEquals(listOf("felipe", "filipe"), v["Felipe"])
        assertEquals(listOf("joão"), v["joao"])
        assertEquals(listOf("mãe"), v["mae"])
        assertEquals(listOf("oi"), v["oi"])
        assertEquals(emptyList<String>(), v["Kauã"])
        assertEquals("ana clara", v["ana clara"]!!.first())
    }
}
