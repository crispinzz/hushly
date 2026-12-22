"""Benchmark no PC: transcreve uma vez (cache) e avalia regras e limiares sem refazer o áudio.

Uso: bench.py <pasta de wavs> [--cfg '{"pad":1.0}'] [--encoder x --decoder y] [--tag nome]
Nomes dos arquivos: <condição>__<pos|neg|grito|conversa>__<palavra|x>__<voz>-<n>.wav
Saída: cache/<tag>.json com as transcrições do Whisper e as confirmações do Vosk.
"""
import argparse
import json
import os
import time
from concurrent.futures import ProcessPoolExecutor

import hushly as H

_asr = None


def _init(enc, dec):
    global _asr
    if enc != "nenhum":
        _asr = H.whisper_model(enc, dec, threads=1)


def _one(args):
    path, words, cfg = args
    pcm = H.read_wav(path)
    t0 = time.process_time()
    texts = H.run_whisper(_asr, pcm, cfg) if _asr else []
    t1 = time.process_time()
    vosk = H.run_vosk(pcm, words, cfg) if cfg.get("vosk", True) else []
    t2 = time.process_time()
    return os.path.basename(path), {"texts": texts, "vosk": vosk, "secs": len(pcm) / H.RATE,
                                    "cpu_whisper": t1 - t0, "cpu_vosk": t2 - t1}


def parse(name):
    parts = name[:-4].split("__")
    return {"cond": parts[0], "kind": parts[1], "word": parts[2], "voice": parts[3].rsplit("-", 1)[0]}


def transcribe(folder, cfg, enc=None, dec=None, workers=4):
    names = sorted(n for n in os.listdir(folder) if n.endswith(".wav"))
    pos_words = sorted({parse(n)["word"] for n in names if parse(n)["kind"] == "pos"})
    jobs = []
    for n in names:
        m = parse(n)
        words = [m["word"]] if m["kind"] == "pos" else pos_words
        jobs.append((os.path.join(folder, n), words, cfg))
    with ProcessPoolExecutor(workers, initializer=_init, initargs=(enc, dec)) as ex:
        return dict(ex.map(_one, jobs, chunksize=4)), pos_words


def score(results, pos_words, similar=0.72, short_exact=True, engines=("whisper", "vosk")):
    """Tabela: acertos por condição e tipo de palavra; disparos falsos por frase e por hora."""
    rows = {}
    neg_secs = neg_hits = 0.0
    for name, r in results.items():
        m = parse(name)
        words = [m["word"]] if m["kind"] == "pos" else pos_words
        w = H.whisper_hits(r["texts"], words, similar, short_exact) if "whisper" in engines else []
        v = r["vosk"] if "vosk" in engines else []
        hit = bool(w or v)
        if m["kind"] == "pos":
            size = "curta" if len(m["word"]) <= H.SHORT else "nome"
            key = f"pos {size:5} {m['cond']}"
        else:
            key = f"{m['kind']} {m['cond']}"
            neg_secs += r["secs"]
            neg_hits += len(w) + len(v)
        a = rows.setdefault(key, [0, 0])
        a[0] += hit
        a[1] += 1
    per_hour = neg_hits / max(neg_secs, 1e-9) * 3600
    return rows, per_hour, neg_secs


def show(rows, per_hour, neg_secs, title=""):
    print(f"\n== {title}")
    for k in sorted(rows):
        h, n = rows[k]
        print(f"  {k:28} {h:4}/{n:<4} {100 * h / n:5.1f}%")
    print(f"  falsos por hora de áudio negativo: {per_hour:6.1f}   ({neg_secs / 60:.1f} min de negativos)")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("folder")
    ap.add_argument("--cfg", default="{}")
    ap.add_argument("--encoder")
    ap.add_argument("--decoder")
    ap.add_argument("--tag", default="base")
    ap.add_argument("--workers", type=int, default=4)  # mais que isso estoura 16 GB de RAM
    a = ap.parse_args()
    cfg = json.loads(a.cfg)
    t0 = time.time()
    res, pw = transcribe(a.folder, cfg, a.encoder, a.decoder, a.workers)
    os.makedirs(os.path.join(os.path.dirname(__file__), "cache"), exist_ok=True)
    out = os.path.join(os.path.dirname(__file__), "cache", f"{a.tag}.json")
    json.dump({"cfg": cfg, "words": pw, "results": res}, open(out, "w", encoding="utf-8"), ensure_ascii=False)
    secs = sum(r["secs"] for r in res.values())
    cw = sum(r["cpu_whisper"] for r in res.values())
    cv = sum(r["cpu_vosk"] for r in res.values())
    print(f"{len(res)} arquivos, {secs / 60:.1f} min de áudio em {time.time() - t0:.0f} s")
    print(f"CPU por segundo de áudio (PC, 1 thread): whisper {cw / secs * 1000:.0f} ms, vosk {cv / secs * 1000:.0f} ms")
    se = cfg.get("short_exact", True)
    for eng in (("whisper",), ("vosk",), ("whisper", "vosk")):
        show(*score(res, pw, cfg.get("similar", 0.72), se, eng), title=" + ".join(eng))
