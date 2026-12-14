# HyperRotate

HyperRotate is an independent Android utility that displays a floating manual-rotation suggestion when Android auto-rotate is locked. It also offers an optional Shizuku control for Xiaomi/POCO devices that expose the `global hide_gesture_line` setting.

- Application ID: `com.nastas95.hyperrotate`

- Minimum Android version: Android 8.0 (API 26)

- Compile/target SDK: 35

- Java: 17

- License for original project code: MIT (see `LICENSE`)

The floating rotation glyph is based on the AOSP SystemUI rotation-suggestion vector and retains its Apache-2.0 attribution. The launcher icon is reused from the preceding project at the user's request. See `THIRD_PARTY_NOTICES.md`.

## Features

- Floating manual-rotation button with an AOSP-derived rotation glyph.

- Sensor monitoring only while the display is interactive, the keyguard is unlocked, auto-rotate is disabled, and overlay/system-write permissions are available.

- The current pending rotation is rechecked when the foreground activity changes. If an app does not support the proposed display-orientation class, the suggestion is hidden; switching to a compatible app can make the pending suggestion appear without moving the phone again.

- Required foreground-activity compatibility detection through Android Usage Access. The suggestion is hidden if the foreground activity cannot be identified or its declared orientation does not allow the target rotation.

- Shizuku controls for `hide_gesture_line=1` (hide the navigation pill) and `hide_gesture_line=0` (show it).

- Optional start of the helper after boot and after an app update.

- Battery-optimization and app-settings shortcuts.

## Permissions and privacy

### Use of AI

Generative AI tools were used as an aid during the development of HyperRotate. The Android app itself does not use AI or machine-learning models at runtime and does not send prompts, usage data, or other app data to an AI service. Its rotation suggestions are produced locally using Android's orientation sensor, system settings, and activity-orientation metadata.

### Rotation overlay and system settings

Grant **Display over other apps** and **Modify system settings**. HyperRotate uses `Settings.System.USER_ROTATION` to apply the selected rotation and does not change `ACCELEROMETER_ROTATION`; the Android auto-rotate switch remains under the user's control.

The navigation-pill controls use Shizuku's UserService to execute the equivalent of:

```
settings put global hide_gesture_line 1
settings put global hide_gesture_line 0
```

Shizuku must be installed, started and authorized separately. On non-rooted devices it normally needs to be started again after reboot. A setting already written persists without Shizuku remaining active.

### App-orientation compatibility detection

Enable **Usage Access** in Android Settings. HyperRotate needs it to identify the foreground activity before drawing the rotation button. It reads that activity's declared `screenOrientation` value and fails closed when permission, activity identity, or metadata is unavailable. The inspection runs locally; HyperRotate does not send app names or usage data over the network.

The manifest declares `QUERY_ALL_PACKAGES` because Android 11+ package-visibility filtering can otherwise prevent resolving `ActivityInfo` for an activity discovered through Usage Access. This permission is not a runtime prompt, but it is privacy-sensitive and Google Play distribution would require a policy justification/review. This source is primarily intended for direct installation/sideloading.

The compatibility check classifies the orientation declared in the activity manifest, including fixed portrait/landscape, sensor portrait/landscape, user portrait/landscape and flexible modes. Android does not expose another app's runtime `setRequestedOrientation()` state through a public API, and OEM restrictions can differ. An app that declares a flexible orientation and then locks itself dynamically may therefore not be classified correctly. If Usage Access is not granted or foreground metadata cannot be resolved, HyperRotate hides the suggestion rather than guessing. Android can also suppress third-party overlays on security-sensitive screens; apps cannot override that system decision.

`screenOrientation` declares an activity's preferred orientation. Android reports `ACTIVITY_RESUMED`, `ACTIVITY_PAUSED` and `ACTIVITY_STOPPED` usage events; HyperRotate consumes these on a worker thread and updates the foreground activity state periodically. See `docs/TECHNICAL_NOTES.md` for the decision table and limitations.

## Notifications and foreground service

The helper runs as a foreground service while enabled because it must monitor device orientation outside the app UI. Android requires a foreground-service notification object. This build does not request the Android 13+ `POST_NOTIFICATIONS` runtime permission; on Android 13+ the foreground-service information can still appear in the system Task Manager even when notification-drawer permission is denied. On earlier Android versions, the service notification may be visible in the notification drawer. The user can stop the service from that notification.

