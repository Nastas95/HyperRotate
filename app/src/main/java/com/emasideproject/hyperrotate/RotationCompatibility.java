package com.emasideproject.hyperrotate;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.Configuration;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.view.Surface;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Best-effort foreground-activity orientation inspection.
 *
 * Usage events are consumed incrementally on a worker thread. This avoids querying a
 * 15-minute event window from the main thread on every sensor callback and keeps a
 * long-running foreground activity known even when it has not emitted a new RESUMED event.
 */
public final class RotationCompatibility {
    private static final long INITIAL_LOOKBACK_MS = 24L * 60L * 60L * 1000L;
    private static final long EVENT_OVERLAP_MS = 1_500L;
    private static final long POLL_INTERVAL_MS = 1_200L;
    private static final long RETRY_INTERVAL_MS = 5_000L;
    private static final int UNKNOWN_ORIENTATION = Integer.MIN_VALUE;

    private final Context appContext;
    private final Handler mainHandler;
    private final HandlerThread workerThread;
    private final Handler workerHandler;
    private final Map<String, ActiveActivity> activeActivities = new HashMap<>();
    private final Runnable pollRunnable = this::pollUsageEvents;

    private volatile ActivityInfo foregroundActivityInfo;
    private volatile String foregroundActivityKey;
    private volatile boolean usageAccessGranted;
    private long lastQueryTimeMillis;
    private volatile boolean started;
    private volatile boolean monitoringEnabled = true;
    private Runnable onForegroundActivityChanged;

    public RotationCompatibility(Context context, Handler mainHandler) {
        appContext = context.getApplicationContext();
        this.mainHandler = mainHandler;
        workerThread = new HandlerThread("HyperRotate-UsageEvents");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
    }

    public void start(Runnable callback) {
        onForegroundActivityChanged = callback;
        if (started) return;
        started = true;
        workerHandler.post(pollRunnable);
    }

    public void setMonitoringEnabled(boolean enabled) {
        if (monitoringEnabled == enabled) return;
        monitoringEnabled = enabled;
        workerHandler.post(() -> {
            workerHandler.removeCallbacks(pollRunnable);
            if (!enabled) {
                activeActivities.clear();
                lastQueryTimeMillis = 0L;
                foregroundActivityKey = null;
                foregroundActivityInfo = null;
            } else if (started) {
                workerHandler.post(pollRunnable);
            }
        });
    }

    public void stop() {
        started = false;
        monitoringEnabled = false;
        workerHandler.removeCallbacks(pollRunnable);
        workerThread.quitSafely();
    }

    /** Returns true when the known foreground activity permits the requested display class. */
    public boolean allowsTargetRotation(int targetRotation, int currentRotation) {
        ActivityInfo info = foregroundActivityInfo;
        if (!usageAccessGranted || info == null) return true;

        Configuration configuration = appContext.getResources().getConfiguration();
        boolean currentConfigPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT;
        if (configuration.orientation != Configuration.ORIENTATION_PORTRAIT
                && configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            return true;
        }

        boolean currentQuarterTurn = currentRotation == Surface.ROTATION_90
                || currentRotation == Surface.ROTATION_270;
        boolean naturalPortrait = currentConfigPortrait ^ currentQuarterTurn;
        return isTargetAllowed(info.screenOrientation, targetRotation, naturalPortrait);
    }

    /** Package-private pure decision function, also covered by unit tests. */
    static boolean isTargetAllowed(int requestedOrientation, int targetRotation,
                                   boolean naturalPortrait) {
        if (targetRotation < Surface.ROTATION_0 || targetRotation > Surface.ROTATION_270) {
            return true;
        }
        boolean targetIsPortrait = naturalPortrait == (targetRotation % 2 == 0);
        switch (requestedOrientation) {
            // These declarations constrain the activity to one orientation, or to the
            // orientation it had when locked. Do not offer a manual rotation that the
            // activity itself has asked Android not to perform.
            case ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_NOSENSOR:
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_LOCKED:
                return false;

            // Sensor/user portrait and landscape modes allow rotation inside their
            // requested class but not across to the other class.
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT:
                return targetIsPortrait;
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE:
                return !targetIsPortrait;

            // These modes are not a fixed portrait/landscape restriction.
            case ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED:
            case ActivityInfo.SCREEN_ORIENTATION_USER:
            case ActivityInfo.SCREEN_ORIENTATION_BEHIND:
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR:
            case ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR:
            case ActivityInfo.SCREEN_ORIENTATION_FULL_USER:
            default:
                return true;
        }
    }

