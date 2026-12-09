# Fishing QA Companion (Android prototype)

A native Android Studio starter project for screen-only UI testing. It does not read Roblox memory, inspect game files, inject scripts, or modify Roblox. It uses Android screen capture, on-device text recognition, a small pixel detector, and Android Accessibility gestures.

## What is implemented

- Explicit Android MediaProjection consent before capture starts.
- A foreground screen-capture service (required on modern Android versions).
- On-device ML Kit OCR for `Hold to Cast`, `Tap Fast`, and `Perfect` labels.
- A pixel-based estimate of the rising aqua/green charge fill.
- A simple state machine: waiting → charging → waiting for minigame → tapping → next round.
- AccessibilityService gesture support, including a segmented continuous press that can be released after the target charge threshold is reached.
- Calibration fields for cast/tap positions, tap interval, and charge-release threshold.

## Open and run

1. Install Android Studio (current stable release) and its Android SDK components.
2. Open this folder as an existing Android Studio project.
3. Let Gradle sync. The project uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, compile SDK 35, and Java 17.
4. Run the `app` configuration on your Android phone (minimum Android 8.0 / API 26).
5. In the app, tap **Enable gesture service** and enable **Fishing QA Companion gestures** in Android Accessibility settings.
6. Tap **Start screen capture** and approve Android's screen-sharing prompt.
7. Return to the game in landscape orientation. Tap **Start automation** to enable the state machine.
8. Use **Stop automation** to immediately disable the state machine. **Stop screen capture** ends the capture service.

## Defaults inferred from the supplied recording

The sample recording is a landscape fishing UI. Starting coordinates are:

- Cast press: 55% screen width, 51% screen height.
- Tap Fast press: 47% screen width, 91% screen height.
- Charge meter scan: approximately 55.0–57.6% screen width and 32.5–58.0% screen height.
- Initial release threshold: 72% of the detected vertical fill height.
- Tap interval: 110 ms.

These are **starting values**, not universal constants. Screen aspect ratio, game UI scale, display cut-outs, and game updates can change them. The bar detector is intentionally isolated in `FishingUiDetector.kt`; adjust its normalized scan rectangle and green-color thresholds if it does not track the meter on your device.

## Important limitations / test notes

- This is a prototype, not a verified APK. It has not been compiled or run on a physical device in this environment.
- The first recording shows the charge bar and Tap Fast panel, but it does not provide enough samples to prove a universally correct release threshold or tap point. Test with automation disabled first, watch the OCR/charge diagnostic line, then adjust the threshold and coordinates.
- OCR may miss small text or transient frames. The engine uses consecutive-frame checks and a charge timeout to reduce accidental actions.
- Android Accessibility gestures are system-level touch gestures. Android may cancel an active gesture if another service or the user interacts with the screen.
- Do not use the prototype outside an experience you own or are authorized to test. Keep the Stop automation control accessible.

## Main files

- `MainActivity.kt` — setup screen, permissions, and calibration.
- `ScreenCaptureService.kt` — MediaProjection capture loop and OCR.
- `FishingUiDetector.kt` — visible label and charge-meter analysis.
- `AutomationEngine.kt` — state machine and action timing.
- `GestureAccessibilityService.kt` — Android touchscreen gestures.
- `AutomationConfig.kt` — persisted calibration and settings.

## Official Android API notes

MediaProjection on Android 14+ requires the `mediaProjection` foreground-service type and user-approved capture consent. Gesture dispatch requires an AccessibilityService configured with `canPerformGestures`.

- https://developer.android.com/develop/background-work/services/fgs/service-types#media-projection
- https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#dispatchGesture(android.accessibilityservice.GestureDescription,android.accessibilityservice.AccessibilityService.GestureResultCallback,android.os.Handler)

For command-line builds, use Gradle 8.9+ with JDK 17 and run `gradle :app:assembleDebug`. The generated APK will be at `app/build/outputs/apk/debug/app-debug.apk`.


## Fail-safe and diagnostics update

- Automation is disabled and any active hold is released after screen-analysis exceptions, three consecutive ML Kit recognition failures, a rejected/cancelled Android gesture, accessibility-service disconnection, or 10 seconds without fresh screen frames.
- Debug entries are stored privately in the app's internal files directory (`fishing_qa_debug.log`); no screenshots or screen recordings are written to the log.
- In the app, use **Copy debug log** and paste the result into the support chat when reporting a problem. **Refresh debug log** shows the latest entries; **Clear debug log** erases them.
- The log is size-limited and rotates by retaining its recent tail.
- This remains an uncompiled/unverified source prototype; build and test it on a spare/test device before relying on it.
