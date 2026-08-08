# JARVIS Enhanced
Offline-first Android assistant UI with local GGUF inference through llama.cpp.

## Features
- Enhanced dark sci-fi JARVIS interface
- Home / Chat / Model / Diagnostics navigation
- Local GGUF model picker with private-storage copy
- ARM64 native llama.cpp backend with mmap
- Battery Saver / Balanced / Performance profiles
- Streaming generation, stop control and measured tok/s
- Tap-to-talk STT and local TTS integration
- System diagnostics and privacy status
- GitHub Actions APK build

## Build
Use Android Studio with SDK 34, NDK 26.3.11579264 and CMake 3.22.1, or push to GitHub and run the Android workflow.

The project is arm64-v8a only by design.
