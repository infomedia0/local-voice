# Local Voice

An Android app that records your work day and turns it into timestamped transcripts and Markdown summaries,
**entirely on the phone**. Speech recognition uses [whisper.cpp](https://github.com/ggml-org/whisper.cpp) and
summaries use Google's [Gemma 4](https://ai.google.dev/gemma) through
[LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM). The app does not request the `INTERNET` permission,
so audio, transcripts and summaries never leave the device.

Built and tuned for the Nothing Phone 3 (Snapdragon 8s Gen 4, 16 GB RAM), meant to run all day on a power bank.
Any arm64 Android 10+ phone with enough RAM for the chosen Gemma model should work.

## Screenshots

| Name | Description | Screenshot |
|---|---|:---:|
| **Home** | Models card with import status, Start recording, Import audio file, the recordings list with a daily-summary report, and the collapsible status bar with CPU, memory and thermals. | <img src="docs/screenshots/home.png" width="220" alt="Home screen"> |
| **Light theme** | The same Home screen in the light theme; switch from the ⋮ menu. | <img src="docs/screenshots/home-light.png" width="220" alt="Home screen in light theme"> |
| **Menu** | Daily summary, battery-optimization shortcuts, Models, theme toggle, Log, About and Exit app. | <img src="docs/screenshots/menu.png" width="220" alt="Overflow menu"> |
| **Live recording** | A session in progress: timer, phase stepper, progress to the next 30-second chunk, and live Whisper stats (4 s to transcribe 30 s of audio). | <img src="docs/screenshots/recording.png" width="220" alt="Live recording"> |
| **Summarizing** | After Stop, the last chunk is transcribed and Gemma writes the summary; processing can be paused, resumed or cancelled. | <img src="docs/screenshots/summarizing.png" width="220" alt="Summarizing after Stop"> |
| **Summary** | An expanded recording card with Gemma's Markdown summary and a copy-to-clipboard button. | <img src="docs/screenshots/summary.png" width="220" alt="Recording summary"> |
| **Run details** | Per-recording metrics: source file, Whisper model and speed (7.5× real time), Gemma backend, tokens per second and total processing time. | <img src="docs/screenshots/run-details.png" width="220" alt="Run details"> |
| **Transcript** | The timestamped transcript, with its own copy button. | <img src="docs/screenshots/transcript.png" width="220" alt="Transcript"> |
| **Models** | Device specs and recommended Whisper and Gemma downloads for your phone, with links to their pages. | <img src="docs/screenshots/models.png" width="220" alt="Models screen"> |
| **About** | Version, build, models in use, and the full changelog. | <img src="docs/screenshots/about.png" width="220" alt="About screen"> |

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
