"""Quality judge: Whisper medium (PC only, not shipped in the app) transcribes each CLEAN synthetic phrase.

Call (pos): approved if medium hears the keyword AND the whole phrase (≥ 70% of the words).
Conversation (neg): approved if medium gets most words right and hears none of the possible names.
A clean phrase that even medium cannot understand is garbled synthetic speech: it stays out of training and validation.

Usage: juiz.py valid treino    → data/limpo/<split>/juiz.jsonl
"""
import json
import os
import sys
import time

import numpy as np
import soundfile as sf
import torch
import whisper

import hushly as H
import textos as T

HERE = os.path.dirname(os.path.abspath(__file__))
TODOS = [H.squash(w) for w in T.NOMES_TREINO + T.NOMES_VALID]


def words_ok(target, heard):
    a, b = H.squash(target).split(), H.squash(heard).split()
    if not a:
        return False
    return 1 - H.distance(a, b) / len(a) >= 0.7


def main():
    torch.set_num_threads(os.cpu_count() or 8)
    model = whisper.load_model("medium", device="cpu")
    for split in sys.argv[1:] or ["valid", "treino"]:
        d = os.path.join(HERE, "data", "limpo", split)
        rows = [json.loads(l) for l in open(os.path.join(d, "itens.jsonl"), encoding="utf-8")]
        out = open(os.path.join(d, "juiz.jsonl"), "w", encoding="utf-8")
        t0, ok_n = time.time(), 0
        for i, r in enumerate(rows):
            x, _ = sf.read(os.path.join(d, r["file"]), dtype="float32")
            heard = model.transcribe(x, language="pt", fp16=False, temperature=0.0,
                                     condition_on_previous_text=False)["text"].strip()
            if r["kind"] == "pos":
                # the whole phrase must be understood, not just the name (medium sometimes makes up the rest)
                ok = H.likeness(r["word"], heard, True) >= 0.8 and words_ok(r["text"], heard)
            else:
                ok = words_ok(r["text"], heard) and not any(H.likeness(w, heard, True) >= 0.8 for w in TODOS)
            ok_n += ok
            out.write(json.dumps({"file": r["file"], "ok": bool(ok), "heard": heard}, ensure_ascii=False) + "\n")
            out.flush()
            if i % 20 == 0:
                print(f"{split}: {i}/{len(rows)} approved {ok_n} ({time.time() - t0:.0f} s)", flush=True)
        out.close()
        print(f"{split}: {ok_n}/{len(rows)} approved")


if __name__ == "__main__":
    main()
