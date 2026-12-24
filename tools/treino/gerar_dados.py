"""Generates the training and validation clips (voices, names and phrases kept separate between the two).

Usage: gerar_dados.py sintetizar|montar [valid] [treino]   (between the two steps: juiz.py)
Each folder holds the .wav files in the bench.py format and a manifest.jsonl with the exact text of each phrase.
Augmentation: distance (volume and echo), pink noise, background chatter, hum, speaking rate.
"""
import json
import os
import random
import subprocess
import sys
import tempfile
import unicodedata

import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

import textos as T

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "data")
R = 16000
rng = np.random.default_rng(11)
random.seed(11)

# same conditions as tools/gerar_audios/distancia.py, to compare with the README benchmark
CONDS = {"1perto": (1500, -12, 20), "2_3m": (250, 0, 20), "3_6m": (110, 5, 20), "4_10m": (60, 8, 20)}


def slug(s):
    s = "".join(c for c in unicodedata.normalize("NFD", s.lower()) if c.isalpha() and ord(c) < 128)
    return s or "x"


# ---------------- synthesis ----------------

_piper = {}


def piper(voice, text, speed):
    import sherpa_onnx
    if voice not in _piper:
        d = os.path.join(DATA, "vozes", f"vits-piper-pt_BR-{voice}")
        cfg = sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(
            vits=sherpa_onnx.OfflineTtsVitsModelConfig(
                model=os.path.join(d, f"pt_BR-{voice}.onnx"), tokens=os.path.join(d, "tokens.txt"),
                data_dir=os.path.join(d, "espeak-ng-data")),
            num_threads=4))
        _piper[voice] = sherpa_onnx.OfflineTts(cfg)
    a = _piper[voice].generate(text, sid=0, speed=speed)
    x = np.array(a.samples, np.float64)
    if len(x) == 0 or a.sample_rate <= 0:
        print("  no audio:", voice, repr(text), flush=True)
        return np.zeros(R // 2)
    if a.sample_rate != R:
        x = resample_poly(x, R, int(a.sample_rate))
    return x * 32767


def windows_batch(voice, items):
    """items: [(text, rate)] → list of signals."""
    tmp = tempfile.mkdtemp(dir=DATA)
    lines = []
    for i, (t, sp) in enumerate(items):
        lines.append(f"{t}\t{os.path.join(tmp, f'{i}.wav')}\t{sp}")
    lista = os.path.join(tmp, "lista.tsv")
    open(lista, "w", encoding="utf-8").write("\n".join(lines))
    subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    os.path.join(HERE, "falar_windows.ps1"), lista, voice], check=True)
    out = []
    for i in range(len(items)):
        x, r = sf.read(os.path.join(tmp, f"{i}.wav"), dtype="float64")
        if x.ndim > 1:
            x = x[:, 0]
        if r != R:
            x = resample_poly(x, R, r)
        out.append(x * 32767)
    return out


def synth_all(voice, items):
    kind, name = voice.split(":")
    if kind == "win":
        return windows_batch(name, items)
    return [piper(name, t, sp) for t, sp in items]


# ---------------- augmentation ----------------

def trim(x):
    loud = np.abs(x) > 300
    if not loud.any():
        return x
    return x[np.argmax(loud): len(x) - np.argmax(loud[::-1])]


def pink(n):
    f = np.fft.rfft(rng.standard_normal(n))
    f /= np.sqrt(np.maximum(np.fft.rfftfreq(n, 1 / R), 60))
    x = np.fft.irfft(f, n)
    return x / np.sqrt(np.mean(x ** 2))


def reverb(x, db, rt=0.5):
    n = int(rt * R)
    t = np.arange(n) / R
    h = rng.standard_normal(n) * np.exp(-6.9 * t / rt)
    h[: int(0.004 * R)] = 0
    h *= 10 ** (db / 20) / np.sqrt(np.sum(h ** 2))
    h[0] = 1
    m = len(x) + n
    return np.fft.irfft(np.fft.rfft(x, m) * np.fft.rfft(h, m), m)


_babble = []


