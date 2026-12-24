"""Compares Vosk confirmation rules on the suspicions already logged by suspeitas.py, without processing the audio again.

Usage: avaliar.py <dev|teste>
"""
import json
import os
import sys
from collections import defaultdict
from functools import lru_cache

import hushly as H

L = lru_cache(None)(H.likeness)


def velha(w, t):
    """Likeness in version 1.1: accepted any similar word from 4 letters up."""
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
    """How far the hypothesis with the word is behind the best one."""
    p = posicao(s)
    return 999 if p == 99 else s["alts"][0][1] - s["alts"][p][1]


def w(s):
    return L(s["word"], s["whisper"] or "")


REGRAS = {
    "1.1 (10 hypotheses, 0.6)": lambda s: melhor(s, f=V) >= 0.6,
    "new likeness 0.6": lambda s: melhor(s) >= 0.6,
    "new likeness 0.72": lambda s: melhor(s) >= 0.72,
    "0.72 in the top 5": lambda s: posicao(s) < 5,
    "0.72 in the top 3": lambda s: posicao(s) < 3,
    "0.72 in the first": lambda s: posicao(s) < 1,
    "Whisper only 0.72": lambda s: w(s) >= 0.72,
    "Whisper only 0.5": lambda s: w(s) >= 0.5,
    "first or Whisper": lambda s: posicao(s) < 1 or w(s) >= 0.72,
    "top 3 or Whisper": lambda s: posicao(s) < 3 or w(s) >= 0.72,
    "first or (10 and Whisper 0.4)": lambda s: posicao(s) < 1 or (posicao(s) < 10 and w(s) >= 0.4),
}


def mostra(r, regras):
    conds = sorted({(x["tipo"], x["cond"]) for x in r}, key=lambda t: (t[0] != "pos", t[1]))
    print("rule".ljust(34), " ".join(f"{t[0][0]}:{t[1]}".rjust(16) for t in conds), "pos name/short   false/h")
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
        print(nome.ljust(34), " ".join(f"{c[t][0]}/{c[t][1]}".rjust(16) for t in conds), c["nome"], c["curta"], f"{fal} = {fal / seg * 3600:.0f}/h over {seg / 60:.0f} min")


if __name__ == "__main__":
    mostra(json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "cache", f"suspeitas_{sys.argv[1]}.json"), encoding="utf-8")), REGRAS)
