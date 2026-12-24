"""Builds training, validation and test sets from YOUR recordings (data/gravacoes).

Three parts that never mix, not even as background noise:
  valid_real  chooses the training epoch
  teste_real  decides whether the trained model beats the original (do not look at it earlier)
  treino_real the rest, with ~25 variations each (speed, volume, echo, pink noise, chatter, hum, "music")
Validation and test have 3 conditions: as recorded, pink noise (SNR 10 dB) and background chatter (SNR 5 dB),
plus minutes of continuous speech with voices never heard in training (corrida.py), to measure false triggers per hour.

Usage: preparar_reais.py   → data/treino_real, data/valid_real, data/teste_real, data/palavras.json
"""
import json
import os
import shutil

import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

import hushly as H

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "data")
G = os.path.join(DATA, "gravacoes")
R = 16000
rng = np.random.default_rng(5)

# per recording (without the name at the end): applies to every name in that phrase
VALID = {"oi_2", "oi_5", "oi_11", "nome_2", "nome_6", "longe_1", "longe_5", "mencao_1",
         "parecidas_3", "parecidas_7", "parecidas_11", "conversa_2"}
TESTE = {"oi_1", "oi_12", "nome_1", "nome_8", "longe_3", "longe_4",
         "parecidas_1", "parecidas_5", "parecidas_8", "conversa_1", "conversa_3"}
VOZES_TREINO = {"cadu", "daniel", "edresson", "faber"}
VARIACOES = 25
RUIDO_SO = 250


def slug(s):
    return H.squash(s).replace(" ", "") or "x"


def kind_word(k, v, palavras):
    g = v["grupo"]
    if g in ("parecidas", "conversa"):
        return "neg", "x"
    if g in ("nome", "longe", "mencao") and v["nome"] and slug(v["nome"]) in H.squash(v["texto"]).replace(" ", ""):
        return ("pos" if slug(v["nome"]) in palavras else "extra"), slug(v["nome"])
    first = slug(v["texto"].split(",")[0].split(" ")[0])
    if first in palavras:
        return "pos", first
    return "extra", first  # calls such as "psiu" and "alô": used in training, not in the score


def norm(x):
    return x / max(np.sqrt(np.mean(x ** 2)), 1e-6)


def pink(n):
    f = np.fft.rfft(rng.standard_normal(n))
    f /= np.sqrt(np.maximum(np.fft.rfftfreq(n, 1 / R), 60))
    return norm(np.fft.irfft(f, n))


def music(n):
    """Something like music leaking from headphones: changing chords, a bass line and beats."""
    t = np.arange(n) / R
    x = np.zeros(n)
    beat = int(R * rng.uniform(0.4, 0.6))
    for start in range(0, n, beat * 4):
        root = rng.choice([110, 123.5, 130.8, 146.8, 164.8, 174.6, 196])
        seg = slice(start, min(start + beat * 4, n))
        for ratio in (1, 1.26, 1.5, 2):
            x[seg] += np.sin(2 * np.pi * root * ratio * t[seg] + rng.uniform(0, 6)) * 0.3
        x[seg] += np.sin(2 * np.pi * root / 2 * t[seg]) * 0.5
    for b in range(0, n, beat):
        k = np.arange(min(1600, n - b))
        x[b:b + len(k)] += rng.standard_normal(len(k)) * np.exp(-k / 300) * 1.5
    return norm(x)


def hum(n):
    t = np.arange(n) / R
    return norm(sum(np.sin(2 * np.pi * f * t) / k for k, f in enumerate((60, 120, 180), 1)) + 0.2 * pink(n))


def reverb(x, db, rt):
    n = int(rt * R)
    h = rng.standard_normal(n) * np.exp(-6.9 * np.arange(n) / R / rt)
    h[: int(0.004 * R)] = 0
    h *= 10 ** (db / 20) / np.sqrt(np.sum(h ** 2))
    h[0] = 1
    m = len(x) + n
    return np.fft.irfft(np.fft.rfft(x, m) * np.fft.rfft(h, m), m)[: len(x)]


def mix(x, noise, snr_db):
    nz = noise[: len(x)] if len(noise) >= len(x) else np.resize(noise, len(x))
    sp = np.sqrt(np.mean(x ** 2))
    return x + norm(nz) * sp / 10 ** (snr_db / 20)


