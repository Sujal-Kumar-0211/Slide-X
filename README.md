<p align="center">
  <img src="./download-page/logo.png" alt="Slide-X Logo" width="112" />
</p>

<h1 align="center">Slide-X</h1>

<p align="center">
  <strong>Real-time Android screen-control AI agent &mdash; Bring Your Own Key (BYOK) or Local Self-Hosted</strong>
</p>

<p align="center">
  <strong>Android App Only &bull; Android 8.0 (API 26) and Above &bull; No Web App</strong>
</p>

---

## About Slide-X

**Slide-X** is a native Android screen-control assistant inspired by real-time floating-cursor workflows. It runs **only as an installed Android app** (not inside a web browser). Once installed on a compatible Android device (**Android 8.0 / Oreo and newer**, including 60Hz, 90Hz, 120Hz, and 144Hz displays), Slide-X gives you an always-on free pointer cursor with a compact top `Ready`/`Working` status HUD that executes **English, Hindi, and Hinglish voice or text commands** smoothly on screen.

The app is free and BYOK-based: you connect your own cloud API key or your own local/LAN server (such as Ollama), and Slide-X stores your keys locally using hardware-backed **Android Keystore (AES-256-GCM)** encryption.

## How to Get the App

- **Download only:** Slide-X works exclusively after downloading and installing the Android APK (`Slide-X-1.0.apk`, 57.8 MB).
- Download the latest APK directly from the **[Releases](https://github.com/Sujal-Kumar-0211/Slide-X/releases/latest)** section of this repository, or open the included **APK Download Page** (`download-page/index.html`).
- On your Android phone (Android 8.0+), open the downloaded APK file, allow installation from that source if prompted, then grant **Overlay**, **Accessibility**, and **Microphone** permissions inside the app.

> This repository provides a simple standalone APK download page under `download-page/` &mdash; there is no browser-based version of Slide-X.

## Key Features

- **Always-On Free Cursor & Fixed Status HUD:** Turn Slide-X ON inside the app and the pointer cursor glides smoothly on screen at a natural pace, stays where the last command ended (never snapping back), pairs with a fixed top `Ready` / `Working` HUD bar (Play/Stop), and launches cleanly with a black logo splash screen fade.
- **Silent Beep-Free Multilingual Voice Loop & Live Screen Vision:** Uses raw 16kHz PCM16 `AudioRecord` with adaptive RMS voice activity detection (including long pre-roll buffering and adaptive end-of-speech windows) instead of polling Google's chime-producing `SpeechRecognizer` loop. Google Gemini runs single-hop voice audio + live screenshot (API 30+) + UI tree in one request; OpenAI and Groq transcribe silent WAV audio with automatic English/Hindi/Hinglish detection; and other providers use bundled offline English Vosk recognition (Hindi/Hinglish text commands work across all providers). Casual `Slide-X` greetings (`Hey Slide-X`, `Yo Slide-X`, etc.) are ignored standalone and stripped cleanly before commands, and provider setup/runtime surfaces clear invalid API key, quota, model, and connectivity errors.
- **Deterministic Command Cycle:** Single-owner `AgentCycleCoordinator` enforces `IDLE -> LISTENING -> PROCESSING -> EXECUTING -> COOLDOWN -> LISTENING` with echo/duplicate filtering, bounded HTTP/command cancellation, stuck/ping-pong loop guards, and optional voice barge-in.
- **Smooth Motion (60Hz&ndash;120Hz+):** Time-synced `Choreographer` animation with cubic ease-in-out motion keeps glide speed consistent on 60Hz, 90Hz, 120Hz, and 144Hz displays. The arrow stays clean while moving and shows its concentric ring only on tap.
- **Direct Typing with Per-Letter Ring Pulse:** While typing text into a field, the black cursor arrow hides automatically, text is entered directly with clipboard paste fallback when needed (marked sensitive on Android 13+ and cleared afterwards), and a subtle white ring pulses as characters are typed.
- **Live Provider Model Catalog:** Automatically loads every compatible chat, reasoning, and vision model for your configured API key or local Ollama server (image, video, audio, embedding, and moderation models are filtered out).
- **Single-Mode Autonomous Control:** Execute multi-step actions directly on screen with zero chat replies — gliding to visible app icons to launch apps, performing navigation gestures, and falling through from direct typing to the AI loop when no field is focused.
- **Strong Safety, Security & Privacy (Modal Allow/Deny Popup):** Payments, banking, password managers, 2FA vaults, and emergency calls are blocked in code; passwords/OTPs/keys are redacted from UI trees; AI screenshots are blocked on sensitive screens; API keys are redacted from HTTP errors; Android backups are disabled (`allowBackup="false"` + `data_extraction_rules.xml`); sensitive actions follow your **Safety** tab toggles (ON = allowed automatically, OFF = pauses and freezes cursor/HUD behind a strictly modal Allow / Deny popup); and Provider, Safety, and Settings controls are locked while Slide-X is running.

## Supported AI Providers

- **Cloud API Providers (16):**
  Google Gemini, OpenAI, Anthropic, NVIDIA APIs (NIM), Mistral AI, Cohere, xAI, Groq, Together AI, Fireworks AI, Perplexity, Amazon Bedrock / AWS AI, Microsoft Azure OpenAI / Foundry, Hugging Face Inference, Replicate, and OpenRouter.
- **Local / Self-Hosted Providers:**
  Ollama (LAN/self-hosted with optional auth) and OpenAI-compatible local servers (such as LM Studio or llama.cpp server).

## Device Compatibility & Requirements

- **Operating System:** Android 8.0 (API 26) or newer *(Android 11 / API 30+ recommended for optional screenshot vision fallback)*.
- **Display Refresh Rate:** Works smoothly on 60Hz, 90Hz, 120Hz, and 144Hz screens.
- **Permissions Required:** Display Over Other Apps (always-on cursor overlay and `Ready`/`Working` HUD), Accessibility Service (reading screen structure and performing gestures/typing), Microphone (silent hands-free English, Hindi, and Hinglish voice commands), and Notifications (foreground service controls).

## Project Structure

- `core/` &mdash; Pure-Kotlin domain, provider adapters, model capability filter, policy guard, multilingual command gate (`CommandLanguageGate` for English/Hindi/Hinglish), safety policies, fast-path router, and self-tests (kept free of Android imports for future iOS modularity).
- `app/` &mdash; Native Android application (Jetpack Compose Material 3 green UI, Keystore vault, overlay & cursor physics, Accessibility & Foreground services).
- `download-page/` &mdash; Standalone static APK download page with the latest APK (`slide-x.apk`), logo, cursor preview, and SHA-256 verification hash.
- `assets_out/` &mdash; Processed Play Store 512&times;512 icon and cursor comparison preview.
- `scripts/` &mdash; Asset-processing helpers used to clean the app logo corners and split cursor layers.

## Current Status

- Version: `1.0` (placeholder branding &mdash; `Slide-X` / `com.slidex.agent`)
- Verified on-host: 498 core, mock-HTTP (all 18 providers), silent-audio, cycle-coordinator, and agent-loop self-tests passing; debug APK verified (`57.8 MB`).
- Note: Device-specific testing (such as third-party app typing behavior, live provider latency, and OEM battery policies) should be verified on your Android device after installing the APK.
