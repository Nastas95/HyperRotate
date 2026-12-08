# Technical notes

## Foreground activity tracking

`RotationCompatibility` runs a `HandlerThread` and polls `UsageStatsManager.queryEvents()` every 400 ms. It seeds the active-activity map from the preceding 24 hours on startup, then consumes a short overlapping event window incrementally. `ACTIVITY_RESUMED` adds an activity; `ACTIVITY_PAUSED` and `ACTIVITY_STOPPED` remove it. Legacy `MOVE_TO_FOREGROUND` / `MOVE_TO_BACKGROUND` events are handled for API levels before Android 10.

The most recently resumed activity still marked active is resolved to `ActivityInfo`. This is a best-effort foreground approximation, especially in split-screen, picture-in-picture and OEM-modified task modes. Usage Access is required. If permission, event state or activity metadata is unavailable, the state is unknown and the suggestion is hidden.

The query is performed off the main thread. The service receives a callback when the foreground activity or its declared orientation changes and re-evaluates an already pending sensor suggestion. Sensor monitoring is not disabled just because the current activity blocks a particular target; switching to a compatible app can reveal the same pending suggestion without another phone movement.

## Declared orientation policy

The decision is target-aware. The target `Surface` rotation is converted to portrait/landscape using the current resource configuration and display rotation to infer the device's natural orientation.

| `ActivityInfo.screenOrientation` | Policy |
|---|---|
| `portrait`, `landscape`, `reversePortrait`, `reverseLandscape`, `nosensor`, `locked` | Suppress a different-orientation suggestion |
| `sensorPortrait`, `userPortrait` | Allow target rotations whose display class is portrait |
| `sensorLandscape`, `userLandscape` | Allow target rotations whose display class is landscape |
| `unspecified`, `user`, `sensor`, `fullSensor`, `fullUser` | Allow; no fixed class is declared |
| `behind`, unknown, or unresolved | Suppress; the app cannot establish support safely |

This policy reads the manifest's `ActivityInfo.screenOrientation`. It cannot see a running activity's private, dynamically changed `requestedOrientation` value. Android does not provide a public API for another app to read that runtime field. Activities that dynamically lock orientation while declaring a flexible manifest mode cannot be identified reliably. Android may also suppress overlays on sensitive screens; apps cannot override that system decision.

## Service lifecycle and sensor use

`RotationService` is a `specialUse` foreground service on Android 14+ because the task is a user-enabled, continuous orientation affordance and does not fit the standard media/location/data-sync categories. It creates its foreground notification promptly in `onStartCommand()`.

The orientation sensor is enabled only while all of these are true:

- The helper service is running.
- The display is interactive and the keyguard is unlocked.
- Android auto-rotate is locked (`ACCELEROMETER_ROTATION == 0`).
- Overlay and system-write permissions are granted.

The foreground activity compatibility policy is deliberately not part of this sensor-enable gate. Otherwise, moving from a restrictive app to a compatible app while the sensor is idle could never revive a pending suggestion.

`RotationOverlay.show()` reports whether `WindowManager.addView()` succeeded. Failed insertions are logged and retried while the same eligible suggestion remains pending. An unresolved or incompatible foreground activity never triggers `addView()`.

The service writes only `Settings.System.USER_ROTATION` after the user taps the affordance. It does not toggle `ACCELEROMETER_ROTATION`.

## Boot and package-update autostart

`BootReceiver` handles `BOOT_COMPLETED`, `USER_UNLOCKED`, package replacement and supported quick-boot actions. It checks the user's `start_after_boot` preference plus Usage Access, overlay and system-write permissions, then starts the helper as a foreground service regardless of the current auto-rotate switch. If the service has not entered foreground successfully, an `AlarmManager` retry chain makes up to four additional attempts at 15 seconds, 1 minute, 3 minutes and 10 minutes after the preceding attempt. Retries use `setAndAllowWhileIdle`, are cancelled after successful foreground startup, and are also cancelled when the user explicitly stops the helper. The alarm is transient and is recreated by the receiver after each reboot.

The foreground-activity tracker is refreshed when the service starts and after `USER_PRESENT` so it rebuilds its UsageEvents state after unlock.

When the internal boot-start preference is enabled, the Shizuku setup flow also runs `appops set <package> AUTO_START allow`. This OEM AppOp is not part of Android's stable public API; a successful command exit is only a best-effort request, so the user must verify the HyperOS toggle and use its settings page if it remains off. Startup skips and exceptions are logged under `HyperRotateBoot`; service foreground-start failures are logged under `HyperRotateService`. Alarm delivery and background service starts remain subject to OS and OEM policy, so retries improve recovery but cannot guarantee survival. Force-stop is an explicit user stop and is not auto-reversed.

## Package visibility

On Android 11+, package visibility filtering can prevent `PackageManager.getActivityInfo()` from resolving an arbitrary package discovered through Usage Access. `QUERY_ALL_PACKAGES` is declared for this core function. It is not a runtime permission and is sensitive under Google Play policy; distribution through Play would need a separate policy assessment. For personal sideloading, the app uses the permission only to resolve the current activity's orientation metadata.
