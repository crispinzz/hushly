"""Compara regras de confirmação do Vosk sobre as suspeitas já anotadas (suspeitas.py), sem refazer o áudio.

Uso: avaliar.py <dev|teste>
"""
import json
import os
import sys
from collections import defaultdict
from functools import lru_cache

import hushly as H

L = lru_cache(None)(H.likeness)


def velha(w, t):
    """Semelhança da versão 1.1: aceitava qualquer palavra parecida a partir de 4 letras."""
    def sim(a, b):
        a, t, best = a.replace(" ", ""), b.split(), 0.0
        for i in range(len(t)):
            for k in range(1, w.count(" ") + 3):
                if i + k <= len(t):
                    x = "".join(t[i:i + k])
                    best = max(best, float(x == a) if len(a) <= 3 else 1 - H.distance(a, x) / max(len(a), len(x)))
        return best
    return max(sim(H.squash(w), H.squash(t)), sim(H.phonetic_key(w), H.phonetic_key(t)))


V = lru_cache(None)(velha)


def melhor(s, n=10, f=L):
    return max([f(s["word"], t) for t, _ in s["alts"][:n] if t.strip()], default=0)


def posicao(s, lim=0.72):
    return next((i for i, (t, _) in enumerate(s["alts"]) if L(s["word"], t) >= lim), 99)


def ruim(s):
    """O quanto a hipótese com a palavra perde para a melhor."""
    p = posicao(s)
    return 999 if p == 99 else s["alts"][0][1] - s["alts"][p][1]


def w(s):
    return L(s["word"], s["whisper"] or "")


REGRAS = {
    "1.1 (10 hipóteses, 0.6)": lambda s: melhor(s, f=V) >= 0.6,
    "nova semelhança 0.6": lambda s: melhor(s) >= 0.6,
    "nova semelhança 0.72": lambda s: melhor(s) >= 0.72,
    "0.72 nas 5 primeiras": lambda s: posicao(s) < 5,
    "0.72 nas 3 primeiras": lambda s: posicao(s) < 3,
    "0.72 na primeira": lambda s: posicao(s) < 1,
    "só Whisper 0.72": lambda s: w(s) >= 0.72,
    "só Whisper 0.5": lambda s: w(s) >= 0.5,
    "primeira ou Whisper": lambda s: posicao(s) < 1 or w(s) >= 0.72,
    "3 primeiras ou Whisper": lambda s: posicao(s) < 3 or w(s) >= 0.72,
    "primeira ou (10 e Whisper 0.4)": lambda s: posicao(s) < 1 or (posicao(s) < 10 and w(s) >= 0.4),
}


def mostra(r, regras):
    conds = sorted({(x["tipo"], x["cond"]) for x in r}, key=lambda t: (t[0] != "pos", t[1]))
    print("regra".ljust(34), " ".join(f"{t[0][0]}:{t[1]}".rjust(16) for t in conds), "pos nome/curta   falsos/h")
    for nome, f in regras.items():
        c = defaultdict(lambda: [0, 0])
        fal = seg = 0
        for x in r:
            n = sum(bool(f(s)) for s in x["sus"])
            k = c[x["tipo"], x["cond"]]
            k[0] += n > 0
            k[1] += 1
            if x["tipo"] == "pos":
                k = c["curta" if len(x["words"][0]) <= 3 else "nome"]
                k[0] += n > 0
                k[1] += 1
            else:
                fal += n
                seg += x["secs"]
        print(nome.ljust(34), " ".join(f"{c[t][0]}/{c[t][1]}".rjust(16) for t in conds), c["nome"], c["curta"], f"{fal} = {fal / seg * 3600:.0f}/h de {seg / 60:.0f} min")


if __name__ == "__main__":
    mostra(json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "cache", f"suspeitas_{sys.argv[1]}.json"), encoding="utf-8")), REGRAS)
