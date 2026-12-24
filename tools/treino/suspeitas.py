"""Logs everything Vosk suspected and what each confirmation heard, to test rules without processing the audio again.

Usage: suspeitas.py <dev|teste>   → cache/suspeitas_<part>.json
  dev    training and validation recordings, synthetic voices and the clips in androidTest/assets/bench: rules are chosen here
  teste  data/teste_real: only for the final check
"""
import json
import os
import sys
import time
from concurrent.futures import ProcessPoolExecutor

import numpy as np

import hushly as H

HERE = os.path.dirname(os.path.abspath(__file__))
D = os.path.join(HERE, "data")
BENCH = os.path.join(H.ROOT, "app", "src", "androidTest", "assets", "bench")
MEUS = ["gabriel", "crispim", "oi"]
OUTROS = ["felipe", "rafael", "joao", "mãe", "lucas", "ana"]
_asr = None
HOLD = int(os.environ.get("HOLD", 3))


def _init():
    global _asr
    _asr = H.whisper_model(threads=1)


def suspeitas(pcm, words, asr=None, hold=3):
    import vosk
    model = H.vosk_model()
    alias = {}
    for w in words:
        for v in H.spellings(w):
            alias.setdefault(v, w)
    spot = vosk.KaldiRecognizer(model, H.RATE, json.dumps(list(alias) + ["[unk]"], ensure_ascii=False))
    chk = vosk.KaldiRecognizer(model, H.RATE)
    chk.SetMaxAlternatives(10)
    one = vosk.KaldiRecognizer(model, H.RATE)
    one.SetWords(True)
    gain, recent = H.SGain(), np.zeros(H.RATE * 12 // 5, np.int16)
    hits, suspect, wait, floor, out = 0, None, 0, 1000.0, []
    B = H.BLOCK
    for i in range(0, len(pcm) - B + 1, B):
        loud, rms = gain.apply(pcm[i:i + B])
        floor = min(max(rms, 1.0), floor * 1.002)
        recent = np.concatenate([recent[B:], loud])
        final = spot.AcceptWaveform(loud.tobytes())
        text = json.loads(spot.Result())["text"] if final else json.loads(spot.PartialResult())["partial"]
        word = next((v for k, v in alias.items() if f" {k} " in f" {text} "), None)
        hits = hits + 1 if word else 0
        if wait > -12:
            wait -= 1
        if word and (hits >= hold or final) and suspect is None and wait <= -12:
            suspect, wait = word, 6
        if final:
            hits = 0
        if suspect is None or wait > 0:
            continue
        s, suspect = suspect, None
        chk.Reset()
        chk.AcceptWaveform(recent.tobytes())
        alts = [(a["text"], a["confidence"]) for a in json.loads(chk.FinalResult()).get("alternatives", [])]
        one.Reset()
        one.AcceptWaveform(recent.tobytes())
        best = [(w["word"], w["conf"]) for w in json.loads(one.FinalResult()).get("result", [])]
        wt = None
        if asr:
            st = asr.create_stream()
            st.accept_waveform(H.RATE, recent.astype(np.float32) / 32768)
            asr.decode_stream(st)
            wt = st.result.text.strip()
        out.append({"t": i / H.RATE, "word": s, "alts": alts, "best": best, "whisper": wt, "snr": rms / floor})
    return out


def _um(a):
    nome, tipo, cond, words, pcm = a
    return {"nome": nome, "tipo": tipo, "cond": cond, "words": words, "secs": len(pcm) / H.RATE, "sus": suspeitas(pcm, words, _asr, HOLD)}


def itens(parte):
    import preparar_reais as P
    import soundfile as sf
    out = []
    le = lambda p: sf.read(p, dtype="float64")[0]  # noqa: E731
    i16 = lambda x: np.clip(np.round(x / max(1, np.abs(x).max()) * 32767), -32767, 32767).astype(np.int16)  # noqa: E731
    if parte == "teste":
        for f in sorted(os.listdir(os.path.join(D, "teste_real"))):
            if f.endswith(".wav"):
                c, k, w, _ = f[:-4].split("__")
                out.append((f, "pos" if k == "pos" else "neg", c, [w] if k == "pos" else MEUS, H.read_wav(os.path.join(D, "teste_real", f))))
        return out
    P.rng = np.random.default_rng(77)
    db = json.load(open(os.path.join(P.G, "gravacoes.json"), encoding="utf-8"))["falas"]
    au = {k: le(os.path.join(P.G, k + ".wav")) for k in db if P.parte(k) != "teste"}
    fundo = [au[k] for k in au if db[k]["grupo"] in ("parecidas", "conversa")]
    for k, x in sorted(au.items()):
        kind, w = P.kind_word(k, db[k], MEUS)
        if kind == "extra":
            continue
        for c, y in (("limpo", x), ("rosa10", P.mix(x, P.pink(len(x)), 10)), ("conversa5", P.mix(x, P.babble_from(fundo, len(x)), 5))):
            for ws in ([[w]] if kind == "pos" else [MEUS, OUTROS]):
                out.append((k, kind, "voce-" + c, ws, i16(y)))
    # synthetic voices: ordinary phrases and, as hard negatives, other names being called
    for s, passo in (("treino", 1), ("valid", 1)):
        for n, (r, x) in enumerate(P.limpo(s)):
            if r["kind"] != "neg" and n % 12:
                continue
            for ws in (MEUS, OUTROS):
                ws = [w for w in ws if H.squash(w)[:5] not in H.squash(r["text"])]
                y = x if n % 2 else P.mix(x, P.pink(len(x)), 12)
                out.append((r["file"], "neg", "sint", ws, i16(np.concatenate([np.zeros(8000), y, np.zeros(8000)]))))
    for f in sorted(os.listdir(os.path.join(D, "limpo", "corrida"))):
        if f.startswith("valid"):
            for ws in (MEUS, OUTROS):
                out.append((f, "neg", "corrida", ws, i16(le(os.path.join(D, "limpo", "corrida", f)))))
    nomes = sorted(os.listdir(BENCH))
    todas = sorted({n.split("__")[2] for n in nomes if "__pos__" in n})
    for n in nomes:
        c, k, w, _ = n[:-4].split("__")
        out.append((n, "pos" if k == "pos" else "neg", "bench-" + c, [w] if k == "pos" else todas, H.read_wav(os.path.join(BENCH, n))))
    return out


if __name__ == "__main__":
    t0 = time.time()
    it = itens(sys.argv[1])
    print(len(it), "items", round(sum(len(x[4]) for x in it) / H.RATE / 60, 1), "min", flush=True)
    with ProcessPoolExecutor(int(os.environ.get("W", 8)), initializer=_init) as ex:
        r = list(ex.map(_um, it, chunksize=8))
    json.dump(r, open(os.path.join(HERE, "cache", f"suspeitas_{sys.argv[1]}{'' if HOLD == 3 else HOLD}.json"), "w", encoding="utf-8"), ensure_ascii=False)
    print(sum(len(x["sus"]) for x in r), "suspicions in", round(time.time() - t0), "s")
