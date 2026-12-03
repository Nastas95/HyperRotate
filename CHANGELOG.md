# Changelog

## 1.2.0 (versionCode 4)

- Reworked foreground activity tracking to consume UsageEvents incrementally on a worker thread instead of repeatedly scanning a 15-minute history on the main thread.
- Added foreground activity pause/stop handling and app-switch revalidation of a pending rotation suggestion.
- Made orientation compatibility target-aware: sensor/user portrait and landscape modes are filtered by the proposed display class rather than treated as completely fixed.
- Added package visibility declaration required to resolve arbitrary ActivityInfo records on Android 11+; documented the privacy and distribution implications.
- Kept sensor monitoring active while an app-specific target is suppressed so app switching can reveal the suggestion without a new phone movement.
- Removed an unnecessary USER_ROTATION write on display change that could override the foreground activity's orientation.
- Hardened boot/service startup and overlay window lifecycle error handling.
- Added a shortcut to HyperRotate's Android app-info page for OEM-specific autostart settings.
- Added unit tests for the orientation compatibility policy, fixed the missing ProGuard config and repaired stale documentation/license references.