def babble_from(clips, n):
    x = np.zeros(n)
    for _ in range(4):
        c = clips[rng.integers(len(clips))]
        pos = int(rng.integers(-len(c) // 2, n))
        a, z = max(pos, 0), min(pos + len(c), n)
        if z > a:
            x[a:z] += c[a - pos: z - pos]
    return norm(reverb(x, 4, 0.5) + 0.1 * pink(n))


def write(folder, name, x):
    sf.write(os.path.join(folder, name), np.clip(np.round(x * 32767), -32767, 32767).astype(np.int16), R, subtype="PCM_16")


def parte(k):
    base = "_".join(k.split("_")[:2])
    return "valid" if base in VALID else "teste" if base in TESTE else "treino"


def limpo(split):
    """Synthetic phrases from gerar_dados.py: [(record, audio)]."""
    d = os.path.join(DATA, "limpo", split)
    rows = [json.loads(l) for l in open(os.path.join(d, "itens.jsonl"), encoding="utf-8")]
    return [(r, sf.read(os.path.join(d, r["file"]), dtype="float64")[0]) for r in rows]


def reservado(split, db, audio, palavras):
    """Validation or test: only reserved background chatter, with its own random draw (does not change if training changes)."""
    global rng
    rng = np.random.default_rng({"valid": 101, "teste": 202}[split])
    out = os.path.join(DATA, f"{split}_real")
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(out)
    corrida = os.path.join(DATA, "limpo", "corrida")
    corridas = {f[:-4].split("-", 1)[1]: sf.read(os.path.join(corrida, f), dtype="float64")[0]
                for f in sorted(os.listdir(corrida)) if f.startswith(split + "-")}
    fundo = [audio[k] for k, v in db["falas"].items() if parte(k) == split and v["grupo"] in ("parecidas", "conversa")]
    fundo += list(corridas.values())
    n = 0
    with open(os.path.join(out, "manifest.jsonl"), "w", encoding="utf-8") as man:
        for i, (k, v) in enumerate(sorted(db["falas"].items())):
            if parte(k) != split:
                continue
            kind, word = kind_word(k, v, palavras)
            if kind == "extra":
                continue
            x = audio[k]
            conv = v["grupo"] == "conversa"
            # noise changes the result of a small sample: two draws of each
            versoes = [("limpo", "", x)] + [(c, r, y) for r in ("a", "b") for c, y in (
                ("rosa10", mix(x, pink(len(x)), 10)), ("conversa5", mix(x, babble_from(fundo, len(x)), 5)))]
            for cname, r, y in versoes:
                f = f"{cname}__{'conversa' if conv else kind}__{word}__voce{r}-{i}.wav"
                write(out, f, y / max(1, np.abs(y).max()))
                if not conv:
                    man.write(json.dumps({"file": f, "text": texto(v)}, ensure_ascii=False) + "\n")
                n += 1
    for nome, x in corridas.items():
        for cname, y in (("limpo", x), ("rosa10", mix(x, pink(len(x)), 10))):
            write(out, f"{cname}__conversa__x__{nome}.wav", y / max(1, np.abs(y).max()))
            n += 1
    print(f"{split}: {n} clips")


def texto(v):
    """Capitalized names, as Whisper writes them: training does not waste steps changing only the spelling."""
    t = v["texto"]
    if v["nome"]:
        t = t.replace(v["nome"], v["nome"][:1].upper() + v["nome"][1:])
    return t


def main():
    global rng
    db = json.load(open(os.path.join(G, "gravacoes.json"), encoding="utf-8"))
    juiz = json.load(open(os.path.join(G, "juiz.json"), encoding="utf-8")) if os.path.exists(os.path.join(G, "juiz.json")) else {}
    palavras = [slug(n) for n in db["nomes"]] + ["oi"]
    json.dump(palavras, open(os.path.join(DATA, "palavras.json"), "w"))
    audio = {k: sf.read(os.path.join(G, k + ".wav"), dtype="float64")[0] for k in db["falas"]}
    for split in ("valid", "teste"):
        reservado(split, db, audio, palavras)
    rng = np.random.default_rng(5)
    sint = [(r, x) for r, x in limpo("treino") if r["voice"] in VOZES_TREINO]
    sint_neg = [(r, x) for r, x in sint if r["kind"] == "neg"]
    # the training background only uses training recordings
    neg_clips = [audio[k] for k, v in db["falas"].items() if parte(k) == "treino" and v["grupo"] in ("parecidas", "conversa")]
    neg_clips += [x for _, x in sint_neg]

    tr = os.path.join(DATA, "treino_real")
    shutil.rmtree(tr, ignore_errors=True)
    os.makedirs(tr)
    mtr = open(os.path.join(tr, "manifest.jsonl"), "w", encoding="utf-8")
    fora = []
    n_tr = 0
    for i, (k, v) in enumerate(sorted(db["falas"].items())):
        x = audio[k]
        kind, word = kind_word(k, v, palavras)
        if parte(k) != "treino":
            continue
        cut = v.get("cortada", False)
        text = None if cut else texto(v)
        jz = juiz.get(k, {})
        if jz and jz.get("score", 1) < 0.5 and not cut:
            fora.append((k, v["texto"], jz.get("heard")))
        if text is None:
            # truncated recording: only useful as "not a call", with no exact text; used as chatter
            text = ""
        for j in range(VARIACOES):
            y = x.copy()
            sp = rng.uniform(0.9, 1.1)
            y = resample_poly(y, 100, int(round(100 * sp)))
            if rng.random() < 0.6:
                y = reverb(y, rng.uniform(-14, 3), rng.uniform(0.25, 0.7))
            pad = lambda: np.zeros(int(R * rng.uniform(0.1, 0.9)))  # noqa: E731
            y = np.concatenate([pad(), y, pad()])
            nk = rng.choice(["nada", "rosa", "conversa", "musica", "zumbido"], p=[0.15, 0.25, 0.25, 0.25, 0.10])
            if nk != "nada":
                noise = {"rosa": pink, "musica": music, "zumbido": hum}.get(nk, lambda n: babble_from(neg_clips, n))(len(y))
                y = mix(y, noise, rng.uniform(-2, 20))
            y = y / max(np.abs(y).max(), 1e-6) * rng.uniform(0.02, 0.9)
            f = f"t__{kind}__{word}__voce-{i}_{j}.wav"
            write(tr, f, y)
            if text:
                mtr.write(json.dumps({"file": f, "text": text}, ensure_ascii=False) + "\n")
            n_tr += 1
    # noise only, no speech: the model must write NOTHING (prevents guessing the name out of noise)
    for j in range(RUIDO_SO):
        n = int(R * rng.uniform(1.5, 4))
        nk = rng.choice(["rosa", "conversa", "musica", "zumbido"])
        y = {"rosa": pink, "musica": music, "zumbido": hum}.get(nk, lambda n: babble_from(neg_clips, n))(n)
        y = y / np.abs(y).max() * rng.uniform(0.02, 0.6)
        f = f"t__ruido__x__{nk}-{j}.wav"
        write(tr, f, y)
        mtr.write(json.dumps({"file": f, "text": ""}, ensure_ascii=False) + "\n")
        n_tr += 1
    # other (synthetic) voices, with noise: ordinary phrases and other names, so that the model does not always guess yours
    nomes = [(r, x) for r, x in sint if r["kind"] == "pos" and r["voice"] == "daniel" and r["word"] not in (*palavras, "felipe", "gabi")]
    for r, x in sint_neg + [nomes[i] for i in rng.permutation(len(nomes))[:200]]:
        nz = [pink, music, hum, lambda n: babble_from(neg_clips, n)][rng.integers(4)]
        y = mix(x, nz(len(x)), rng.uniform(0, 20))
        y = y / max(np.abs(y).max(), 1e-6) * rng.uniform(0.05, 0.9)
        f = f"t__{r['kind']}__{r['word']}__{r['voice']}-{r['file'][:-4]}.wav"
        write(tr, f, y)
        mtr.write(json.dumps({"file": f, "text": r["text"]}, ensure_ascii=False) + "\n")
        n_tr += 1
    mtr.close()
    print("words:", palavras)
    print(f"training: {n_tr} clips")
    if fora:
        print("the judge heard something else in these (check them):")
        for f in fora:
            print("  ", f)


if __name__ == "__main__":
    main()
