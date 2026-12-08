package com.nastas95.hyperrotate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.util.Log;

import androidx.core.content.ContextCompat;

public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "HyperRotateBoot";
    private static final String PREFERENCES = "hyperrotate_preferences";
    private static final String KEY_AUTOSTART = "start_after_boot";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        boolean isBoot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || "com.htc.intent.action.QUICKBOOT_POWERON".equals(action);
        boolean isPackageReplaced = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!isBoot && !isPackageReplaced) return;

        boolean enabled = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTOSTART, false);
        if (!enabled || !Settings.canDrawOverlays(context)
                || !Settings.System.canWrite(context)
                || !RotationCompatibility.hasUsageAccess(context)) {
            return;
        }

        // Start the helper even if Auto-rotate is currently enabled. The service keeps
        // its sensor disabled until the user locks rotation, and observes later changes.
        Intent serviceIntent = new Intent(context, RotationService.class)
                .setAction(RotationService.ACTION_START);
        try {
            ContextCompat.startForegroundService(context, serviceIntent);
        } catch (RuntimeException exception) {
            // Some OEM builds impose additional background-start restrictions. Do not
            // crash the broadcast receiver; the user can start the helper from the UI.
            Log.w(TAG, "Could not restart the rotation helper after " + action, exception);
        }
    }
}
