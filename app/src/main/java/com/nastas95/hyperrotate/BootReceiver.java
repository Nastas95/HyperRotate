package com.nastas95.hyperrotate;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import androidx.core.content.ContextCompat;

public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "HyperRotateBoot";
    private static final String PREFERENCES = "hyperrotate_preferences";
    private static final String KEY_AUTOSTART = "start_after_boot";
    private static final String ACTION_RETRY_START =
            "com.emasideproject.hyperrotate.action.RETRY_BOOT_START";
    private static final String EXTRA_ATTEMPT = "retry_attempt";
    private static final int RETRY_REQUEST_CODE = 4219;
    // Four delayed retries after the initial boot/unlock attempt: about 0.25, 1.25,
    // 4.25 and 14.25 minutes after the first attempt (subject to Doze/OEM scheduling).
    private static final long[] RETRY_DELAYS_MS = {
            15_000L, 60_000L, 180_000L, 600_000L
    };

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        boolean isRetry = ACTION_RETRY_START.equals(action);
        boolean isBoot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_USER_UNLOCKED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || "com.htc.intent.action.QUICKBOOT_POWERON".equals(action);
        boolean isPackageReplaced = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!isRetry && !isBoot && !isPackageReplaced) return;

        boolean enabled = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTOSTART, false);
        if (!enabled) {
            cancelRetries(context);
            Log.i(TAG, "Autostart disabled; ignoring " + action);
            return;
        }

        if (RotationService.isRunning()) {
            cancelRetries(context);
            Log.i(TAG, "Rotation service already running; ignoring " + action);
            return;
        }

        int attempt = isRetry ? Math.max(1, intent.getIntExtra(EXTRA_ATTEMPT, 1)) : 0;
        scheduleNextRetry(context, attempt);

        boolean overlayGranted = Settings.canDrawOverlays(context);
        boolean writeGranted = Settings.System.canWrite(context);
        boolean usageAccessGranted = RotationCompatibility.hasUsageAccess(context);
        if (!overlayGranted || !writeGranted || !usageAccessGranted) {
            Log.w(TAG, "Startup prerequisites unavailable after " + action
                    + " (overlay=" + overlayGranted
                    + ", writeSettings=" + writeGranted
                    + ", usageAccess=" + usageAccessGranted + ")");
            return;
        }

        Intent serviceIntent = new Intent(context, RotationService.class)
                .setAction(RotationService.ACTION_START);
        try {
            ContextCompat.startForegroundService(context, serviceIntent);
            Log.i(TAG, "Requested rotation service after " + action
                    + " (attempt=" + (attempt + 1) + ")");
        } catch (RuntimeException exception) {
            // Keep the scheduled retry: some OEM builds reject the first background start.
            Log.w(TAG, "Could not restart the rotation helper after " + action
                    + " (attempt=" + (attempt + 1) + ")", exception);
        }
    }

    private static void scheduleNextRetry(Context context, int attempt) {
        if (attempt >= RETRY_DELAYS_MS.length) {
            Log.w(TAG, "Boot startup retry limit reached");
            return;
        }
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            Log.w(TAG, "AlarmManager unavailable; cannot schedule boot startup retry");
            return;
        }
        Intent retryIntent = new Intent(context, BootReceiver.class)
                .setAction(ACTION_RETRY_START)
                .putExtra(EXTRA_ATTEMPT, attempt + 1);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(context, RETRY_REQUEST_CODE,
                retryIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long triggerAt = SystemClock.elapsedRealtime() + RETRY_DELAYS_MS[attempt];
        alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt, pendingIntent);
        Log.i(TAG, "Scheduled boot startup retry " + (attempt + 1) + "/"
                + RETRY_DELAYS_MS.length + " in " + RETRY_DELAYS_MS[attempt] + " ms");
    }

    static void cancelRetries(Context context) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        Intent retryIntent = new Intent(context, BootReceiver.class).setAction(ACTION_RETRY_START);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(context, RETRY_REQUEST_CODE,
                retryIntent, PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pendingIntent == null) return;
        if (alarmManager != null) alarmManager.cancel(pendingIntent);
        pendingIntent.cancel();
        Log.i(TAG, "Cancelled pending boot startup retries");
    }
}
