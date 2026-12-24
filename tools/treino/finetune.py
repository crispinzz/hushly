"""Short fine-tune of Whisper base for calls (names and "oi") in pt-BR, on the CPU.

To fit on a CPU, the first 5 encoder blocks are frozen and run ONCE per clip
(the result is stored in data/enc_*.npy). Training covers the last encoder block (acoustics: distance, noise)
and the whole decoder (what it writes). Low LR and few epochs, so that it does not forget general Portuguese.

Usage: finetune.py [--epochs 3] [--lr 1e-5]
Output: out/epoch<N>.pt every half epoch (openai-whisper format) and out/log.json. This validation is only a summary:
the epoch is chosen with bench.py on data/valid_real, which also counts false triggers per hour in continuous speech.
"""
import argparse
import json
import os
import random
import time

import numpy as np
import torch
import torch.nn.functional as F
import whisper

import hushly as H

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "data")
OUT = os.path.join(HERE, "out")
SPLIT_AT = 5  # frozen encoder blocks (out of 6)


def app_frontend(pcm):
    """Same as the app does before Whisper: low-cut filter + automatic gain, in 40 ms blocks."""
    g = H.WGain()
    n = len(pcm) - len(pcm) % H.BLOCK
    return np.concatenate([g.apply(pcm[i:i + H.BLOCK]) for i in range(0, n, H.BLOCK)])


@torch.no_grad()
def frozen_features(model, audios):
    """Batch of clips → [batch, 1500, 512]."""
    mel = torch.stack([whisper.log_mel_spectrogram(whisper.pad_or_trim(torch.from_numpy(a))) for a in audios])
    x = F.gelu(model.encoder.conv1(mel))
    x = F.gelu(model.encoder.conv2(x)).permute(0, 2, 1)
    x = (x + model.encoder.positional_embedding).to(x.dtype)
    for b in model.encoder.blocks[:SPLIT_AT]:
        x = b(x)
    return x.half().numpy()


def encode_tail(model, x):
    for b in model.encoder.blocks[SPLIT_AT:]:
        x = b(x)
    return model.encoder.ln_post(x)


