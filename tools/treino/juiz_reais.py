"""Confere as gravações reais: o Whisper medium (só no PC) transcreve cada uma.

Marca em data/gravacoes/juiz.json o que ele ouviu e se bate com o texto pedido. Não apaga nada:
uma gravação que não bate só fica fora da validação e é listada para você decidir.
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
