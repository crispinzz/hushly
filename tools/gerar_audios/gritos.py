"""Simulates shouted calls: stretched vowel and/or higher-pitched voice. Usage: gritos.py <speech folder> <output>

Uses the isolated words: pos__<word>__<voice>90-0.wav and grito__x__*.wav (words that must NOT trigger).
"""
import os, sys, wave
import numpy as np
from distancia import R, noise, reverb

src, out = sys.argv[1:3]
os.makedirs(out, exist_ok=True)
# name: (stretched vowel, vowel duration in s, pitch factor)
KINDS = {
    "fim07": ("last", 0.7, 1.0), "fim15": ("last", 1.5, 1.0), "ini07": ("first", 0.7, 1.0), "ini15": ("first", 1.5, 1.0),
    "fimfino": ("last", 1.0, 1.35), "inifino": ("first", 1.0, 1.35), "fino": (None, 0, 1.5),
}
CONDS = {"perto": (3000, -12, 20), "longe": (250, 3, 20)}


def wsola(x, factor):
    """Changes the duration without changing the pitch."""
    n, hop, seek = 640, 320, 160
    w = np.hanning(n + 1)[:n]
    total = int(len(x) * factor)
    x = np.concatenate([np.zeros(seek), x, np.zeros(n * 2 + seek)])
    y = np.zeros(total + 2 * n)
    prev = seek
    for k in range(total // hop + 1):
        at = seek + int(k * hop / factor)
        if k:
            want = x[prev + hop : prev + hop + n]
            best = max(range(at - seek, at + seek, 4), key=lambda a: np.dot(want, x[a : a + n]) if a + n <= len(x) and len(want) == n else -1e30)
        else:
            best = at
        best = min(best, len(x) - n - hop - 1)
        y[k * hop : k * hop + n] += w * x[best : best + n]
        prev = best
    return y[:total]


def resample(x, factor):
    return np.interp(np.arange(0, len(x) - 1, factor), np.arange(len(x)), x)


def vowels(x):
    """Vowel centers: energy peaks in voiced stretches."""
    h = 160
    e = []
    for i in range(0, len(x) - 640, h):
        f = x[i : i + 640] - x[i : i + 640].mean()
        ac = np.correlate(f, f, "full")[639:]
        e.append(np.sqrt(ac[0] / 640) if ac[0] > 0 and ac[40:200].max() > 0.5 * ac[0] else 0)
    e = np.convolve(e, np.ones(5) / 5, "same")
    p = [i for i in range(len(e)) if e[i] > 0.15 * e.max() and e[i] == e[max(0, i - 6) : i + 7].max()]
    return [i * h + 320 for i in p]


def shout(x, which, secs, pitch):
    if which:
        v = vowels(x)
        c = v[0] if which == "first" else v[-1]
        a, b = max(0, c - 640), min(len(x), c + 640)
        mid = wsola(x[a:b], secs * R / (b - a))
        f = 80
        ramp = np.linspace(0, 1, f)
        mid[:f] = mid[:f] * ramp + x[a : a + f] * (1 - ramp)
        x = np.concatenate([x[:a], mid, x[b:]])
    if pitch != 1:
        x = wsola(resample(x, pitch), pitch)
    # human voices waver: light vibrato and a falling pitch at the end
    t = np.arange(len(x)) / R
    speed = 1 + 0.025 * np.sin(2 * np.pi * 5 * t) + 0.04 * (0.5 - t / t[-1])
    pos = np.cumsum(speed)
    x = np.interp(pos[pos < len(x) - 1], np.arange(len(x)), x)
    k = 3 * np.sqrt(np.mean(x**2))
    return k * np.tanh(x / k)  # slight saturation of the shout


count = 0
for f in sorted(os.listdir(src)):
    kind, word, ident = f[:-4].split("__")
    if not (kind == "grito" or (kind == "pos" and ident.endswith("90-0"))):
        continue
    with wave.open(os.path.join(src, f)) as w:
        x = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(float)
    loud = np.abs(x) > 300
    x = x[np.argmax(loud) : len(x) - np.argmax(loud[::-1])]
    for name, spec in KINDS.items():
        if kind == "grito" and name not in ("fim15", "inifino", "fino"):
            continue
        s = shout(x, *spec)
        for cond, (rms, echo, nz) in CONDS.items():
            y = reverb(s, echo)
            y *= rms / np.sqrt(np.mean(y[: len(s)] ** 2))
            y = np.concatenate([np.zeros(R), y, np.zeros(R)])
            y += noise(len(y), nz)
            label = "neg" if kind == "grito" else "pos"
            with wave.open(os.path.join(out, f"g_{name}_{cond}__{label}__{word}__{ident}.wav"), "wb") as w:
                w.setnchannels(1); w.setsampwidth(2); w.setframerate(R)
                w.writeframes(np.clip(np.round(y), -32767, 32767).astype(np.int16).tobytes())
            count += 1
print("shouts", count)
