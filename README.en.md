<div align="center">

<img src="docs/appicon.png" width="120" alt="NexFlow logo" />

# NexFlow

**An open-source automation app for Android**: build flows as **WHEN → THEN**, or just **record what you do once** and let the phone repeat it.

[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)](https://www.android.com)
![minSdk](https://img.shields.io/badge/minSdk-30%20(Android%2011)-blue)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![License](https://img.shields.io/badge/License-Apache%202.0-D22128)](#license)
[![Google Play](https://img.shields.io/badge/Google%20Play-NexFlow-414141?logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=com.adsf.nexflow)

[繁體中文](README.md) ｜ **English**

</div>

---

## 🎬 Record once, replay anytime: share your current Wi‑Fi

Handing a friend your Wi‑Fi QR code takes Settings → Network → Wi‑Fi → current network → Share. Record it once instead:

<img src="docs/screenshots/en/rec_steps.png" width="100%" alt="Four steps: Record actions in the home menu, the Wi‑Fi list while recording, the recorded steps, and the target outlined on screen" />

1. **Tap “Record actions”** in the ＋ menu on the home screen.
2. **Do it as usual**: the panel at the bottom shows each captured step.
3. **Steps appear** in plain words, such as “Wait for ‘Share’ to appear” and “Tap ‘Share’”.
4. **Try it on screen**: outlines what a run would tap, without tapping it.

<sub>Captured on a phone set to Chinese, so the system Settings screens and the recorded labels are in Chinese.</sub>

- **No coordinates**: steps remember an element’s text and state, so a different Wi‑Fi name still works (it tries the name, then the row starting with “Connected”).
- **Waits for you**: every step first waits for its target, so no delays to tune.
- **Stops where you’re needed**: e.g. identity check before sharing; the run waits for you to finish it.
- Recording and screen actions need the accessibility service and are **GitHub build only**; the phone must be unlocked while they run.

To have an AI add a trigger or a notification (“run this when I tap an NFC tag”), give it the exported `.flow` along with [the guide for AI](docs/ui-automation/GENERATOR_CONTRACT.md). See the example [as recorded](docs/ui-automation/examples/wifi-share.recorded.flow) and [with NFC added](docs/ui-automation/examples/wifi-share.edited.flow).

## ✨ Or build your own

- 🔋 Battery under 20% → battery saver on, Bluetooth off
- 🏠 Home Wi‑Fi connected → restore volume, turn on Do Not Disturb
- 📷 Tap an NFC tag → open an app, read today’s agenda aloud
- 🤖 Rather not build it? Describe it to the built-in **AI assistant** (Gemini, OpenAI, Claude, OpenRouter or your own service; bring your own API key)

| My flows | WHEN → THEN | Actions | Logs | Permissions |
|:---:|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/en/home.png" width="150" alt="My flows" /> | <img src="docs/screenshots/en/builder.png" width="150" alt="Flow editor" /> | <img src="docs/screenshots/en/picker.png" width="150" alt="Action picker" /> | <img src="docs/screenshots/en/logs.png" width="150" alt="Run logs" /> | <img src="docs/screenshots/en/settings.png" width="150" alt="Settings and permissions" /> |

Constraints, variables (including globals shared across flows), If/Else, Repeat and menus are supported, and MacroDroid `.mdr`/`.macro` files can be imported. The UI comes in English, 繁中, 简中 and 日本語.

---

## 📥 Download

| Build | Where | Difference |
|-------|-------|------------|
| **GitHub** | [Releases](https://github.com/ADSFAaron/NexFlow/releases): `app-github-release.apk` | Everything, including recording, screen actions, SMS/calls |
| Google Play | [Google Play](https://play.google.com/store/apps/details?id=com.adsf.nexflow) | Per Play policy, without SMS/calls, screen actions and airplane-mode toggling |

The two are signed differently and can’t update each other; export your flows before switching.

Before installing the GitHub build, check the SHA-256 published in the release notes:

```bash
shasum -a 256 app-github-release.apk                                   # macOS / Linux
Get-FileHash app-github-release.apk -Algorithm SHA256                  # Windows PowerShell
apksigner verify --print-certs app-github-release.apk | grep SHA-256   # optional: signing certificate
```

---

## Features

| Area | What’s there |
|------|--------------|
| **Triggers** | Time, battery, screen/unlock, boot, headset, shake, ambient light, Wi‑Fi, Bluetooth, incoming call, SMS, notification, app launch, NFC, geofence, manual |
| **Constraints** | Time range, weekday, battery, charging, Wi‑Fi, Bluetooth, screen state, expression; the log says which one blocked a run |
| **Actions** | Notification/toast/speech, Wi‑Fi/Bluetooth/DND/volume/brightness, media control, screenshot, wallpaper, HTTP, open URL, clipboard, write file, share, open app/shortcut, SMS/call, delay, If/Repeat/menu/variables |
| **Screen actions** (GitHub) | Recording, tap/long press/swipe, type text, set switches, wait for/check the screen, read text, OCR and image matching |
| **Shortcuts** | Home-screen widgets, Quick Settings tile, pinned shortcuts |
| **Flow Store** | Browse, install and update ready-made flows others have shared, or submit your own ([details](docs/FLOW_STORE.md), in Traditional Chinese); the catalog is signed and installed flows start switched off |
| **Import/export** | `.flow` ([format](docs/FLOW_SCHEMA.md)), MacroDroid ([mapping](docs/MACRODROID_IMPORT.md)); imported flows always start disabled |

<details>
<summary>Variables and conditions (screenshots)</summary>

The `{ }` button beside a field inserts a variable, conditions are picked as “value A → operator → value B”, and a misspelled variable blocks saving.

| Condition | Insert variable | Typo warning | Global variables |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/en/condition_builder.png" width="170" alt="Condition builder" /> | <img src="docs/screenshots/en/variable_insert.png" width="170" alt="Insert variable menu" /> | <img src="docs/screenshots/en/unknown_var_warning.png" width="170" alt="Unknown variable warning" /> | <img src="docs/screenshots/en/global_variables.png" width="170" alt="Global variables" /> |

</details>

🔒 **Safety**: flows made by the AI or imported always start disabled until you review them. Shared flows can’t write into NexFlow’s own folder and are capped at 5 SMS, 5 calls and 60 network requests per minute.

## Permissions

The Settings tab walks you through each one.

| Feature | Permission |
|---------|------------|
| Recording, screen actions, app-launch trigger, screenshots | Accessibility service |
| Notification trigger / notification action | Notification access / notification permission |
| On-time time triggers | Alarms & reminders |
| Geofence, a specific Wi‑Fi name | Location (background location for geofences) |
| Brightness, Do Not Disturb | Modify system settings, DND access |
| SMS/calls (GitHub) | SMS, phone |
| Airplane mode (GitHub) | `WRITE_SECURE_SETTINGS` (granted once over ADB; the app shows the command) |

## Known limitations

- **Screen actions need an unlocked phone**: while locked a step waits until it times out and fails; it never bypasses the lock screen or verification. Prefer manual, NFC, unlock or app-launch triggers.
- **Without “Alarms & reminders”, time triggers can run up to about an hour late**; the flow card warns you.
- **Aggressive battery savers may stop sensor and connection triggers**; exempt NexFlow from battery optimization yourself.
- **Wi‑Fi can’t be toggled silently** (Android 10+); the system panel asks you to confirm.
- **With the app closed, NFC only reacts to NDEF tags**; transit and access cards don’t trigger, and tags holding a URL still open the browser.
- **MacroDroid import is partial**; anything that doesn’t convert is listed item by item.
- A flow triggered again while it’s running is skipped, not queued.

---

## Development

```bash
./gradlew :app:assembleGithubDebug       # GitHub debug APK
./gradlew :app:assembleGithubRelease     # GitHub release APK (needs app/keystore.properties)
./gradlew :app:bundlePlayRelease         # Play AAB
./gradlew :app:testGithubDebugUnitTest :app:lintGithubDebug   # unit tests and lint
```

Requires JDK 17+ and Android SDK Platform 37. Modules: `app` (UI, services, executors), `core/automation` (flow model and interpreter), `core/flow-schema` (`.flow` format and validation), `core/macrodroid-compat`, `core/flow-store-tools` (flow store CLI). Test layers, flavors and the steps for adding a trigger or action are in [CONTRIBUTING.md](CONTRIBUTING.md). For a map of the code (where each feature lives and what to touch when changing it) see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md); [docs/README.md](docs/README.md) indexes every document (the architecture map and the design docs are written in Chinese).

## Contributing

- 💬 [Discussions](https://github.com/ADSFAaron/NexFlow/discussions): questions, shared flows, ideas
- 📋 [CONTRIBUTING.md](CONTRIBUTING.md): setup and tests
- 🤝 [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- 🔐 [SECURITY.md](SECURITY.md): report security issues privately

## License

[Apache License 2.0](LICENSE), Copyright 2026 ADSFAaron and the NexFlow contributors. By contributing you agree to release your work under the same license.
