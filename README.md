# Local Voice

On-device always-on recorder -> whisper.cpp transcripts -> Gemma 4 E4B (LiteRT-LM) summaries. No INTERNET permission.

## Build
1. Install Android Studio (SDK 35, NDK 27.2.12479018, CMake 3.22+). Open this folder; let it sync (it creates the Gradle wrapper).
2. `git submodule update --init` (whisper.cpp lives in `whisper/src/main/cpp/whisper.cpp`).
3. Run on the phone (arm64). Enable USB debugging.

## First run
- Import a Whisper ggml `.bin` (e.g. `ggml-small.en-q5_1.bin`) and the Gemma `.litertlm` file via the buttons.
- Tap Start, grant mic + notifications, tap "Disable battery opt." and set Battery -> Unrestricted in App settings.
- Optional hardening over USB:
  adb shell dumpsys deviceidle whitelist +com.localvoice.transcribe
  adb shell cmd appops set com.localvoice.transcribe RUN_ANY_IN_BACKGROUND allow
  adb shell settings put global stay_on_while_plugged_in 7

## Notes
- After a reboot, open the app and tap Start (Android blocks mic services from boot).
- Clips are 16 kHz mono WAV (~115 MB / 30 min), stored in app external files; retention default 14 days.
- Day summary runs daily at 18:00 or via the "Day summary" button.
