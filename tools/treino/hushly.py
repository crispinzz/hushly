"""Python replica of what the app does with the audio (Whisper.kt, Spotter.kt, Phonetic.kt).

Used to measure and calibrate on the PC, without a phone. Keep it in sync with the Kotlin code:
from this file, paridade.py generates the cases that LikenessTest.kt checks in Kotlin.
"""
import json
import os
import unicodedata

import numpy as np

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")
RATE = 16000
BLOCK = 640  # 40 ms, like ListenService

# ---------------- text ----------------

VOWEL = "aeiouEO"  # E and O: stressed final vowel ("zé", "vovó"), which does not become i/u


def _nfd_ascii(s):
    return "".join(c for c in unicodedata.normalize("NFD", s) if (c.isalpha() and ord(c) < 128) or c == " ")


def squash(s):
    plain = _nfd_ascii(s.lower())
    out = []
    for c in plain:
        if not out or out[-1] != c or c == " ":
            out.append(c)
    return "".join(out)


def _word_key(w):
    for a, b in [("ph", "f"), ("th", "t"), ("sch", "x"), ("ch", "x"), ("sh", "x"), ("lh", "li"), ("nh", "ni"),
                 ("y", "i"), ("w", "u"), ("k", "K"), ("que", "Ke"), ("qui", "Ki"), ("qu", "cu"),
                 ("gue", "Ge"), ("gui", "Gi")]:
        w = w.replace(a, b)
    o = []
    for i, c in enumerate(w):
        nxt = w[i + 1] if i + 1 < len(w) else None
        soft = nxt in ("e", "i", "E")
        if c == "h":
            continue
        elif c == "c" and soft:
            o.append("s")
        elif c == "c":
            o.append("k")
        elif c == "g" and soft:
            o.append("j")
        elif c in "KGEO":
            o.append(c.lower())
        elif c == "z" and i > 0:
            o.append("s")
        elif c == "x" and i > 0 and w[i - 1] == "e" and nxt is not None and nxt in VOWEL:
            o.append("z")
        elif c == "l" and (nxt is None or nxt not in VOWEL):
            o.append("u")
        elif c == "m" and (nxt is None or nxt not in VOWEL):
            o.append("n")
        elif c == "e" and nxt is None:
            o.append("i")
        elif c == "o" and nxt is None:
            o.append("u")
        else:
            o.append(c)
    w = "".join(o)
    out = []
    for c in w:
        if not out or out[-1] != c:
            out.append(c)
    return "".join(out)


def phonetic_key(s):
    low = "".join(c for c in s.lower().replace("ç", "s") if c.isalpha() or c == " ")
    low = " ".join(w[:-1] + {"é": "E", "ê": "E", "ó": "O", "ô": "O"}.get(w[-1], w[-1]) for w in low.split())
    return " ".join(_word_key(w) for w in _nfd_ascii(low).split(" ") if w)


def distance(a, b):
    prev = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        cur = [i] + [0] * len(b)
        for j in range(1, len(b) + 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (0 if a[i - 1] == b[j - 1] else 1))
        prev = cur
    return prev[len(b)]


SHORT = 3   # up to this length ("oi", "zé"): same spelling only, ignoring accents
EXACT = 4   # up to this length ("caio"): one different letter already makes another word ("saio")
MEDIUM = 5  # up to this length: another existing Portuguese word does not count ("pedra" is not "pedro")

_lexico = None


def lexico():
    """Portuguese words known to Vosk, without accents (vocabulario.py)."""
    global _lexico
    if _lexico is None:
        with open(os.path.join(ASSETS, "vocabulario.txt"), encoding="utf-8") as f:
            _lexico = {squash(l.rstrip("\n").split("\t")[1]) for l in f}
    return _lexico


def likeness(word, text):
    sw, pw = squash(word).replace(" ", ""), phonetic_key(word).replace(" ", "")
    st = [x for x in squash(text).split(" ") if x]
    # the key of each word at the same position as its spelling, to compare both sides together
    pt = [x for x in phonetic_key(text).split(" ") if x]
    if not sw:
        return 0.0
    most = word.strip().count(" ") + 2
    best = 0.0
    for form, toks, sound in ((sw, st, False), (pw, pt, True)):
        if not form or (sound and len(sw) <= SHORT):
            continue
        for i in range(len(toks)):
            for k in range(1, most + 1):
                if i + k > len(toks):
                    break
                x = "".join(toks[i:i + k])
                if x == form:
                    return 1.0
                if len(form) <= EXACT:
                    continue
                if len(sw) <= MEDIUM and len(st) == len(pt) and any(t in lexico() for t in st[i:i + k]):
                    continue
                best = max(best, 1 - distance(form, x) / max(len(form), len(x)))
    return best


