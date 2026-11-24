# Changelog

Version lives in `app/build.gradle.kts` (`appVersionName` / `appVersionCode`, code = major*100 + minor).
APKs are named `LocalVoice-v<version>-<buildType>.apk`.

## 1.2
- Recording cards collapse/expand with a caret next to the title; collapsed shows name + info,
  expanded shows the summary, with transcript on demand.
- Summaries (recordings and day summaries) render Markdown: headings, lists, bold/italic, code, quotes.
- Delete a recording (audio, transcript, summary) with confirmation.

## 1.1
- Live sessions run Start → Stop as one recording; 30 s chunks are transcribed while recording; on Stop
  the last chunk is transcribed, then Gemma summarizes. Stop asks for a name.
- Recording names use `DDMMYY-HH:MM:SS` (24 h); rename any recording from its card.
- Fixed crash on Stop (native Whisper model was freed while a chunk was still transcribing) and lost results.
- Always-visible status bar: current work, models in use, CPU / memory / temperature / battery.
- Recording card with live timer, level meter and phase indicator (Record → Transcribe → Summarize → Saved).
- Overflow menu (⋮): day summaries, battery settings, log, about. Persistent app log incl. previous crashes.
- Interrupted sessions are recovered on next launch. App icon.

## 1.0
- Baseline: always-on recorder, whisper.cpp transcription, Gemma 4 (LiteRT-LM) summaries, test-file flow with progress modal,
  performance tuning (6 threads, ARMv9 flags, MTP).