    private void pollUsageEvents() {
        if (!started || !monitoringEnabled) return;
        long now = System.currentTimeMillis();
        boolean previousUsageAccessGranted = usageAccessGranted;
        if (lastQueryTimeMillis > now) {
            activeActivities.clear();
            lastQueryTimeMillis = 0L;
        }
        boolean hasAccess = hasUsageAccess(appContext);
        ActivityInfo nextInfo = null;
        String nextKey = null;
        long nextDelay = POLL_INTERVAL_MS;

        if (!hasAccess) {
            nextDelay = RETRY_INTERVAL_MS;
            activeActivities.clear();
            lastQueryTimeMillis = 0L;
            usageAccessGranted = false;
        } else {
            UsageStatsManager manager = (UsageStatsManager) appContext.getSystemService(
                    Context.USAGE_STATS_SERVICE);
            UsageEvents events = null;
            if (manager != null) {
                long begin = lastQueryTimeMillis == 0L
                        ? Math.max(0L, now - INITIAL_LOOKBACK_MS)
                        : Math.max(0L, lastQueryTimeMillis - EVENT_OVERLAP_MS);
                try {
                    events = manager.queryEvents(begin, now);
                } catch (RuntimeException ignored) {
                    // OEM implementations can reject Usage Access queries while locked.
                }
            }

            if (events == null) {
                nextDelay = RETRY_INTERVAL_MS;
            } else {
                consumeEvents(events);
                lastQueryTimeMillis = now;
                usageAccessGranted = true;
                ActiveActivity active = mostRecentlyResumedActivity();
                if (active != null && active.className != null && !active.className.isEmpty()) {
                    nextKey = active.packageName + "/" + active.className;
                    try {
                        nextInfo = appContext.getPackageManager().getActivityInfo(
                                new ComponentName(active.packageName, active.className), 0);
                    } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                        // Unknown activity metadata must not suppress a valid suggestion.
                    }
                }
            }
        }

        String newKey = nextKey;
        int oldOrientation = foregroundActivityInfo == null
                ? UNKNOWN_ORIENTATION : foregroundActivityInfo.screenOrientation;
        int newOrientation = nextInfo == null ? UNKNOWN_ORIENTATION : nextInfo.screenOrientation;
        boolean changed = previousUsageAccessGranted != usageAccessGranted
                || !Objects.equals(foregroundActivityKey, newKey)
                || oldOrientation != newOrientation;
        foregroundActivityKey = newKey;
        foregroundActivityInfo = nextInfo;
        if (changed && onForegroundActivityChanged != null) {
            mainHandler.post(onForegroundActivityChanged);
        }

        if (started && monitoringEnabled) workerHandler.postDelayed(pollRunnable, nextDelay);
    }

    private void consumeEvents(UsageEvents events) {
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(event);
            int type = event.getEventType();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && (type == UsageEvents.Event.DEVICE_SHUTDOWN
                    || type == UsageEvents.Event.DEVICE_STARTUP)) {
                activeActivities.clear();
                continue;
            }

            String packageName = event.getPackageName();
            if (packageName == null || packageName.isEmpty()) continue;
            String className = event.getClassName();

            boolean resumed = type == UsageEvents.Event.MOVE_TO_FOREGROUND
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && type == UsageEvents.Event.ACTIVITY_RESUMED);
            boolean legacyBackground = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    && type == UsageEvents.Event.MOVE_TO_BACKGROUND;
            boolean paused = legacyBackground
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && (type == UsageEvents.Event.ACTIVITY_PAUSED
                    || type == UsageEvents.Event.ACTIVITY_STOPPED));

            if (resumed) {
                String key = activityKey(packageName, className);
                activeActivities.put(key, new ActiveActivity(packageName, className,
                        event.getTimeStamp()));
            } else if (paused) {
                if (legacyBackground || className == null || className.isEmpty()) {
                    removePackageActivities(packageName);
                } else {
                    activeActivities.remove(activityKey(packageName, className));
                }
            }
        }
    }

    private ActiveActivity mostRecentlyResumedActivity() {
        ActiveActivity newest = null;
        for (ActiveActivity candidate : activeActivities.values()) {
            if (newest == null || candidate.resumedAtMillis > newest.resumedAtMillis) {
                newest = candidate;
            }
        }
        return newest;
    }

    private void removePackageActivities(String packageName) {
        activeActivities.entrySet().removeIf(entry ->
                entry.getValue().packageName.equals(packageName));
    }

    private static String activityKey(String packageName, String className) {
        return packageName + "/" + (className == null ? "" : className);
    }

    private static boolean hasUsageAccess(Context context) {
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private static final class ActiveActivity {
        final String packageName;
        final String className;
        final long resumedAtMillis;

        ActiveActivity(String packageName, String className, long resumedAtMillis) {
            this.packageName = packageName;
            this.className = className;
            this.resumedAtMillis = resumedAtMillis;
        }
    }
}