GHOSTS = ["legenda", "inscrev", "obrigado por assistir", "amara.org", "transcri"]


# ---------------- Whisper ----------------

def whisper_model(encoder=None, decoder=None, threads=2):
    import sherpa_onnx
    w = os.path.join(ASSETS, "whisper")
    return sherpa_onnx.OfflineRecognizer.from_whisper(
        encoder=encoder or os.path.join(w, "base-encoder.int8.onnx"),
        decoder=decoder or os.path.join(w, "base-decoder.int8.onnx"),
        tokens=os.path.join(w, "base-tokens.txt"), language="pt", num_threads=threads)


def _hp(g, x):
    """y[n] = 0.96 (y[n-1] + x[n] - x[n-1]): cuts below ~100 Hz, same as the Kotlin code. Keeps its state in g."""
    from scipy.signal import lfilter
    y, _ = lfilter([0.96, -0.96], [1, -0.96], x, zi=[0.96 * g.y1 - 0.96 * g.x1])
    g.x1, g.y1 = float(x[-1]), float(y[-1])
    return y


class WGain:
    def __init__(self):
        self.level, self.last, self.x1, self.y1 = 0.012, 1.0, 0.0, 0.0

    def apply(self, src):
        dst = _hp(self, src.astype(np.float64) / 32768.0).astype(np.float32)
        n = len(src)
        self.level = max(float(np.sqrt(np.mean(dst.astype(np.float64) ** 2))), self.level * 0.985)
        target = min(max(0.08 / max(self.level, 1e-5), 0.5), 20.0)
        g = self.last + (target - self.last) * np.arange(n) / n
        self.last = target
        return np.clip(dst * g, -1, 1).astype(np.float32)


