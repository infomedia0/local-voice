# Local Voice

An Android app that records your work day and turns it into timestamped transcripts and Markdown summaries,
**entirely on the phone**. Speech recognition uses [whisper.cpp](https://github.com/ggml-org/whisper.cpp) and
summaries use Google's [Gemma 4](https://ai.google.dev/gemma) through
[LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM). The app does not request the `INTERNET` permission,
so audio, transcripts and summaries never leave the device.

Built and tuned for the Nothing Phone 3 (Snapdragon 8s Gen 4, 16 GB RAM), meant to run all day on a power bank.
Any arm64 Android 10+ phone with enough RAM for the chosen Gemma model should work.

## Features

- **Live sessions** — Start → Stop, one WAV per session named `DDMMYY-HH:MM:SS`, rename on Stop.
  Foreground microphone service with wake lock, battery-optimization shortcuts and a "tap to resume" watchdog.
- **Near-live transcription** — 30-second chunks cut at quiet points with 1 s overlap; the previous text is
  passed to Whisper as context. Uses all CPU cores.
- **Summaries** — Gemma on GPU (CPU fallback) with speculative decoding. 2–3 hour recordings are summarized in
  parts with rolling context, then merged.
- **Daily summary** — run manually from the menu; each run creates a `daily-summary-DDMMYY-HH:MM` report.
- **Device Media Upload** — transcribe and summarize an existing audio file.
- **Recordings list** — collapsible cards, Markdown summaries, copy-to-clipboard for summary and transcript,
  pause / resume / cancel processing, delete, and per-run details (time per phase, models, tokens per second).
- **Status bar** — current task with ETA, CPU, memory, battery and colour-coded thermals.
- **Models** — import Whisper and Gemma files; device-matched recommendations with links.
- Dark / light theme, in-app log, changelog in About, Exit app.

See [CHANGELOG.md](CHANGELOG.md) for the version history.

## Models (not included)

Download the files on your computer or phone and import them in the app's Models card:

- **Whisper** — a ggml `.bin` from [ggerganov/whisper.cpp on Hugging Face](https://huggingface.co/ggerganov/whisper.cpp),
  e.g. `ggml-small.en-q5_1.bin` or `ggml-base.en-q5_1.bin`.
- **Gemma** — a `.litertlm` file from [litert-community](https://huggingface.co/litert-community), e.g.
  `gemma-4-E2B-it` or `gemma-4-E4B-it`. Gemma is subject to Google's
  [Gemma Terms of Use](https://ai.google.dev/gemma/terms).

## Build

Requirements: JDK 17, Android SDK 35, NDK 27.2.12479018, CMake 3.22+.

```bash
git clone --recurse-submodules https://github.com/infomedia0/local-voice.git
cd local-voice
./gradlew :app:assembleDebug
```

If you cloned without `--recurse-submodules`, run `git submodule update --init` first.
The APK is written to `app/build/outputs/apk/debug/LocalVoice-v<version>-debug.apk` (arm64-v8a only).

## First run

1. Import the Whisper and Gemma models from the Models card.
2. Tap Start and grant microphone and notification access.
3. From the ⋮ menu, disable battery optimization and set Battery → Unrestricted in App settings.
4. Optional hardening over USB:

```bash
adb shell dumpsys deviceidle whitelist +com.localvoice.transcribe
```

```bash
adb shell cmd appops set com.localvoice.transcribe RUN_ANY_IN_BACKGROUND allow
```

After a reboot, open the app and tap Start: Android does not let a microphone service start from the background.

## Privacy and consent

Everything is processed and stored in the app's private storage on the device. Recording people without their
consent is illegal in many places — make sure you have it before recording conversations.

## License

[MIT](LICENSE). whisper.cpp is MIT-licensed; LiteRT-LM is Apache 2.0; Gemma models are covered by their own terms.
