# Cover Screen OS

An Android launcher surface for the outer display of clamshell foldable phones.
Cover Screen OS uses an accessibility-owned overlay instead of replacing the
phone's default Home app. The inner-display app handles setup and customization;
the cover surface provides an app drawer, dock, notifications, media controls,
search, and Quick Settings.

**Requirements:** Android 14+ (API 34) and a device that exposes a usable secondary
display. Cover-display behavior depends on the phone's Android and OEM build.

## Screenshots

| Lockscreen & Media | App Grid | Widgets | Cover Keyboard |
| :---: | :---: | :---: | :---: |
| ![Cover Lockscreen](docs/screenshots/cover_lockscreen.png) | ![Cover App Grid](docs/screenshots/cover_app_grid.png) | ![Cover Widgets](docs/screenshots/cover_widgets.png) | ![Cover Keyboard](docs/screenshots/cover_keyboard.png) |

## Documentation

| Guide | Purpose |
| --- | --- |
| [New Project: architecture and setup](docs/architecture/new-project.md) | Current system blueprint, ownership, lifecycle, source map, and development setup |
| [Contributing](CONTRIBUTING.md) | Issue, milestone, branch, and PR workflow |
| [Agent protocol](docs/agent-protocol.md) | Repository rules for automated contributions |
| [Module organization plan](docs/architecture/module-organization-plan.md) | Proposed package/module organization, not the current build structure |
| [Launcher accessibility migration](docs/plan-launcherAccessibilityOverlayMigration.prompt.md) | Historical migration to accessibility-owned window hosting |
| [One UI 8 overlay restyle](docs/architecture/plan-overlayOneUI8Restyle.md) | Design tokens, frosted depth tiers, squircles, and cover panel hierarchy |

The architecture guide describes implemented behavior. Older plans describe
design goals and migration stages; they are not proof that a feature has shipped.

## System architecture blueprint

```mermaid
flowchart TD
    Setup["Inner display: MainActivity / AppShell"]
    Settings["DataStore: launcher settings"]
    Engine["ForegroundService: runtime and launch policy"]
    Signals["DisplayManager, screen/lock events, foreground/call signals"]
    Host["LauncherOverlayHost: flows and callbacks"]
    Accessibility["CoverAccessibilityService: launcher window owner"]
    Surface["CoverComposeSurface: WindowManager + ComposeView"]
    Cover["Cover display: launcher UI"]
    Notifications["CoverNotificationListenerService"]
    Apps["CoverAppLauncher: ActivityOptions launch display"]

    Setup --> Settings
    Setup -->|"start / stop"| Engine
    Signals --> Engine
    Engine --> Host
    Settings --> Host
    Host --> Accessibility
    Engine -->|"show / suppress / detach"| Accessibility
    Accessibility --> Surface
    Surface --> Cover
    Notifications -->|"notifications and media"| Cover
    Notifications -->|"call state"| Engine
    Cover -->|"app selection"| Engine
    Engine --> Apps
```

The foreground service is the persistent runtime engine, **not the window
owner**. The launcher accessibility service attaches a `TYPE_ACCESSIBILITY_OVERLAY`
window on the selected display. The shared surface supplies the lifecycle and
saved-state owners that Compose needs outside an Activity.

