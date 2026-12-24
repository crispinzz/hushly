# Changelog

## 1.2.0 (2026-12-24)

- Starts with your music: the microphone opens when something plays and closes about 15 s after it stops, without opening the app
- **Stop** and **Turn off** buttons in the notification
- Far fewer false triggers: 15 instead of 78 on the same 85 minutes of speech, with the same number of names recognized
- Runs on slower phones: Whisper only checks the doubtful cases when the phone cannot keep up, and phones with less than 3 GB of memory use Vosk alone
- The main button is orange while listening and white while off
- The interface is now in English; it still listens for Brazilian Portuguese speech
- Smaller download: about 264 MB instead of 330 MB

## 1.1.0

- Keywords are also matched by how they sound in Brazilian Portuguese ("Felipe" and "Phelipe")
- Keywords of up to three letters, such as "oi", now need an exact match, so "foi" no longer triggers them
- Headphone volume is restored on reconnect if the headphones were disconnected during a call
- No more late triggers after listening is turned off
- Hushly is proprietary software. All rights reserved, see `LICENSE`
