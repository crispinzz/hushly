"""Extrai do modelo do Vosk as palavras que ele conhece, para o app só pedir grafias que existem.

Uso: vocabulario.py   → app/src/main/assets/vocabulario.txt (chave fonética <tab> palavra)
"""
import os
import struct

import hushly as H

MAGIC = struct.pack("<i", 2125658996)  # tabela de símbolos do OpenFst


def tabela(path):
    b = open(path, "rb").read()
    melhor = []
    i = b.find(MAGIC)
    while i >= 0:
        try:
            p = i + 4
            n = struct.unpack_from("<i", b, p)[0]
            p += 4 + n + 8
            size = struct.unpack_from("<q", b, p)[0]
            p += 8
            out = []
            for _ in range(size):
                n = struct.unpack_from("<i", b, p)[0]
                out.append(b[p + 4:p + 4 + n].decode("utf-8"))
                p += 4 + n + 8
            if len(out) > len(melhor):
                melhor = out
        except (struct.error, UnicodeDecodeError):
            pass
        i = b.find(MAGIC, i + 4)
    return melhor


if __name__ == "__main__":
    w = []
    for f in ("Gr.fst", "HCLr.fst"):
        t = tabela(os.path.join(H.ASSETS, "model-pt", f))
        print(f, len(t), t[:5])
        w = max(w, t, key=len)
    w = sorted({x for x in w if x and x[0] not in "<[#" and all(c.isalpha() for c in x)})
    with open(os.path.join(H.ASSETS, "vocabulario.txt"), "w", encoding="utf-8", newline="\n") as f:
        for x in w:
            f.write(f"{H.phonetic_key(x)}\t{x}\n")
    print(len(w), "palavras")
