package com.nastas95.hyperrotate;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.view.Surface;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Tracks the foreground activity from UsageEvents and applies its declared orientation policy.
 * Unknown state is ineligible: HyperRotate never assumes that an unidentified app can rotate.
 */
public final class RotationCompatibility {
    private static final long INITIAL_LOOKBACK_MS = 24L * 60L * 60L * 1000L;
    private static final long EVENT_OVERLAP_MS = 1_000L;
    private static final long POLL_INTERVAL_MS = 400L;
    private static final long RETRY_INTERVAL_MS = 2_000L;
    private static final int UNKNOWN_ORIENTATION = Integer.MIN_VALUE;

    private final Context appContext;
    private final Handler mainHandler;
    private final HandlerThread workerThread;
    private final Handler workerHandler;
    private final Map<String, ActiveActivity> activeActivities = new HashMap<>();
    private final Runnable pollRunnable = this::poll;

    private volatile ActivityInfo foregroundActivityInfo;
    private volatile String foregroundActivityKey;
    private volatile boolean stateKnown;
    private volatile boolean usageAccessGranted;
    private volatile boolean started;
    private volatile boolean monitoringEnabled = true;
    private long lastQueryTimeMillis;
    private Runnable onForegroundActivityChanged;

    public RotationCompatibility(Context context, Handler mainHandler) {
        appContext = context.getApplicationContext();
        this.mainHandler = mainHandler;
        workerThread = new HandlerThread("HyperRotate-ForegroundActivity");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
    }

    public void start(Runnable callback) {
        onForegroundActivityChanged = callback;
        if (started) return;
        started = true;
        workerHandler.post(pollRunnable);
    }

    /** Rebuild foreground-activity state after unlock or service startup. */
    public void refreshForegroundActivity() {
        if (!started || !monitoringEnabled) return;
        workerHandler.post(() -> {
            if (!started || !monitoringEnabled) return;
            workerHandler.removeCallbacks(pollRunnable);
            activeActivities.clear();
            lastQueryTimeMillis = 0L;
            poll();
        });
    }

    public void setMonitoringEnabled(boolean enabled) {
        if (monitoringEnabled == enabled) return;
        monitoringEnabled = enabled;
        workerHandler.post(() -> {
            workerHandler.removeCallbacks(pollRunnable);
            activeActivities.clear();
            lastQueryTimeMillis = 0L;
            if (!enabled) {
                publish(null, null, false, hasUsageAccess(appContext));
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

    /** True only if a known foreground activity permits this specific target rotation. */
    public boolean allowsTargetRotation(int targetRotation, int currentRotation) {
        ActivityInfo info = foregroundActivityInfo;
        if (!stateKnown || !usageAccessGranted || info == null) return false;

        Configuration configuration = appContext.getResources().getConfiguration();
        boolean configPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT;
        if (!configPortrait && configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            return false;
        }
        boolean currentQuarterTurn = currentRotation == Surface.ROTATION_90
                || currentRotation == Surface.ROTATION_270;
        boolean naturalPortrait = configPortrait ^ currentQuarterTurn;
        return isTargetAllowed(info.screenOrientation, targetRotation, naturalPortrait);
    }

    /** Pure orientation policy, covered by unit tests. */
    static boolean isTargetAllowed(int requestedOrientation, int targetRotation,
                                   boolean naturalPortrait) {
        if (targetRotation < Surface.ROTATION_0 || targetRotation > Surface.ROTATION_270) {
            return false;
        }
        boolean targetIsPortrait = naturalPortrait == (targetRotation % 2 == 0);
        switch (requestedOrientation) {
            case ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_NOSENSOR:
            case ActivityInfo.SCREEN_ORIENTATION_LOCKED:
            case ActivityInfo.SCREEN_ORIENTATION_BEHIND:
                return false;
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:
            case ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT:
                return targetIsPortrait;
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE:
                return !targetIsPortrait;
            case ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED:
            case ActivityInfo.SCREEN_ORIENTATION_USER:
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR:
            case ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR:
            case ActivityInfo.SCREEN_ORIENTATION_FULL_USER:
                return true;
            default:
                return false;
        }
    }

    private void poll() {
        if (!started || !monitoringEnabled) return;
        long now = System.currentTimeMillis();
        if (!hasUsageAccess(appContext)) {
            activeActivities.clear();
            lastQueryTimeMillis = 0L;
            publish(null, null, false, false);
            schedule(RETRY_INTERVAL_MS);
            return;
        }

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
                // OEMs may temporarily reject a query. Keep the state unknown in that case.
            }
        }
        if (events == null) {
            publish(null, null, false, true);
            schedule(RETRY_INTERVAL_MS);
            return;
        }

        consume(events);
        lastQueryTimeMillis = now;
        ActiveActivity active = mostRecentlyResumed();
        ActivityInfo info = null;
        String key = null;
        if (active != null && !active.packageName.isEmpty() && !active.className.isEmpty()) {
            key = active.packageName + "/" + active.className;
            try {
                info = appContext.getPackageManager().getActivityInfo(
                        new ComponentName(active.packageName, active.className),
                        PackageManager.MATCH_DISABLED_COMPONENTS);
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                // Unresolved activity metadata must not be treated as rotation-compatible.
            }
        }
        publish(key, info, info != null, true);
        schedule(POLL_INTERVAL_MS);
    }

    private void consume(UsageEvents events) {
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
            boolean paused = (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    && type == UsageEvents.Event.MOVE_TO_BACKGROUND)
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && (type == UsageEvents.Event.ACTIVITY_PAUSED
                    || type == UsageEvents.Event.ACTIVITY_STOPPED));
            if (resumed) {
                String name = className == null ? "" : className;
                activeActivities.put(activityKey(packageName, name),
                        new ActiveActivity(packageName, name, event.getTimeStamp()));
            } else if (paused) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                        || className == null || className.isEmpty()) {
                    removePackage(packageName);
                } else {
                    activeActivities.remove(activityKey(packageName, className));
                }
            }
        }
    }

    private ActiveActivity mostRecentlyResumed() {
        ActiveActivity newest = null;
        for (ActiveActivity activity : activeActivities.values()) {
            if (newest == null || activity.resumedAt > newest.resumedAt) newest = activity;
        }
        return newest;
    }

    private void removePackage(String packageName) {
        activeActivities.entrySet().removeIf(entry ->
                entry.getValue().packageName.equals(packageName));
    }

    private void publish(String key, ActivityInfo info, boolean known, boolean access) {
        boolean changed = !Objects.equals(foregroundActivityKey, key)
                || orientationOf(foregroundActivityInfo) != orientationOf(info)
                || stateKnown != known || usageAccessGranted != access;
        foregroundActivityKey = key;
        foregroundActivityInfo = info;
        stateKnown = known;
        usageAccessGranted = access;
        if (changed && onForegroundActivityChanged != null) {
            mainHandler.post(onForegroundActivityChanged);
        }
    }

    private static int orientationOf(ActivityInfo info) {
        return info == null ? UNKNOWN_ORIENTATION : info.screenOrientation;
    }

    private static String activityKey(String packageName, String className) {
        return packageName + "/" + className;
    }

    private void schedule(long delay) {
        if (started && monitoringEnabled) workerHandler.postDelayed(pollRunnable, delay);
    }

    public static boolean hasUsageAccess(Context context) {
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        return appOps != null && appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    private static final class ActiveActivity {
        final String packageName;
        final String className;
        final long resumedAt;

        ActiveActivity(String packageName, String className, long resumedAt) {
            this.packageName = packageName;
            this.className = className;
            this.resumedAt = resumedAt;
        }
    }
}
