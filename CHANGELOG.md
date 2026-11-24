# Changelog

Version lives in `app/build.gradle.kts` (`appVersionName` / `appVersionCode`, code = major*100 + minor).
APKs are named `LocalVoice-v<version>-<buildType>.apk`.

## 1.3
- Import audio file (renamed from "Test with audio file") with an audio icon; asks to confirm, showing the
  file name with extension and its length.
- Imported audio is timestamped from 00:00 (position in the file) instead of the import time.
- Stop ends capture immediately; naming happens afterwards, so no extra seconds are recorded.
- Collapsible bottom bar with a one-line summary; detailed task panel (step, %, ETA, overall).
- Stop/Resume processing toggle per recording.
- Imports in progress no longer show as "interrupted"; import jobs survive hiding the progress dialog.
- Dark status-bar and navigation-bar icons (they were white on white).
- About screen with changelog and recommended models.
- Run details per recording (hidden by default): source/imported file name, Whisper and Gemma models,
  time per phase including model load, realtime factor, Gemma prefill/decode tokens and tok/s, time to first token.
- Dark theme / Light theme toggle in the ⋮ menu (remembered; follows the system until chosen).
- Redesigned Models card on Home (collapsible): status chip per model, current file with size and date, import with
  copy progress and file-type check, and recommended downloads with an "In use" marker.
- Whisper context between chunks: the previous ~200 characters are passed as Whisper's prompt; windows are cut at
  the quietest moment near 29 s and overlap the previous window by 1 s, with repeated words removed.
- Gemma for long (2–3 h) recordings: split at line boundaries, each part gets the previous part's notes as context,
  notes are merged in order, and the final summary may run to ~350 words with a timeline and action items.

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