On Android 14+, the service declares the `specialUse` foreground-service type and a subtype description. Android 15 restricts some service types from being started by `BOOT_COMPLETED`; `specialUse` is not among the types listed in that restriction. OEM firmware can still impose additional restrictions, so startup failures are caught and logged.

## Autostart on POCO / HyperOS

1. Enable **Start after reboot** inside HyperRotate.

1. Grant the overlay and system-write permissions before rebooting.

1. Grant **Usage Access** as well; without it the helper will not start after boot because it cannot safely identify apps that support rotation.

1. In Xiaomi/POCO app settings, enable **Background autostart** for HyperRotate and set its battery policy to **No restrictions** if available. When Shizuku is authorized and **Start after reboot** is enabled, HyperRotate also attempts the OEM `AUTO_START` AppOp. This is not a stable Android API: verify the toggle in HyperOS, and enable it manually if the request is rejected or has no effect.

The receiver tries to start the service at boot and again when the user unlocks the phone. If startup is delayed or rejected, it schedules up to four additional attempts over roughly 15 minutes. Retries stop as soon as the foreground service starts successfully. Startup diagnostics are written to Logcat under `HyperRotateBoot`; service startup failures use `HyperRotateService`.

The service starts after boot even if Auto-rotate is currently on. It remains ready but keeps the orientation sensor disabled until the user turns Auto-rotate off. This allows later changes to the system rotation-lock setting to be detected without requiring another app launch. The receiver also attempts a restart after an app update. Android does not allow an app to restart itself after the user force-stops it; open HyperRotate manually to start it again.

Retries improve recovery from a missed or temporarily blocked boot start, but they cannot override a force-stop or guarantee that Android/HyperOS will preserve the process. The autostart switch is not a substitute for Xiaomi's Background autostart setting.

## Build

Requirements: JDK 17+, Android SDK 35, accepted SDK licences. The Gradle wrapper uses Gradle 8.9 and Android Gradle Plugin 8.7.3.

```
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The debug APK is written to:

```
app/build/outputs/apk/debug/app-debug.apk
```

It is signed with the local debug key and is not a Play Store release build.

### Publish a signed APK with GitHub Actions

The workflow at `.github/workflows/android-release.yml` runs tests, builds a signed Release APK, and attaches it to a GitHub Release. It starts when you push a tag beginning with `v` (for example, `v1.2.0`) or when you manually run **Build and publish Android APK** from the Actions tab and provide an existing tag.

Create a dedicated Android release keystore and keep a secure backup. Never commit the keystore or its passwords. Add these repository **Actions secrets** under **Settings → Secrets and variables → Actions**:

- `ANDROID_KEYSTORE_BASE64`: base64-encoded keystore file. On Linux use `base64 -w 0 hyperrotate-release.jks`; on macOS use `base64 hyperrotate-release.jks | tr -d '\n'`.

- `ANDROID_KEYSTORE_PASSWORD`: keystore password.

- `ANDROID_KEY_ALIAS`: key alias.

- `ANDROID_KEY_PASSWORD`: key password.

Keep using the same keystore for every update; Android rejects updates signed with a different key. After adding the secrets, push a version tag:

```
git tag v1.2.0
git push origin v1.2.0
```

The workflow publishes `app-release.apk`. When updating the app version in `app/build.gradle`, use a matching new tag for that release.

## Testing checklist for a POCO / HyperOS device

- Grant overlay and system-write permissions; turn off Auto-rotate and start the helper.

- Verify a suggestion appears when rotating inside an app that allows the target orientation.

- Verify it is hidden for a fixed portrait/landscape activity when Usage Access is enabled.

- Verify `sensorPortrait` and `sensorLandscape` activities allow suggestions only within their matching orientation class.

- Switch from a restrictive app to a compatible app while holding the phone in the new orientation; the pending suggestion should appear without another movement.

- Hide the navigation pill through Shizuku and verify the suggestion remains visible.

- Enable HyperRotate autostart and Background autostart, then test a full reboot.

- Verify the rotation button is hidden when Usage Access is revoked or the foreground activity is unresolved.
- Test after revoking overlay and system-write permissions.

No APK is included in this source archive. Build and device-level validation are separate steps.
