# Technical notes

## Foreground activity tracking

`RotationCompatibility` runs a `HandlerThread` and polls `UsageStatsManager.queryEvents()` every 1.2 seconds. It seeds the active-activity map from the preceding 24 hours on startup, then consumes a short overlapping event window incrementally. `ACTIVITY_RESUMED` adds an activity; `ACTIVITY_PAUSED` and `ACTIVITY_STOPPED` remove it. Legacy `MOVE_TO_FOREGROUND` / `MOVE_TO_BACKGROUND` events are handled for API levels before Android 10.

The most recently resumed activity still marked active is resolved to `ActivityInfo`. This is a best-effort foreground approximation, especially in split-screen, picture-in-picture and OEM-modified task modes. If Usage Access is absent or the event/activity cannot be resolved, the check is permissive so an unknown state does not suppress the manual rotation affordance.

The query is performed off the main thread. The service receives a callback when the foreground activity or its declared orientation changes and re-evaluates an already pending sensor suggestion. Sensor monitoring is not disabled just because the current activity blocks a particular target; this is important so that switching to a compatible app can reveal the pending suggestion.

## Declared orientation policy

The decision is target-aware. The target `Surface` rotation is converted to portrait/landscape using the current resource configuration and display rotation to infer the device's natural orientation.

| `ActivityInfo.screenOrientation` | Policy |
|---|---|
| `portrait`, `landscape`, `reversePortrait`, `reverseLandscape`, `nosensor`, `locked` | Suppress a different-orientation suggestion |
| `sensorPortrait`, `userPortrait` | Allow target rotations whose display class is portrait |
| `sensorLandscape`, `userLandscape` | Allow target rotations whose display class is landscape |
| `unspecified`, `user`, `behind`, `sensor`, `fullSensor`, `fullUser`, unknown | Allow; no fixed class can be established |

This policy reads the manifest's `ActivityInfo.screenOrientation`. It cannot see a running activity's private, dynamically changed `requestedOrientation` value. Android does not provide a public API for another app to read that runtime field. The feature therefore must be described as best effort, not as a perfect reproduction of SystemUI's private rotation-controller logic.

## Service lifecycle and sensor use

`RotationService` is a `specialUse` foreground service on Android 14+ because the task is a user-enabled, continuous orientation affordance and does not fit the standard media/location/data-sync categories. It creates its foreground notification promptly in `onStartCommand()`.

The orientation sensor is enabled only while all of these are true:

- The helper service is running.
- The display is interactive and the keyguard is unlocked.
- Android auto-rotate is locked (`ACCELEROMETER_ROTATION == 0`).
- Overlay and system-write permissions are granted.

The foreground activity compatibility policy is deliberately not part of this sensor-enable gate. Otherwise, moving from a restrictive app to a compatible app while the sensor is idle could never revive a pending suggestion.

The service writes only `Settings.System.USER_ROTATION` after the user taps the affordance. It does not toggle `ACCELEROMETER_ROTATION`.

## Boot and package-update autostart

`BootReceiver` checks the user's `start_after_boot` preference plus overlay/system-write permissions. If present, it starts the helper as a foreground service. It starts regardless of the current auto-rotate switch so the service can observe a later change to rotation lock; the sensor remains disabled while auto-rotate is on. Runtime exceptions from OEM background-start restrictions are caught and logged.

The project cannot inspect or change Xiaomi's proprietary Background autostart setting through a stable public API. The user must enable it in HyperOS app settings separately. Force-stop is an explicit user stop and is not auto-reversed.

## Package visibility

On Android 11+, package visibility filtering can prevent `PackageManager.getActivityInfo()` from resolving an arbitrary package discovered through Usage Access. `QUERY_ALL_PACKAGES` is declared for this core function. It is not a runtime permission and is sensitive under Google Play policy; distribution through Play would need a separate policy assessment. For personal sideloading, the app uses the permission only to resolve the current activity's orientation metadata.