def noise(n, kind):
    if kind == "rosa":
        return pink(n)
    if kind == "zumbido":
        t = np.arange(n) / R
        x = sum(np.sin(2 * np.pi * f * t + rng.uniform(0, 6)) / k for k, f in enumerate((60, 120, 180, 240), 1))
        x = x + 0.3 * pink(n)
        return x / np.sqrt(np.mean(x ** 2))
    # background chatter: several overlapping negative phrases, muffled
    x = np.zeros(n)
    for _ in range(3):
        b = _babble[rng.integers(len(_babble))]
        pos = rng.integers(-len(b) // 2, n)
        a, z = max(pos, 0), min(pos + len(b), n)
        if z > a:
            x[a:z] += b[a - pos: z - pos]
    x = reverb(x, 6)[:n] + 0.2 * pink(n)
    return x / max(np.sqrt(np.mean(x ** 2)), 1e-6)


def place(x, voice_rms, echo, noise_rms, nkind, rt=0.5):
    y = reverb(trim(x), echo, rt)
    y *= voice_rms / max(np.sqrt(np.mean(y[: len(trim(x))] ** 2)), 1e-6)
    y = np.concatenate([np.zeros(R), y, np.zeros(R)])
    y += noise(len(y), nkind) * noise_rms
    return np.clip(np.round(y), -32767, 32767).astype(np.int16)


def random_cond():
    """Random distance and environment (training): from close to ~8 m, dry to echoing rooms, several noises."""
    voice_rms = float(np.exp(rng.uniform(np.log(70), np.log(2500))))
    echo = float(rng.uniform(-14, 7))
    nk = random.choice(["rosa", "rosa", "conversa", "zumbido"])
    noise_rms = float(np.exp(rng.uniform(np.log(5), np.log(60))))
    return voice_rms, echo, noise_rms, nk, float(rng.uniform(0.3, 0.8))


# ---------------- assembly ----------------
# 1) sintetizar: generates the clean phrases in data/limpo/<split>/ and itens.jsonl   (run with .venv-tts)
# 2) juiz.py:    Whisper medium transcribes each clean phrase and approves only the intelligible ones (run with .venv)
# 3) montar:     applies distance, echo and noise to the approved ones only → data/<split>/   (any venv)


def plan_items(split):
    valid = split == "valid"
    names = T.NOMES_VALID if valid else T.NOMES_TREINO
    pos_t = T.POS_VALID if valid else T.POS_TREINO
    curtas = T.CURTAS_VALID if valid else T.CURTAS_TREINO
    negs = T.NEG_VALID if valid else T.NEG_TREINO
    items = []  # (text, rate, kind, word)
    for w in names:
        for tpl in pos_t:
            for sp in ([1.0] if valid else [0.85, 1.15]):
                items.append((tpl.format(w=w), sp, "pos", slug(w)))
    for c in curtas:
        for sp in ([1.0] if valid else [0.85, 1.0, 1.2]):
            items.append((c, sp, "pos", slug(c.split(",")[0].split(" ")[0])))
    for t in negs:
        for sp in ([1.0] if valid else [0.9, 1.1]):
            items.append((t, sp, "neg", "x"))
    return items


def sintetizar(split):
    voices = T.VOZES_VALID if split == "valid" else T.VOZES_TREINO
    d = os.path.join(DATA, "limpo", split)
    os.makedirs(d, exist_ok=True)
    out = open(os.path.join(d, "itens.jsonl"), "w", encoding="utf-8")
    for voice in voices:
        vname = voice.split(":")[1].split("-")[0].lower()
        items = plan_items(split)
        print(voice, len(items), "phrases", flush=True)
        audio = synth_all(voice, [(t, sp) for t, sp, _, _ in items])
        for i, ((text, sp, kind, word), x) in enumerate(zip(items, audio)):
            f = f"{vname}{int(sp * 100)}-{i}.wav"
            sf.write(os.path.join(d, f), np.clip(np.round(x), -32767, 32767).astype(np.int16), R, subtype="PCM_16")
            out.write(json.dumps({"file": f, "text": text, "kind": kind, "word": word, "voice": vname,
                                  "speed": sp}, ensure_ascii=False) + "\n")
    out.close()


def montar(split):
    valid = split == "valid"
    d = os.path.join(DATA, "limpo", split)
    rows = [json.loads(l) for l in open(os.path.join(d, "itens.jsonl"), encoding="utf-8")]
    judged = {json.loads(l)["file"]: json.loads(l) for l in open(os.path.join(d, "juiz.jsonl"), encoding="utf-8")}
    rows = [r for r in rows if judged.get(r["file"], {}).get("ok")]
    audio = {r["file"]: H_read(os.path.join(d, r["file"])) for r in rows}
    _babble.extend(trim(audio[r["file"]]) for r in rows if r["kind"] == "neg")
    out_dir = os.path.join(DATA, split)
    os.makedirs(out_dir, exist_ok=True)
    manifest = open(os.path.join(out_dir, "manifest.jsonl"), "w", encoding="utf-8")
    n = 0
    for i, r in enumerate(rows):
        x = audio[r["file"]]
        kind, word = r["kind"], r["word"]
        if valid:
            conds = [(c, *CONDS[c], "rosa", 0.5) for c in CONDS if kind == "pos" or c in ("1perto", "3_6m")]
        else:
            reps = 5 if word in T.CURTAS else 2
            conds = [("t", *random_cond()) for _ in range(reps)]
        for j, (cname, vr, echo, nr, nk, rt) in enumerate(conds):
            y = place(x, vr, echo, nr, nk, rt)
            fname = f"{cname}__{kind}__{word}__{r['voice']}{int(r['speed'] * 100)}-{i}_{j}.wav"
            sf.write(os.path.join(out_dir, fname), y, R, subtype="PCM_16")
            manifest.write(json.dumps({"file": fname, "text": r["text"]}, ensure_ascii=False) + "\n")
            n += 1
    if valid:
        # several minutes of continuous conversation per voice: measures false triggers per hour in running speech
        for vname in sorted({r["voice"] for r in rows}):
            neg = [trim(audio[r["file"]]) for r in rows if r["kind"] == "neg" and r["voice"] == vname]
            for cname in ("1perto", "3_6m"):
                vr, echo, nr = CONDS[cname]
                parts = []
                for _ in range(6):
                    for a in rng.permutation(len(neg)):
                        parts += [neg[a], np.zeros(int(R * rng.uniform(0.2, 0.8)))]
                x = np.concatenate(parts)
                y = reverb(x, echo)[: len(x)]
                y *= vr / np.sqrt(np.mean(y ** 2))
                y += pink(len(y)) * nr
                sf.write(os.path.join(out_dir, f"{cname}__conversa__x__{vname}-0.wav"),
                         np.clip(np.round(y), -32767, 32767).astype(np.int16), R, subtype="PCM_16")
                n += 1
    manifest.close()
    print(split, n, "files from", len(rows), "approved phrases")


def H_read(path):
    x, r = sf.read(path, dtype="float64")
    return x * 32767


if __name__ == "__main__":
    step, splits = sys.argv[1], sys.argv[2:] or ["valid", "treino"]
    for split in splits:
        {"sintetizar": sintetizar, "montar": montar}[step](split)