def cache(model, split):
    """Runs the frozen part once per clip and stores it on disk (float16, ~1.5 MB per clip)."""
    rows = [json.loads(l) for l in open(os.path.join(DATA, split, "manifest.jsonl"), encoding="utf-8")]
    path = os.path.join(DATA, f"enc_{split}.npy")
    if os.path.exists(path) and os.path.exists(path + ".ok"):
        return rows, np.load(path, mmap_mode="r")
    arr = np.lib.format.open_memmap(path, "w+", np.float16, (len(rows), 1500, 512))
    t0 = time.time()
    for i in range(0, len(rows), 16):
        lote = [app_frontend(H.read_wav(os.path.join(DATA, split, r["file"]))) for r in rows[i:i + 16]]
        arr[i:i + len(lote)] = frozen_features(model, lote)
        if i % 160 == 0:
            print(f"  {split}: {i}/{len(rows)} in {time.time() - t0:.0f} s", flush=True)
    arr.flush()
    open(path + ".ok", "w").close()
    return rows, np.load(path, mmap_mode="r")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--epochs", type=int, default=3)
    ap.add_argument("--lr", type=float, default=1e-5)
    ap.add_argument("--batch", type=int, default=8)
    ap.add_argument("--treino", default="treino_real")
    ap.add_argument("--valid", default="valid_real")
    ap.add_argument("--threads", type=int, default=(os.cpu_count() or 16) // 2)  # physical cores
    a = ap.parse_args()
    torch.manual_seed(0)
    random.seed(0)
    torch.set_num_threads(a.threads)
    os.makedirs(OUT, exist_ok=True)

    model = whisper.load_model("base", device="cpu")
    tok = whisper.tokenizer.get_tokenizer(True, num_languages=model.num_languages, language="pt", task="transcribe")
    prefix = list(tok.sot_sequence_including_notimestamps)

    print("frozen part of the encoder (only once)...", flush=True)
    rows, enc = cache(model, a.treino)
    palavras = json.load(open(os.path.join(DATA, "palavras.json")))
    vrows = [json.loads(l) for l in open(os.path.join(DATA, a.valid, "manifest.jsonl"), encoding="utf-8")]
    vfeat = [frozen_features(model, [app_frontend(H.read_wav(os.path.join(DATA, a.valid, r["file"])))])[0] for r in vrows]

    # empty text (noise only) → the model should end right away: prefix + end
    targets = [prefix + (tok.encode(" " + r["text"].strip()) if r["text"].strip() else []) + [tok.eot] for r in rows]

    for p in model.parameters():
        p.requires_grad = False
    train = list(model.encoder.blocks[SPLIT_AT:].parameters()) + list(model.encoder.ln_post.parameters()) \
        + list(model.decoder.parameters())
    for p in train:
        p.requires_grad = True
    opt = torch.optim.AdamW(train, lr=a.lr, weight_decay=0.01)
    steps = a.epochs * (len(rows) // a.batch)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, a.lr, total_steps=steps, pct_start=0.1)

    def validate():
        model.eval()
        hits = falses = n_pos = n_neg = 0
        loss_sum = 0.0
        with torch.no_grad():
            for r, f in zip(vrows, vfeat):
                audio_feat = encode_tail(model, torch.from_numpy(f.astype(np.float32))[None])
                toks = torch.tensor([prefix])
                for _ in range(40):
                    nxt = model.decoder(toks, audio_feat)[0, -1].argmax().item()
                    if nxt == tok.eot:
                        break
                    toks = torch.cat([toks, torch.tensor([[nxt]])], 1)
                text = tok.decode(toks[0, len(prefix):].tolist())
                m = r["file"].split("__")
                if m[1] == "pos":
                    n_pos += 1
                    hits += H.likeness(m[2], text, True) >= 0.72
                else:
                    n_neg += 1
                    falses += any(H.likeness(w, text, True) >= 0.72 for w in palavras)
                tgt = torch.tensor([prefix + tok.encode(" " + r["text"].strip()) + [tok.eot]])
                logits = model.decoder(tgt[:, :-1], audio_feat)
                loss_sum += F.cross_entropy(logits[0, len(prefix) - 1:], tgt[0, len(prefix):]).item()
        model.train()
        return {"acerto": hits / max(n_pos, 1), "falsos": falses / max(n_neg, 1), "loss": loss_sum / len(vrows)}

    def save(ep):
        torch.save({"dims": model.dims.__dict__, "model_state_dict": model.state_dict()}, os.path.join(OUT, f"epoch{ep}.pt"))
        log.append({"epoch": ep, **validate()})
        print(f"epoch {ep}:", log[-1], flush=True)
        json.dump(log, open(os.path.join(OUT, "log.json"), "w"), indent=1)

    log = [{"epoch": 0, **validate()}]
    print("before:", log[-1], flush=True)
    order = list(range(len(rows)))
    step = 0
    for ep in range(1, a.epochs + 1):
        random.shuffle(order)
        t0, run = time.time(), 0.0
        for bi in range(len(rows) // a.batch):
            idx = order[bi * a.batch:(bi + 1) * a.batch]
            x = torch.from_numpy(np.stack([enc[i] for i in idx]).astype(np.float32))
            feats = encode_tail(model, x)
            L = max(len(targets[i]) for i in idx)
            tg = torch.full((len(idx), L), -100, dtype=torch.long)
            inp = torch.full((len(idx), L - 1), tok.eot, dtype=torch.long)
            for k, i in enumerate(idx):
                t = torch.tensor(targets[i])
                inp[k, :len(t) - 1] = t[:-1]
                tg[k, :len(t)] = t
                tg[k, :len(prefix)] = -100  # does not teach the prefix
            logits = model.decoder(inp, feats)
            loss = F.cross_entropy(logits.reshape(-1, logits.shape[-1]), tg[:, 1:].reshape(-1), ignore_index=-100)
            opt.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(train, 1.0)
            opt.step()
            sched.step()
            step += 1
            run = 0.98 * run + 0.02 * loss.item() if bi else loss.item()
            if bi + 1 == (len(rows) // a.batch) // 2:
                save(ep - 0.5)
            if bi % 25 == 0:
                print(f"  epoch {ep} batch {bi}/{len(rows) // a.batch} loss {run:.3f} ({time.time() - t0:.0f} s)", flush=True)
        save(ep)


if __name__ == "__main__":
    main()
