# Measuring and training Hushly

Tools to measure the app on a PC and, if it pays off, to fine-tune Whisper base to the user's voice.

> **Privacy:** `data/`, `cache/` and `out/` stay out of git. Never publish `data/gravacoes`.
> A model trained on those recordings would ship inside the APK: ask the person for permission before distributing it.

Speech is in Brazilian Portuguese, and so are the texts being read. Some file, folder and option names are also in
Portuguese: `treino` = training, `teste` = test, `limpo` = clean, `gravacoes` = recordings, `corrida` = continuous speech,
`curta` = short word, `falsos` = false triggers.

## Process

Run in this folder with `.venv/Scripts/python -W ignore`, unless noted.

| Step | Command |
|---|---|
| Record in the browser | `gravador/servidor.py` |
| Continuous speech to measure false triggers (with `.venv-tts`) | `corrida.py` |
| Build the training, validation and test sets | `preparar_reais.py` |
| Train (saves every half epoch) | `finetune.py --epochs 2 --lr 1e-5 --treino treino_real --valid valid_real` |
| Export | `exportar.py out/epochN.pt out/ft` |
| Compare the engines | `bench.py data/teste_real --encoder X --decoder Y --workers 4` |
| Extract the Vosk vocabulary | `vocabulario.py` |
| Log the Vosk suspicions (about 15 min) | `suspeitas.py dev` and `suspeitas.py teste` |
| Compare confirmation rules instantly | `avaliar.py dev` |
| Test Vosk rules | `regras.py data/valid_real '{"hold":2}' '{"hold":5}'` |
| Update the cases checked by the Kotlin tests | `paridade.py` |

Set `OPENBLAS_NUM_THREADS=1`. More than 4 processes run out of 16 GB of RAM.
After changing the data, delete `data/enc_treino_real.npy` and its `.ok`, otherwise training uses the old cache.

## Data split

- `valid_real` chooses the epoch and the rules.
- `teste_real` only decides, at the end, whether the trained model is better. Both parts are also held out as background noise.
- Continuous speech uses two synthetic voices (Maria and Jeff) that never enter training.

Limits: all calls come from one person, and most negatives use synthetic voices.
The numbers are for comparing versions, not for predicting accuracy on a phone.

## Results (2026-12-22)

**Exact match for short words** (Vosk only, on `valid_real`, 6.9 min of negatives):

| Rule | "oi" | Names | False |
|---|:---:|:---:|:---:|
| Similarity for short words too | 15/25 | 20/40 | 3 (26/h) |
| Exact match up to 3 letters (adopted) | 15/25 | 20/40 | 1 (9/h) |

With so few events, the hourly rate is only an indication.

## Results (2026-12-24)

**Vosk confirmation**, on 1844 tuning clips (85 min of negatives) and 123 test clips (15 min):

| Rule | Names (tuning) | Short (tuning) | False (tuning) | Hits (test) | False (test) |
|---|:---:|:---:|:---:|:---:|:---:|
| 1.1: similarity 0.6 | 184/262 | 28/36 | 78 (55/h) | 44/50 | 17 (68/h) |
| 0.72, short words only in the first hypothesis, Whisper breaks ties (adopted) | 185/262 | 28/36 | 15 (11/h) | 45/50 | 0 |

The short-word rule was chosen after seeing one false trigger in the test set ("coitado" → "oi"), so the zero is optimistic.
Many of the negatives were built to confuse the app; everyday rates should differ.

**Less silence at the end of Whisper's audio** (200 frames instead of 1000): 25/60 hits against 26/60, with 33% less processing.

**Model:** the app uses the original Whisper base. The first training round made up names in noisy phrases,
and the second, with the split fixed, was stopped before epoch 1. No trained model has been approved.

**Trigger sensitivity** (`HOLD`, consecutive blocks needed to become a suspicion), with the same confirmation rule:

| `HOLD` | Names (tuning) | Short (tuning) | False (tuning) | Hits (test) | False (test) | Checks per minute (tuning) |
|---|:---:|:---:|:---:|:---:|:---:|:---:|
| 3 (kept) | 185/262 | 28/36 | 15 | 45/50 | 0 | 6.6 |
| 2 | 187/262 | 29/36 | 13 | 45/50 | 0 | 10.1 |

The difference is within chance and costs 50% more checks, each taking 0.9 to 2.8 s on a 2-core emulator.