App launches request a display through `ActivityOptions`. The runtime hides the
launcher while another app or a system prompt needs focus, then restores it when
the relevant policy allows. A foreground notification and `START_STICKY` support
recovery; neither guarantees survival of force-stop or OEM process restrictions.
See the [lifecycle details](docs/architecture/new-project.md#foreground-service-lifecycle).

## Build and install

Use Android Studio with JDK 21 and the Android SDK platform matching
`compileSdk` 37. The app targets API 37. Versions are pinned in the
[version catalog](gradle/libs.versions.toml) and
[Gradle wrapper](gradle/wrapper/gradle-wrapper.properties).

1. Clone the repository and open it in Android Studio.
2. Set `ANDROID_HOME` to your Android SDK, or set `sdk.dir` in an untracked `local.properties`.
3. Build the debug APK with the wrapper:

```sh
bash gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Install it
through Android Studio or, with an authorized device connected:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Required setup and permissions

Open the inner-display app's **Permissions** screen and complete the core
readiness checklist before starting the launcher:

- [ ] Allow notifications (`POST_NOTIFICATIONS`).
- [ ] Enable **Cover Screen OS Launcher** in Android Accessibility settings.
- [ ] Grant Cover Screen OS notification access.
- [ ] Allow the app to ignore battery optimizations.

The foreground-service start helper checks all four. Permission revocation can
stop the runtime. Battery exemption reduces restrictions; it does not prevent
every OEM background kill.

On Android 13 and newer, the system may block accessibility for an app
installed outside a trusted store. If the service is marked **Restricted
setting**, open **Settings > Apps > Cover Screen OS**, tap the menu, choose
**Allow restricted settings**, then return to **Settings > Accessibility** and
enable **Cover Screen OS Launcher**. Use the official store listing when it is
available for your device.

### Manifest declarations and service access

| Permission or declaration | How it is used |
| --- | --- |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Declared for the persistent engine; its service uses the `specialUse` type |
| `BIND_ACCESSIBILITY_SERVICE` | Guards the two accessibility service components; users enable them in Settings, not a runtime permission dialog |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Guards the notification listener; users grant notification access in Settings |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Allows the app to open the battery-exemption request |
| `RECEIVE_BOOT_COMPLETED` | Allows boot and package-update startup requests, subject to readiness and Android restrictions |
| Launcher-intent `<queries>` | Makes launchable apps visible to the app scanner without `QUERY_ALL_PACKAGES` |

**`SYSTEM_ALERT_WINDOW` is not required or declared.** Both overlays use
accessibility-service-owned windows. There is no legacy "Draw over other apps"
launcher mode.

### Optional feature access

| Permission or access | Feature |
| --- | --- |
| Separate **Cover Screen OS** input accessibility service | Cover typing fallback in other apps; not required just to run the launcher |
| Enable/select **CoverScreenOS Keyboard** in keyboard settings (`BIND_INPUT_METHOD` service guard) | System IME using the target app's `InputConnection` |
| `RECORD_AUDIO` | Voice input |
| `READ_CONTACTS` plus explicit consent in keyboard settings | Contact-name suggestions |
| `READ_MEDIA_VISUAL_USER_SELECTED` | Selected-image access offered by setup; wallpaper selection uses an image URI |
| `BLUETOOTH_CONNECT` | Bluetooth state and best-effort Quick Settings actions |
| `WRITE_SETTINGS` | Brightness control; granted through "Modify system settings" |
| `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | WiFi state and best-effort actions; Android may require opening system settings instead |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Loopback-only local Wireless ADB (`127.0.0.1` / local interface) TLS 1.3 + SPAKE2+ pairing and `NsdManager` discovery |
| `ACCESS_NOTIFICATION_POLICY` | Do Not Disturb state and Quick Settings control |
| `READ_CALENDAR` | Optional Now Brief upcoming calendar pill on the cover lock page |
| `READ_SYNC_SETTINGS`, `WRITE_SYNC_SETTINGS` | Auto-sync Quick Settings tile |
| `USE_BIOMETRIC` | System unlock bridge where available |
| `VIBRATE` | One UI linear-actuator haptic primitives (`VibratorManager` / `VibrationEffect.Composition`) |
| `WRITE_SECURE_SETTINGS` | Optional (granted via Shizuku or Wireless ADB): reboot-resilient Samsung MultiStar allowlist auto-sync and banking/DRM accessibility step-aside |

The [manifest](app/src/main/AndroidManifest.xml) is the source of truth for
declarations. Optional access is not part of the core launcher-start checklist.

## Using the launcher

Fold the phone with the runtime enabled and a usable cover display available.
The cover launcher hosts a multi-page One UI 8 surface:
- **Notifications (Page 0)**: Per-app stacked cards, `"Now"` / `"Earlier"` buckets, bidirectional swipe-to-dismiss (isolated from pager swipes), 15-minute OS snoozing, action chips, `RemoteInput` smart-reply chips, and lockscreen privacy redaction.
- **Lock & Home (Page 1)**: Customizable One UI clock styles (`Compact`, `Centered`, `Stacked One UI`) and 12h/24h format, Now Bar live activity capsule (media, timers, navigation, calls, calendar, charging), swipe-up for the 18-tile Quick Settings panel (privileged direct toggles when Shizuku/ADB is active, Samsung `sub_screen_brightness` control, native Cover Screenshot & Keep Awake), swipe-down for the OS notification shade, double-tap to lock, and a 4-slot frosted dock.
- **Widgets & App Grid (Pages 2+)**: Interactive `AppWidgetHost` page plus `3×3`, `4×3`, or `4×4` superellipse squircle app pages (including Work Profile, Private Space, Samsung Dual Messenger apps, `CoverAppFolder` groupings, and biometric-locked `hiddenPackages`) with alphabetical scrub tooltips and optional ADW/Lawnicons icon packs (`CoverIconPackLoader`).
- **Bottom Gesture Bar & Cover Recents**: Primary-pointer-locked navigation strip with system SPY pilfer recovery, velocity flick Home, stationary 260ms hold for Recents (`Auto` native-with-fallback, `Cover Switcher` carousel with Keep-Open app pinning, or `System Only`), and remappable left/right swipes (`Back`, `Recents`, `Last App` quick switch, `Shade`, `Screenshot`, `Home`).
- **Unlimited App Launching (MultiStar 50-App Bypass)**: Built-in 3-tier launch router (`Shizuku` Binder `IActivityTaskManager` -> built-in `Wireless ADB` TLS 1.3 + SPAKE2+ pairing + `shell,v2,raw:` persistent session -> `Native` `ActivityOptions`) bypasses Samsung Good Lock MultiStar's 50-app cap, provides a `flip-ctl` USB Default Config reliability doctor, supports reboot-resilient MultiStar slot-26 allowlist auto-sync (`WRITE_SECURE_SETTINGS`), and unlocks Per-App Cover Profiles (custom DPI, multi-task, per-app cover rotation lock, and banking/DRM accessibility step-aside).
- **Cover AOD, Edge Lighting & Thermal Guard**: Burn-in-safe OLED Cover AOD (`CoverAmbientDisplayLayer`) with 60s pixel shifting, brief notification rim glow (`CoverEdgeLightingOverlay`), and `CoverThermalGuard` throttling under high heat.

Use **Customize** on the inner display to configure Wallpaper, Cover Dock, Per-App Cover Profiles, Samsung One UI 8 Appearance (Samsung Color Palette dynamic wallpaper accents, `onAccent` WCAG contrast, squircle swatches, clock styles, grid density, corner radius, glassmorphism, lockscreen privacy), and Input / Cover Gestures & Recents. Changes are persisted in DataStore and observed live by the cover launcher and Dashboard live preview.

### System keyboard and clamshell input engine

Cover Screen OS features an integrated, adapted FlorisBoard keyboard engine (`keyboard3`) in `:keyboard-floris` along with an optimized NLP pipeline.

- **System IME**: Enable **CoverScreenOS Keyboard** under Android keyboard settings, then select it with the system keyboard picker. On Samsung phones, look under **General management > Keyboard list and default**. Keyboard settings allow configuring default layouts by editor field class (Text, Number, Phone, DateTime) and respect `IME_FLAG_NO_PERSONALIZED_LEARNING` (incognito mode).
- **Clamshell Layouts**: Dynamically scales within clamshell screen height constraints (38%–44% of cover display with a 34dp floor), with 1-tap toggling between compact QWERTY (with accented vowel popups), T9 9-key predictive keypad (with Enter key), numeric, and symbol layouts.
- **Gesture and Ergonomics**: Spacebar horizontal drag cursor scrub (`ExtractedText`-aware), hold-to-repeat backspace, one-handed edge anchoring (Left, Right, Full), and Android 14+ `EXTRA_IS_SENSITIVE` clipboard-safe fallback injection.
- **Advanced NLP Pipeline**: Offline Trie dictionary (`CompactTrieDictionary`), QWERTY physical-geometry-weighted fat-finger autocorrect (`SymSpellAutocorrect`), off-main DTW glide typing decoder (`DTWGlideDecoder`), and predictive T9 candidate generation (`T9PredictiveEngine`).
- **Unified Bridge**: `CoverEditorBridge` multiplexes text operations between `InputConnection` (system IME) and `AccessibilityNodeInfo` (`CoverScreenInputInjectionEngine`).

The system IME is separate from the launcher search keypad and the input
accessibility fallback. It writes through `InputConnection` and does not require
accessibility-based text injection.

## Validation

```sh
# Local JVM / Robolectric unit & Compose UI tests across both modules
bash gradlew :app:testDebugUnitTest :keyboard-floris:testDebugUnitTest

# Android Lint & debug/release APK assembly
bash gradlew :app:lintDebug :app:assembleDebug :app:assembleRelease

# Instrumented UI tests: requires a connected Android device or emulator
bash gradlew :app:connectedDebugAndroidTest
```

Real foldable hardware is required to verify cover-display routing and OEM
behavior. After launcher changes, check:

- App launches from grid, dock, and search, with correct cover bounds and input focus.
- Overlay suppression and recovery after app navigation, locking, unlocking, and calls.
- Fold/unfold and screen-off transitions without a launcher window appearing on the inner display.
- Media updates, Quick Settings fallbacks, keyboard routing, and permission revocation.
- Inner-display tasks remain usable and are not unexpectedly moved to the cover.

## Releasing

The release flow is automated through GitHub Actions:

1. **Bump the version**:
   - **GitHub Actions (recommended)**: Run the [Bump beta version workflow](.github/workflows/bump-beta.yml) by hand under Actions (`workflow_dispatch`). Enter the new version (for example `0.1.0-beta.3`) and optional issue number. The workflow updates `versionName` and `versionCode` in `app/build.gradle.kts` and opens a pull request.
   - **Local script**: Run `python3 tools/bump_version.py 0.1.0-beta.3`. This sets `versionName` and adds 1 to `versionCode`. Commit to a branch and open a pull request.
2. **Merge the pull request** to `main`.
3. **Publish the release**: Push a matching tag (`git tag v0.1.0-beta.3 && git push origin v0.1.0-beta.3`). The [Release workflow](.github/workflows/release.yml) builds and signs the APK and publishes it to GitHub Releases. Tags with a `-` are marked as pre-releases.

The Release workflow needs these repo secrets: `RELEASE_KEYSTORE_BASE64` (base64 of the keystore file), `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`. The workflow stops if the keystore secret is missing, so an unsigned APK is never published.

## Current scope

The project builds as a multi-module project comprising the primary application
module (`:app`) and the extracted clamshell keyboard library module
(`:keyboard-floris`).

Key architectural subsystems include:
- **Unlimited Cover Launch Engine (MultiStar Bypass)**: 3-tier `CoverLaunchTransportRouter` combining Tier 1 `Shizuku` (`IActivityTaskManager` Binder), Tier 2 built-in `Wireless ADB` (Android Keystore `AES-256-GCM` RSA-2048 vault, TLS 1.3 mTLS + `SO_PEERCRED` + BoringSSL Ed25519 `SPAKE2+` pairing, `NsdManager` discovery, pipelined `shell,v2,raw:` session), and Tier 3 `Native` `ActivityOptions` fallback, plus `SamsungMultiStarSyncManager` and `AccessibilityStepAsideManager`.
- **Samsung HAL, Multi-OEM & Hardware Hinge Awareness**: `FoldPostureTracker` fuses hardware `Sensor.TYPE_HINGE_ANGLE` (`0°..180°` with hysteresis, active directly inside `ForegroundService`), Jetpack `WindowInfoTracker` (`FoldingFeature`), `SamsungCoverHalBridge` (`SemFloatingFeature`, `SemWindowManager.isFolded`, One UI version introspection), and `ClamshellOemProfile` (Galaxy Z Flip, Motorola Razr Ultra, Oppo Find N Flip), paired with `OneUiHaptics` (`VibratorManager` hardware primitives) and `CoverThermalGuard`.
- **Memory-Mapped Vocabulary (mmap)**: Precompiled `BinaryTrieDictionary` uses bit-vector rank indexing over direct memory-mapped byte buffers, reducing heap RAM by ~25–35MB and eliminating GC pauses during predictive text and T9 candidate lookup.
- **Dynamic Cutout & One UI 8 Ergonomics**: Continuous superellipse `OneUiSquircleShape`, `WindowInsets.displayCutout` camera avoidance, primary-pointer-locked `BottomBarGestureRecognizer`, bidirectional sandboxed notification dismissal with OS snooze and `RemoteInput` inline replies, `CoverRecentsPanelTile` with Keep-Open app pinning, and `CoverAmbientDisplayLayer` OLED AOD.
- **Interactive Third-Party Widget Hosting**: Scoped `AppWidgetHost` container hosts external interactive widgets on a dedicated pager tile (`LocalWindowInfo` cover-display sizing, `startListening()`/`stopListening()` coupled to visibility).
- **Unified Namespaces**: Clean modularization across `:app` and `:keyboard-floris` under `com.tyejaedon.coverscreenos.*`.

New work must follow the [repository protocol](docs/agent-protocol.md): use an
issue with a milestone, create a descriptive branch before editing, and open a
linked PR. Do not work directly on `main`.
