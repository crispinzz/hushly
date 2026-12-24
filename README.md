<p align="center"><img src="docs/logo.png" width="128" alt="Hushly logo"></p>

<h1 align="center">Hushly</h1>

<p align="center">
  <b>Never miss someone calling your name while wearing headphones.</b><br>
  An on-device Android app that listens for your name and lowers your music automatically.
</p>

<p align="center">
  <a href="https://github.com/crispinzz/hushly/releases/latest"><img src="https://img.shields.io/github/v/release/crispinzz/hushly?label=download&color=F0441E" alt="Download"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-F0441E" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/processing-100%25%20offline-222222" alt="Offline">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-222222" alt="Kotlin">
</p>

<p align="center"><img src="docs/telas.png" alt="Hushly screens"></p>

---

## The problem

Noise-isolating headphones are great until someone needs your attention. With music playing, you don't hear a coworker, a family member or a friend call your name. They have to repeat themselves, raise their voice or tap your shoulder. Taking your headphones off "just in case" every time you think you heard something gets tiring fast.

## The solution

Hushly listens through the phone's microphone for the words you choose, such as your name or a nickname. When it hears one, it:

1. **Lowers the music** to a level you choose, or pauses it.
2. **Vibrates** to get your attention.
3. **Optionally passes voices through** to your headphones, like an ambient mode for any headset.
4. **Restores the volume** automatically once the conversation ends.

## Privacy by design

- **Fully offline.** Speech recognition runs on the device. No network permission is needed for it, and no audio ever leaves the phone.
- **Nothing is recorded.** Audio is processed in memory and discarded right away.
- **Transparent.** The *Around you* screen shows what the app understands in real time. Text fades out after a few seconds and is never stored.

## How it works

Hushly runs two speech engines on the same audio stream, each doing what it does best.

| | Keyword spotter — Vosk | Transcriber — Whisper base |
|---|---|---|
| **Strength** | Distant and quiet voices | Accuracy on normal speech |
| **Pipeline** | Automatic gain → constrained-grammar spotter → full-vocabulary confirmation over the last 2.4 s → Whisper settles the doubtful ones | Silero VAD segments speech → Whisper transcribes each segment → fuzzy match against keywords |
| **Source** | [`Spotter.kt`](app/src/main/java/app/hushly/Spotter.kt) | [`Whisper.kt`](app/src/main/java/app/hushly/Whisper.kt) |

Either engine can trigger a call. Keyword matching ignores accents, punctuation and drawn-out letters, and tolerates small recognition errors through normalized Levenshtein similarity. Words are also compared by how they sound in Brazilian Portuguese ([`Phonetic.kt`](app/src/main/java/app/hushly/Phonetic.kt)), so "Felipe" and "Phelipe" match. The shorter the word, the stricter the match: up to three letters it must be the same word ("foi" is not "oi"), and up to five letters a different real Portuguese word never counts ("pedra" is not "Pedro").

Vosk can only hear words in its vocabulary, so [`Lexicon.kt`](app/src/main/java/app/hushly/Lexicon.kt) looks up the spellings it knows: "joao" becomes "joão". For names it does not know, such as "Kauã", only Whisper listens.

### On slower phones

The app times Whisper when it starts. If the phone is slow, or battery saver is on, Whisper stops transcribing everything and only checks what Vosk was unsure about. Phones with less than 3 GB of memory use Vosk alone. In silence, the Vosk recognizer is paused.

Rules and models can be measured on a PC with the harness in [`tools/treino`](tools/treino/README.md).

### Benchmark

Measured on the device with an instrumented test ([`Bench.kt`](app/src/androidTest/java/app/hushly/Bench.kt)) on Brazilian Portuguese clips, synthesized and degraded to simulate distance and raised voices. Version 1.2 is measured as it runs on a slow phone, with Vosk listening and Whisper checking only the doubtful cases.

| Condition | 1.1: Vosk alone | 1.1: Whisper alone | 1.2: both, slow phone |
|---|:---:|:---:|:---:|
| Close range | 32/32 | 30/32 | 32/32 |
| ~3 m | 31/32 | 17/32 | 31/32 |
| ~6 m | 23/32 | 7/32 | **25/32** |
| ~10 m | 9/32 | 1/32 | 9/32 |
| False triggers (80 phrases without the keyword) | 8/80 | **2/80** | 4/80 |

These clips were also used to tune the rules, so expect somewhat lower results in real life. Shouted, high-pitched voices are still the weak spot.

## Features

| Loading | Home | Called | Words & settings | Around you |
|:---:|:---:|:---:|:---:|:---:|
| <img src="docs/1-carregando.png" width="150"> | <img src="docs/2-inicio.png" width="150"> | <img src="docs/3-chamado.png" width="150"> | <img src="docs/4-palavras.png" width="150"> | <img src="docs/5-ao-redor.png" width="150"> |

- **Multiple keywords**: add names and nicknames, and switch each one on or off.
- **Volume dial**: choose how much the music drops, or pause it entirely.
- **Restore timer**: choose how long to wait after speech stops before the volume comes back.
- **Starts with your music**: after you turn it on once, the microphone opens when something starts playing and closes about 15 seconds after it stops. No need to open the app; after a phone restart, one tap on a notification re-enables it.
- **Stop from the notification**: *Parar* closes the microphone until the next time you play music, and *Desligar* shuts the service down completely.

> The app interface is currently in Brazilian Portuguese.

## Install

1. Download `Hushly.apk` from the [latest release](https://github.com/crispinzz/hushly/releases/latest).
2. Open it on your Android phone and allow installation from this source.
3. Grant the microphone and notification permissions, then add your name.

The APK is about 330 MB because it bundles both speech models.

## Build from source

The speech models are not stored in Git, because some files exceed GitHub's 100 MB limit. Download them first:

| File | Destination | Source |
|---|---|---|
| `sherpa-onnx-2.0.4.aar` | `app/libs/` | [k2-fsa/sherpa-onnx releases](https://github.com/k2-fsa/sherpa-onnx/releases) |
| `base-encoder.int8.onnx`, `base-decoder.int8.onnx`, `base-tokens.txt` | `app/src/main/assets/whisper/` | `sherpa-onnx-whisper-base` in the sherpa-onnx releases |
| `silero_vad.onnx` | `app/src/main/assets/whisper/` | sherpa-onnx releases (`asr-models`) |
| `vosk-model-small-pt-0.3` (contents) | `app/src/main/assets/model-pt/` | [Vosk models](https://alphacephei.com/vosk/models) |

```bash
./gradlew assembleRelease             # optimized build for your phone
./gradlew assembleRelease -Pemulator  # also runs on the x86_64 emulator
```

Requires JDK 17+ and Android SDK 36. Minimum supported Android version: 8.0 (API 26).

## Limitations

- Brand-specific ambient/transparency modes are proprietary. Instead, Hushly passes your surroundings through the phone's microphone.
- Android does not let an app open the microphone from the background after a restart, so Hushly shows a notification and needs one tap to resume.
- Accuracy decreases in very noisy environments and beyond roughly 6 meters.

## Acknowledgements

[Vosk](https://alphacephei.com/vosk) · [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) · [OpenAI Whisper](https://github.com/openai/whisper) · [Silero VAD](https://github.com/snakers4/silero-vad)

## License

Proprietary. Copyright © 2026 Gabriel Crispin. All rights reserved. This is not open source: copying, modifying or redistributing it requires written permission. See [`LICENSE`](LICENSE). Third-party components keep their own licenses.
