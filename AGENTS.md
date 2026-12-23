# AGENTS.md

Machine-readable operating guide for AI coding agents working in the Cover-Screen-OS repository.
Human contributors should read `README.md` and `docs/agent-protocol.md` first.

---

## 1. Project Identity & Purpose

Cover-Screen-OS is a multi-module Android application designed to transform the outer cover display of clamshell foldable smartphones (such as the Samsung Galaxy Z Flip series and Motorola Razr series) into a full Samsung One UI 8-styled desktop and launcher environment.

Because OEMs restrict replacing the cover screen's default Home app (and Samsung Good Lock MultiStar caps its cover launcher widget at 50 apps), Cover-Screen-OS operates via:
1. An **accessibility-service-hosted overlay** (`TYPE_ACCESSIBILITY_OVERLAY`) attached directly to the secondary hardware cover display (`DisplayManager`).
2. A **3-tier Unlimited Cover Launch Engine** (`Shizuku` Binder `IActivityTaskManager` -> built-in `Wireless ADB` TLS 1.3 + SPAKE2+ pairing + `NsdManager` + `shell,v2:` multiplexer -> `Native` `ActivityOptions.setLaunchDisplayId` fallback).

| Property        | Value                                                           |
|-----------------|-----------------------------------------------------------------|
| Modules         | `:app`, `:keyboard-floris`                                      |
| Package Root    | `com.tyejaedon.coverscreenos`                                   |
| Language        | Kotlin `2.4.10`                                                 |
| AGP / Gradle    | `9.3.2` / `9.7.0`                                               |
| JDK             | 21 (`sourceCompatibility` / `targetCompatibility` = Java 11)    |
| Min/Compile/Tgt | `minSdk = 34`, `compileSdk = 37`, `targetSdk = 37`              |
| UI Framework    | Jetpack Compose (BOM `2026.08.00`), Material 3, One UI 8 tokens |
| Visual Effects  | Haze `1.7.3`, continuous superellipse `OneUiSquircleShape`      |
| Privileged IPC  | Shizuku `13.1.5`, built-in Wireless ADB (`TLS 1.3` + `SPAKE2+`) |
| Testing         | JUnit 4, Robolectric `4.16.1`, MockK `1.14.11`, Compose UI Test |
| Persistence     | Jetpack DataStore Preferences + Android Keystore `AES-256-GCM`  |

---

## 2. Core Subsystems & Boundaries

```
Cover-Screen-OS/
├── app/src/main/java/com/tyejaedon/coverscreenos/
│   ├── adb/            # Built-in Wireless ADB (RSA-2048 vault, SPAKE2+, TLS 1.3 mTLS, NsdManager, shell,v2,raw:)
│   ├── datastore/      # LauncherSettingsStore, JSON backup/restore (folders, hidden apps, profiles), wallpaper media validation
│   ├── helpers/        # CoverDisplayHelper, FoldPostureTracker, CoverThermalGuard, CoverOemDeviceProfile, QuickSettingsController
│   ├── ime/            # CoverT9InputMethodService (System IME + incognito mode)
│   ├── keyboard/       # Offline BinaryTrie/CompactTrie NLP, SymSpell, voice dictation
│   ├── launch/         # 3-tier launch router (Shizuku, Wireless ADB, Native) + fail-safe Cover DPI, rotation & USB doctor
│   ├── models/         # AppModel (multi-profile LauncherApps), CoverNotificationModel
│   ├── notifications/  # CoverNotificationListenerService (MediaSession, snooze, RemoteInput inline reply)
│   ├── overlay/        # ForegroundService, CoverAccessibilityService, AccessibilityStepAsideManager, BottomBarGestureRecognizer, CoverRecents, input/
│   ├── receivers/      # BootCompletedReceiver, LockStatusReceiver
│   ├── repository/     # PackageManagerAppScannerRepository (Work Profile / Private Space / Dual Messenger, live LauncherApps.Callback)
│   ├── samsung/        # SamsungCoverHalBridge, SamsungMultiStarSyncManager, OneUiHaptics
│   └── ui/             # Companion AppShell (dashboard, customize, permissions, about), cover launcher/ (AOD, icon packs), widgets/, theme/oneui/
└── keyboard-floris/    # Extracted clamshell FlorisBoard keyboard engine (QWERTY, T9, DTW glide, Smartbar)
```

> **Note:** Never recreate `app/src/*/java/com/tyejaedon/coverscreenos/ui/homescreen` — the `guardRemovedHomeScreen` Gradle task enforces its removal.

### Architectural Rules
1. **Repository Protocol (`docs/agent-protocol.md`)**:
   - Never commit directly on `main`. Always link work to a GitHub Issue + Milestone, work on a descriptive branch, verify checks, and open a PR with `Closes #<issue>`.
2. **Secondary Display Isolation**:
   - Never fall back to `Display.DEFAULT_DISPLAY` for cover overlays. Always bind surfaces and launches to the cover `Display` resolved by `CoverDisplayHelper` (excluding virtual/Miracast/DeX displays).
3. **Overlay & Gesture Stability**:
   - Both launcher and fallback-input windows use `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` (`SYSTEM_ALERT_WINDOW` is intentionally absent).
   - Keep horizontal card gestures (`NotificationsPanelTile`) isolated from `HorizontalPager` and bottom-strip gestures (`BottomBarGestureRecognizer`) locked to the primary pointer ID with system SPY pilfer recovery.
4. **Hardware Posture & HAL Awareness**:
   - `FoldPostureTracker` combines hardware `Sensor.TYPE_HINGE_ANGLE` (`0°..180°` with hysteresis, usable directly in non-UI `ForegroundService`), Jetpack `WindowInfoTracker`, and `SamsungCoverHalBridge.querySemFoldedState()`.

---

## 3. Canonical Quality Toolchain

Run these commands from the repository root on Windows PowerShell:

```powershell
# 1. Unit & Robolectric tests across both modules
.\gradlew.bat :app:testDebugUnitTest :keyboard-floris:testDebugUnitTest

# 2. Android Lint check
.\gradlew.bat :app:lintDebug

# 3. Debug & Release APK assembly check (includes R8 + resource shrinking)
.\gradlew.bat :app:assembleDebug :app:assembleRelease
```

### Single Test Execution (Token Efficient)
```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "com.tyejaedon.coverscreenos.*TestClassName*"
```

---

## 4. Guardrails & Best Practices

- **Resource Cleanup**: Unregister display listeners, `SensorEventListener`s, `NsdManager` callbacks, and `MediaController` callbacks in `onDestroy()` / `onUnbind()`.
- **Battery & Main-Thread Hygiene**: Keep DataStore wallpaper checks and bitmap/icon decoding off `Dispatchers.Main`; pause polling when the cover display is off or unfolded.
- **Security**: Never expose notification actions, inline `RemoteInput` replies, or unredacted `VISIBILITY_PRIVATE`/`SECRET` notifications while `isDeviceLocked` is `true`; keep `adb_vault` excluded from cloud/device-transfer backups.
