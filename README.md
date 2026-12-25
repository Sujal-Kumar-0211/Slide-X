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

**Slide-X** is a native Android screen-control assistant inspired by real-time floating-cursor workflows. It runs **only as an installed Android app** (not inside a web browser). Once installed on a compatible Android device (**Android 8.0 / Oreo and newer**, including 60Hz, 90Hz, 120Hz, and 144Hz displays), Slide-X gives you a compact floating bubble that lets you control your phone hands-free with **English voice or text commands**.

The app is free and BYOK-based: you connect your own cloud API key or your own local/LAN server (such as Ollama), and Slide-X stores your keys locally using hardware-backed **Android Keystore (AES-256-GCM)** encryption.

## How to Get the App

- **Download only:** Slide-X works exclusively after downloading and installing the Android APK (`Slide-X-1.0.apk`).
- Download the latest APK directly from the **[Releases](https://github.com/Sujal-Kumar-0211/Slide-X/releases/latest)** section of this repository, or open the included **APK Download Page** (`download-page/index.html`).
- On your Android phone (Android 8.0+), open the downloaded APK file, allow installation from that source if prompted, then grant **Overlay** and **Accessibility** permissions inside the app.

> This repository provides a simple standalone APK download page under `download-page/` &mdash; there is no browser-based version of Slide-X.

## Key Features

- **Smooth Native Floating Cursor (60Hz&ndash;120Hz+):** Time-synced `Choreographer` motion keeps glide speed identical on 60Hz, 90Hz, 120Hz, and higher refresh-rate screens. The pointer arrow stays clean while moving and shows its concentric click ring only when tapping.
- **Direct Typing with Per-Letter Ring Pulse:** When typing text into a field, the black cursor arrow hides automatically, text is entered directly, and a subtle white ring pulses across the active input as characters are typed. *(Exact character positions are used where the target app supports Android character bounds, with a smooth caret fallback otherwise.)*
- **Dual Mode (Do It For Me / Guide Me):**
  - **Do It For Me:** Automatically opens apps, taps, double-taps, long-presses, scrolls, swipes, and types with zero chat replies.
  - **Guide Me (Draw):** Points, circles, boxes, or draws arrows on screen to guide you without clicking buttons for you.
- **Fast Hybrid Execution:** Simple commands (`open`, `go back`, `scroll down`, `tap`, `double tap`, `type`, `box`, `stop`) run immediately on-device via the deterministic fast-path, while multi-step goals use a compact UI tree and optional vision screenshot fallback (Android 11 / API 30+).
- **Strict English-Only Commands:** Voice and text commands are checked offline before any screen action or model call. Non-English commands are silently ignored.
- **Mid-Task Interruption & Live Mode:** Tap the floating bubble while running to stop immediately, or toggle optional hands-free continuous English voice mode in Settings.
- **Two-Tier Safety + Hard Payment Block:**
  - **Tier 0 (Permanent Lock):** Payments, UPI, Google Pay, PhonePe, Paytm, BHIM, PayPal, banking apps, crypto wallets, CVV, OTP, UPI PIN, and checkout actions are always blocked.
  - **Tier 1 (Automatic):** Regular navigation, scrolling, clicks, and typing run immediately and silently.
  - **Tier 2 (Configurable Confirmation):** Optional quick confirmation overlay for uninstalls, destructive deletes, security setting changes, sending messages, and public posts.

## Supported AI Providers (Strictly Non-Chinese)

Slide-X enforces a local allowlist and model/host blocklist across every cloud hub and local endpoint so Chinese AI providers and models are excluded by policy.

- **Cloud API Providers (16):**
  Google Gemini, OpenAI, Anthropic, NVIDIA APIs (NIM), Mistral AI, Cohere, xAI, Groq, Together AI, Fireworks AI, Perplexity, Amazon Bedrock / AWS AI, Microsoft Azure OpenAI / Foundry, Hugging Face Inference, Replicate, and OpenRouter *(automatically configured with provider exclusion routing)*.
- **Local / Self-Hosted Providers:**
  Ollama (LAN/self-hosted with optional auth) and OpenAI-compatible local servers (such as LM Studio or llama.cpp server), strictly restricted to non-Chinese models.

## Device Compatibility & Requirements

- **Operating System:** Android 8.0 (API 26) or newer *(Android 11 / API 30+ recommended for optional screenshot vision fallback)*.
- **Display Refresh Rate:** Works smoothly on 60Hz, 90Hz, 120Hz, and 144Hz screens.
- **Permissions Required:** Display Over Other Apps (floating bubble and cursor overlay), Accessibility Service (reading screen structure and performing gestures/typing), Microphone (English voice commands), and Notifications (foreground service controls).

## Project Structure

- `core/` &mdash; Pure-Kotlin domain, provider adapters, non-Chinese policy guard, English command gate, safety policies, fast-path router, and self-tests (kept free of Android imports for future iOS modularity).
- `app/` &mdash; Native Android application (Jetpack Compose Material 3 green UI, Keystore vault, overlay & cursor physics, Accessibility & Foreground services).
- `download-page/` &mdash; Standalone static APK download page with the latest APK (`slide-x.apk`), logo, cursor preview, and SHA-256 verification hash.
- `assets_out/` &mdash; Processed Play Store 512&times;512 icon and cursor comparison preview.
- `scripts/` &mdash; Asset-processing helpers used to clean the app logo corners and split cursor layers.

## Current Status

- Version: `1.0` (placeholder branding &mdash; `Slide-X` / `com.slidex.agent`)
- Verified on-host: 133 core, mock-HTTP (all 18 providers), and agent-loop self-tests passing; debug APK verified (`7.3 MB`).
- Note: Device-specific testing (such as third-party app typing behavior, live provider latency, voice recognition packs, and OEM battery policies) should be verified on your Android device after installing the APK.
