"""Simulates distance: weaker voice, more room echo and background noise. Usage: distancia.py <speech folder> <output>"""
import os, sys, wave
import numpy as np

rng = np.random.default_rng(7)
R = 16000
# name: (voice level, echo relative to the direct voice in dB, noise level)
CONDS = {"1perto": (1500, -12, 20), "2_3m": (250, 0, 20), "3_6m": (110, 5, 20), "4_10m": (60, 8, 20)}


def noise(n, rms):
    f = np.fft.rfft(rng.standard_normal(n))
    f /= np.sqrt(np.maximum(np.fft.rfftfreq(n, 1 / R), 60))  # pink noise
    x = np.fft.irfft(f, n)
    return x * rms / np.sqrt(np.mean(x**2))


def reverb(x, db):
    n = int(0.5 * R)
    t = np.arange(n) / R
    h = rng.standard_normal(n) * np.exp(-6.9 * t / 0.5)  # RT60 = 0.5 s
    h[: int(0.004 * R)] = 0
    h *= 10 ** (db / 20) / np.sqrt(np.sum(h**2))
    h[0] = 1
    m = len(x) + n
    return np.fft.irfft(np.fft.rfft(x, m) * np.fft.rfft(h, m), m)


if __name__ == "__main__":
    src, out = sys.argv[1:3]
    os.makedirs(out, exist_ok=True)
    count = 0
    for f in sorted(os.listdir(src)):
        if f.startswith("grito"):
            continue
        with wave.open(os.path.join(src, f)) as w:
            assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (R, 1, 2), (f, w.getparams())
            x = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(float)
        loud = np.abs(x) > 300
        x = x[np.argmax(loud) : len(x) - np.argmax(loud[::-1])]
        for name, (rms, echo, nz) in CONDS.items():
            if f.startswith("neg") and name in ("2_3m", "4_10m"):
                continue
            y = reverb(x, echo)
            y *= rms / np.sqrt(np.mean(y[: len(x)] ** 2))
            y = np.concatenate([np.zeros(R), y, np.zeros(R)])
            y += noise(len(y), nz)
            with wave.open(os.path.join(out, f"{name}__{f}"), "wb") as w:
                w.setnchannels(1); w.setsampwidth(2); w.setframerate(R)
                w.writeframes(np.clip(np.round(y), -32767, 32767).astype(np.int16).tobytes())
            count += 1
    print("generated", count)
