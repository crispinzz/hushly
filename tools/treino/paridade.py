"""Generates app/src/test/resources/paridade.tsv, which LikenessTest.kt checks against the Kotlin code.

Run it after changing the text rules in hushly.py: paridade.py
"""
import os

import hushly as H

PALAVRAS = ["oi", "ei", "Felipe", "Phelipe", "Gabriel", "crispim", "Thaís", "Rafael", "João", "Conceição", "Kauã", "ana clara", "Guilherme",
            "Zé", "José", "joao", "mãe", "Pedro", "Caio", "Miguel", "Kelly", "Vovó"]
TEXTOS = ["Oi!", "Oiii, tudo bem?", "Foi ontem que ele chegou.", "dois", "Ei, você!", "Ô filipe, vem cá.", "Ela abriu a janela do quarto.",
          "O Gabrieu disse que vem.", "Crispinho!", "Cri-spin!", "rafaeu", "ei tais", "O João saiu", "conseisao", "Cauã", "Ana Clara, vem",
          "guilerme", "", "123", "que você se vai", "Ô Zé, vem cá", "a pedra caiu", "mais tarde os pais", "o migel", "Kely!", "José, vem", "a vovó", "guerra"]
out = os.path.join(H.ROOT, "app", "src", "test", "resources")
os.makedirs(out, exist_ok=True)
with open(os.path.join(out, "paridade.tsv"), "w", encoding="utf-8", newline="\n") as f:
    for w in PALAVRAS:
        f.write("G\t" + w + "\t" + "|".join(H.spellings(w)) + "\n")
        for t in TEXTOS:
            f.write(f"L\t{w}\t{t}\t{H.likeness(w, t):.6f}\n")
