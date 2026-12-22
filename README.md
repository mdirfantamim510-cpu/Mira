# Mira (মিরা) — Gemini Function-Calling Connector for Android

**Reversed Architecture:** Unlike a local-first keyword router, **Gemini itself is the master brain/controller**, and **Mira** acts as its lightweight, battery-friendly Android tool-executor connector (`functionDeclarations` → `ToolDispatcher` → `DeviceController` / `AgentAccessibilityService` → `functionResponse`).

## Features
- **Custom Wake Word (`WakeWordManager.kt`)**: Pluggable `WakeWordEngine` interface (ready for Porcupine/Vosk) + built-in data-aware restart-safe `SpeechRecognizer` loop with Bengali/English matching and error backoff.
- **14 Built-in Phone Tools (`ToolDefinitions.kt`)**: `open_app`, `set_volume`, `toggle_flashlight`, `set_brightness`, `open_settings_panel`, `set_alarm`, `set_timer`, `prepare_call`, `prepare_sms`, `get_screen_elements`, `tap_visible_text`, `scroll_screen`, `press_system_action`, `get_device_status`.
- **Two Voice Modes**:
  1. **Standard STT/TTS + REST Function Calling** *(Default — recommended for normal phones)*
  2. **Gemini Multimodal Live API (WebSocket)** *(Optional toggle for low-latency bidirectional audio + barge-in + live tool calls)*
- **Security Boundaries**: Encrypted API key storage (`EncryptedSharedPreferences`), banking/password app blocking in `AgentAccessibilityService`, confirmation dialog for `prepare_call` / `prepare_sms`, and safe Settings-panel redirects for restricted Android toggles (Wi-Fi/Bluetooth/Data/Airplane).

## Setup in Android Studio
1. Extract `MiraConnector.zip` and open the `MiraConnector` folder in **Android Studio (Ladybug or newer)**.
2. Let Gradle sync (compileSdk 35, minSdk 26, Java 17).
3. Run on a real Android device (emulators have limited microphone / flashlight / Accessibility behavior).
4. Inside **Mira**:
   - Open **Permissions (shield icon)** and enable **Microphone**, **Notifications**, **Battery Optimization Exemption**, and optionally **Accessibility Service**.
   - Open **Settings (gear icon)** and paste your **Gemini API Key** from Google AI Studio.
   - Flip the **Master ON/OFF Switch** in the top bar to start `AgentForegroundService`.

## Test Commands
- *"ফ্ল্যাশলাইট জ্বালাও"* / *"Turn on the flashlight"*
- *"YouTube খোলো"* / *"Open Settings"*
- *"মিডিয়া ভলিউম ৫০% করো"*
- *"ব্যাটারি কত আছে?"*
- *"স্ক্রিনে কী আছে দেখো আর নিচে স্ক্রল করো"* (requires Accessibility Service)

## Build APK in the Browser (GitHub Actions — No Android Studio Needed)
1. Create a new repository on [GitHub](https://github.com) (e.g., `mira-connector`).
2. Extract `MiraConnector.zip` and upload **all files and folders inside `MiraConnector/`** — including the hidden `.github/workflows/build-apk.yml` file — to the root of your repository.
3. Commit to the `main` branch (or open the **Actions** tab → **Build Mira Debug APK** → **Run workflow**).
4. Wait ~2–4 minutes for the green checkmark, open the completed workflow run, and download **`MiraConnector-debug-apk`** from **Artifacts**.
5. Extract it on your phone to get `app-debug.apk` and install it.
