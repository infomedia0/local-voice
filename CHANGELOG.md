# Changelog

Version lives in `app/build.gradle.kts` (`appVersionName` / `appVersionCode`; from 1.3.1 code = major*10000 + minor*100 + patch).
APKs are named `LocalVoice-v<version>-<buildType>.apk`.

## 1.3.4
- Fixed: list items whose text continued on the next line were split, with the rest shown as a separate
  paragraph (seen in the About changelog and long summary bullets). Continuation lines now join their item.
- README: screenshots table, MIT license and build instructions for the open-source release.

## 1.3.3
- Copy to clipboard: a small copy button beside each recording's summary and transcript, and beside daily-summary
  reports, with a "Copied to clipboard" toast. Summaries copy as Markdown; transcripts copy with [HH:MM:SS] times.

## 1.3.2
- ⋮ → Exit app (with confirmation): stops recording cleanly (audio so far is saved), stops background work and the
  watchdog, unloads the Whisper/Gemma models and ends the app process; unfinished summaries run the next time the app opens.
- Daily summary is now manual only (⋮ → Daily summary); the automatic 18:00 job is removed (and cancelled on upgrade).
  Each run creates a new report "daily-summary-DDMMYY-HH:MM", opens it, and also lists it among the recordings
  (newest first, with collapse/expand and delete).
- Removed "Past daily summaries" from the ⋮ menu — reports are listed on the Home screen with the recordings.
- Fixed: daily summaries silently produced nothing (no message when there was nothing to summarize, errors not
  logged, and Android's 10-minute background limit could stop long runs). Now runs in-app with a visible status.
- Menu item renamed to "About".

## 1.3.1
- Status bar: model names removed (they are in the Models card and ⋮ → Models).
- Thermal tracking reworked: Android's thermal status plus thermal headroom ("Load", where 100% = severe throttling),
  battery temperature clearly labelled, and SoC temperature when the phone allows reading it. One heat level
  (green cool, amber warm, orange throttling, red severe) drives the colours in both the full and one-line bar.
- Start/Stop recording buttons: white text and icon on red (stop text was blue in dark mode); larger Stop button.
- Max throttle: Whisper uses every CPU core; Gemma's CPU fallback uses every core (GPU stays the default for Gemma).
- Models card: recommended downloads moved to ⋮ → "Models" (with this phone's chip,
  cores, memory and storage, advice on which models fit, and GitHub/Hugging Face project links); status, current file and import stay in the card.
- "Cancel processing" (shown after Stop processing): stops all work for that recording and deletes it, after confirmation.
- Removed the "Show progress" button (the bottom task panel shows the same information).
- The audio import task is now called "Device Media Upload".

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
