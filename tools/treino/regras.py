"""Mede só o Vosk com várias regras (HOLD, semelhança mínima, igualdade exata para palavras curtas).

Uso: regras.py <pasta> '<cfg json>' ['<cfg json>' ...]   → acertos (nomes e curtas) e falsos por hora de cada regra
"""
import json
import os
import sys

import bench as B
import hushly as H

if __name__ == "__main__":
    pasta = sys.argv[1]
    for c in sys.argv[2:]:
        res, pw = B.transcribe(pasta, json.loads(c), enc="nenhum", workers=int(os.environ.get("W", 4)))
        ac, falsos, seg = {}, {}, 0.0
        for nome, r in res.items():
            m = B.parse(nome)
            if m["kind"] == "pos":
                a = ac.setdefault("curta" if len(m["word"]) <= H.SHORT else "nome", [0, 0])
                a[0] += bool(r["vosk"])
                a[1] += 1
            else:
                seg += r["secs"]
                for w in r["vosk"]:
                    falsos[w] = falsos.get(w, 0) + 1
        print(c, "|", " ".join(f"{k} {a}/{n}" for k, (a, n) in sorted(ac.items())),
              f"| falsos {falsos} = {sum(falsos.values()) / seg * 3600:.0f}/h em {seg / 60:.1f} min", flush=True)