def run_whisper(asr, pcm, cfg):
    """Returns the transcriptions in the same order as the app: [(text, early, segment)]."""
    import sherpa_onnx
    vc = sherpa_onnx.VadModelConfig()
    vc.silero_vad.model = os.path.join(ASSETS, "whisper", "silero_vad.onnx")
    vc.silero_vad.threshold = cfg.get("vad_threshold", 0.45)
    vc.silero_vad.min_silence_duration = 0.3
    vc.silero_vad.min_speech_duration = cfg.get("min_speech", 0.15)
    vc.silero_vad.max_speech_duration = 8
    vc.sample_rate = RATE
    vc.num_threads = 1
    vad = sherpa_onnx.VoiceActivityDetector(vc, buffer_size_in_seconds=30)
    gain = WGain()
    pad = cfg.get("pad", 0.0)
    out = []

    def decode(samples, early, seg):
        if len(samples) == 0:
            return
        if pad and len(samples) < pad * RATE:
            extra = int(pad * RATE) - len(samples)
            samples = np.concatenate([np.zeros(extra // 2, np.float32), samples, np.zeros(extra - extra // 2, np.float32)])
        s = asr.create_stream()
        s.accept_waveform(RATE, samples)
        asr.decode_stream(s)
        out.append((s.result.text.strip(), early, seg))

    cur = np.zeros(0, np.float32)
    since, seg, longest = 0, 0, RATE * 6
    for i in range(0, len(pcm) - BLOCK + 1, BLOCK):
        f = gain.apply(pcm[i:i + BLOCK])
        vad.accept_waveform(f)
        if vad.is_speech_detected():
            cur = np.concatenate([cur, f])[-longest:]
            since += BLOCK
            if since >= RATE and len(cur) >= RATE:
                since = 0
                decode(cur.copy(), True, seg)
        while not vad.empty():
            decode(np.array(vad.front.samples, np.float32), False, seg)
            vad.pop()
            seg += 1
            cur = np.zeros(0, np.float32)
            since = 0
    vad.flush()
    while not vad.empty():
        decode(np.array(vad.front.samples, np.float32), False, seg)
        vad.pop()
        seg += 1
    return out


def whisper_hits(texts, words, similar=0.72):
    """How many calls the app would raise from the transcriptions (same rule as Whisper.handle)."""
    hits, called_in = [], -1
    for text, early, seg in texts:
        if not text or any(g in text.lower() for g in GHOSTS):
            continue
        word = next((w for w in words if likeness(w, text) >= similar), None)
        if early:
            if word and called_in != seg:
                called_in = seg
                hits.append(word)
            continue
        if word and called_in != seg:
            hits.append(word)
    return hits


# ---------------- Vosk ----------------

_vosk_model = None


def vosk_model():
    global _vosk_model
    if _vosk_model is None:
        import vosk
        vosk.SetLogLevel(-1)
        _vosk_model = vosk.Model(os.path.join(ASSETS, "model-pt"))
    return _vosk_model


class SGain:
    def __init__(self):
        self.level, self.last, self.x1, self.y1 = 400.0, 1.0, 0.0, 0.0

    def apply(self, src):
        hp = _hp(self, src.astype(np.float64))
        n = len(src)
        rms = float(np.sqrt(np.mean(hp ** 2)))
        self.level = max(rms, self.level * 0.985)
        target = min(max(2500.0 / max(self.level, 1.0), 0.5), 30.0)
        g = self.last + (target - self.last) * np.arange(n) / n
        self.last = target
        return np.clip(hp * g, -32767, 32767).astype(np.int16), rms


def _fold(key):
    """Inside a word, "e"/"i" and "o"/"u" blur together: Felipe, Filipe."""
    return key.replace("e", "i").replace("o", "u")


def spellings(word, limit=6):
    """Spellings Vosk knows that sound like the keyword; empty if it knows none."""
    toks = word.lower().split()
    same, sound, near = [[] for _ in toks], [[] for _ in toks], [[] for _ in toks]
    want = [(squash(t), phonetic_key(t), _fold(phonetic_key(t))) for t in toks]
    with open(os.path.join(ASSETS, "vocabulario.txt"), encoding="utf-8") as f:
        for line in f:
            k, w = line.rstrip("\n").split("\t")
            for n, (sq, key, fold) in enumerate(want):
                if k[0:1] != key[0:1] and not (k and key and _fold(k[0]) == _fold(key[0])):
                    continue
                if squash(w) == sq if len(sq) <= SHORT else k == key:
                    (same if squash(w) == sq else sound)[n].append(w)
                elif len(sq) > MEDIUM and _fold(k) == fold:
                    near[n].append(w)
    forms = [(a + b + c)[:limit] for a, b, c in zip(same, sound, near)]
    if not forms or not all(forms):
        return []
    if len(forms) == 1:
        return forms[0]
    # compound name: varies one part at a time
    out = [" ".join(f[0] for f in forms)]
    for n, f in enumerate(forms):
        out += [" ".join(x if m == n else g[0] for m, g in enumerate(forms)) for x in f[1:]]
    return out[:limit]


def run_vosk(pcm, words, cfg):
    """Returns the words confirmed by the Spotter, in order."""
    import vosk
    model = vosk_model()
    alias = {}
    for w in words:
        for v in spellings(w) if cfg.get("variants", True) else [w]:
            alias.setdefault(v, w)
    spot = vosk.KaldiRecognizer(model, RATE, json.dumps(list(alias) + ["[unk]"], ensure_ascii=False))
    checker = vosk.KaldiRecognizer(model, RATE)
    checker.SetMaxAlternatives(10)
    gain = SGain()
    recent = np.zeros(RATE * 12 // 5, np.int16)
    hits_n, suspect, wait, floor = 0, None, 0, 1000.0
    HOLD, TAIL, COOLDOWN = cfg.get("hold", 3), 6, 12
    similar = cfg.get("vosk_similar", 0.6)
    out = []
    for i in range(0, len(pcm) - BLOCK + 1, BLOCK):
        loud, rms = gain.apply(pcm[i:i + BLOCK])
        floor = min(max(rms, 1.0), floor * 1.002)
        recent = np.concatenate([recent[BLOCK:], loud])
        final = spot.AcceptWaveform(loud.tobytes())
        text = json.loads(spot.Result())["text"] if final else json.loads(spot.PartialResult())["partial"]
        word = next((v for k, v in alias.items() if f" {k} " in f" {text} "), None)
        hits_n = hits_n + 1 if word else 0
        if wait > -COOLDOWN:
            wait -= 1
        if word and (hits_n >= HOLD or final) and suspect is None and wait <= -COOLDOWN:
            suspect, wait = word, TAIL
        if final:
            hits_n = 0
        if suspect is None or wait > 0:
            continue
        s, suspect = suspect, None
        checker.Reset()
        checker.AcceptWaveform(recent.tobytes())
        alts = json.loads(checker.FinalResult()).get("alternatives", [])
        texts = [a["text"] for a in alts if a.get("text", "").strip()]
        ok = bool(texts) and max(likeness(s, t) for t in texts) >= similar
        if ok:
            out.append(s)
            spot.Reset()
            hits_n = 0
    return out


def read_wav(path):
    import soundfile as sf
    x, r = sf.read(path, dtype="int16")
    if x.ndim > 1:
        x = x[:, 0]
    assert r == RATE, (path, r)
    return x
