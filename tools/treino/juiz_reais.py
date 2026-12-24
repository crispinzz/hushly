"""Checks the real recordings: Whisper medium (PC only) transcribes each one.

Writes to data/gravacoes/juiz.json what it heard and whether it matches the requested text. Deletes nothing:
a recording that does not match is only left out of validation and listed for you to decide.
"""
import json
import os

import soundfile as sf
import torch
import whisper

import hushly as H

HERE = os.path.dirname(os.path.abspath(__file__))
G = os.path.join(HERE, "data", "gravacoes")

torch.set_num_threads(os.cpu_count() or 8)
db = json.load(open(os.path.join(G, "gravacoes.json"), encoding="utf-8"))
model = whisper.load_model("medium", device="cpu")
out = {}
for k, v in db["falas"].items():
    x, _ = sf.read(os.path.join(G, k + ".wav"), dtype="float32")
    heard = model.transcribe(x, language="pt", fp16=False, temperature=0.0,
                             condition_on_previous_text=False)["text"].strip()
    a, b = H.squash(v["texto"]).split(), H.squash(heard).split()
    score = 1 - H.distance(a, b) / max(len(a), 1)
    out[k] = {"heard": heard, "score": round(score, 2)}
    print(f"{score:5.2f}  {k:20} {v['texto'][:40]:40} | {heard}", flush=True)
json.dump(out, open(os.path.join(G, "juiz.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
