package com.emasideproject.hyperrotate;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Display;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.WindowManager;

public final class RotationService extends Service {
    public static final String ACTION_START = "com.emasideproject.hyperrotate.action.START";
    public static final String ACTION_STOP = "com.emasideproject.hyperrotate.action.STOP";
    private static final String CHANNEL_ID = "hyperrotate_rotation";
    private static final int NOTIFICATION_ID = 4218;
    private static final long ORIENTATION_STABILITY_MS = 300L;
    private static final long SENSOR_WATCHDOG_SCREEN_ON_MS = 1_000L;
    private static final long SENSOR_WATCHDOG_SCREEN_OFF_MS = 10_000L;
    private static final int ORIENTATION_UNKNOWN = OrientationEventListener.ORIENTATION_UNKNOWN;
    private static volatile boolean running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private DisplayManager displayManager;
    private RotationOverlay overlay;
    private OrientationEventListener orientationListener;
    private RotationCompatibility rotationCompatibility;
    private ContentObserver settingsObserver;
    private BroadcastReceiver screenReceiver;
    private boolean screenOn;
    private boolean orientationEnabled;
    private boolean receiverRegistered;
    private int pendingRotation = -1;
    private int lastOrientationDegrees = ORIENTATION_UNKNOWN;
    private int previousDisplayRotation = Surface.ROTATION_0;

    private final Runnable evaluatePending = this::showPendingIfValid;

    /**
     * Reconciles the sensor state with Android's current interactive state.
     * The watchdog uses this instead of trusting only the SCREEN_ON/OFF broadcasts,
     * since those broadcasts and keyguard state can be observed at different times.
     */
    private final Runnable sensorWatchdog = new Runnable() {
        @Override
        public void run() {
            if (!running) return;

            syncScreenState();
            handler.postDelayed(this, screenOn
                    ? SENSOR_WATCHDOG_SCREEN_ON_MS
                    : SENSOR_WATCHDOG_SCREEN_OFF_MS);
        }
    };

    private final DisplayManager.DisplayListener displayListener =
            new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int displayId) { }
                @Override public void onDisplayRemoved(int displayId) { }

                @Override
                public void onDisplayChanged(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) return;
                    int current = getDisplayRotation();
                    int previous = previousDisplayRotation;
                    previousDisplayRotation = current;
                    if (current != previous) {
                        // The screen has already changed orientation. Do not write USER_ROTATION
                        // here: doing so can override the foreground app's own orientation.
                        lastOrientationDegrees = ORIENTATION_UNKNOWN;
                        clearSuggestion();
                    }
                }
            };

    public static boolean isRunning() {
        return running;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        WindowManager windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        overlay = new RotationOverlay(this, windowManager, this::applyRotation);
        previousDisplayRotation = getDisplayRotation();

        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        screenOn = powerManager == null || powerManager.isInteractive();

        createNotificationChannel();
        createOrientationListener();
        registerSettingsObserver();
        if (displayManager != null) {
            displayManager.registerDisplayListener(displayListener, handler);
        }
        registerScreenReceiver();

        rotationCompatibility = new RotationCompatibility(this, handler);
        rotationCompatibility.start(this::onForegroundActivityChanged);
        rotationCompatibility.setMonitoringEnabled(screenOn);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            running = false;
            handler.removeCallbacks(sensorWatchdog);
            clearSuggestion();
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }

        try {
            startAsForegroundService();
        } catch (RuntimeException exception) {
            running = false;
            handler.removeCallbacks(sensorWatchdog);
            clearSuggestion();
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        running = true;
        startSensorWatchdog();
        return START_STICKY;
    }

    private void startSensorWatchdog() {
        handler.removeCallbacks(sensorWatchdog);
        if (running) handler.post(sensorWatchdog);
    }

    private void startAsForegroundService() {
        Notification notification = createNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification createNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopIntent = new Intent(this, RotationService.class).setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.service_notification_title))
                .setContentText(getString(R.string.service_notification_text))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        getString(R.string.stop_action), stopPendingIntent).build());
        return builder.build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.service_notification_text));
        channel.setShowBadge(false);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(channel);
    }

    private void createOrientationListener() {
        orientationListener = new OrientationEventListener(this, SensorManager.SENSOR_DELAY_UI) {
            @Override
            public void onOrientationChanged(int degrees) {
                if (degrees == ORIENTATION_UNKNOWN || !canMonitorRotation()) {
                    lastOrientationDegrees = ORIENTATION_UNKNOWN;
                    clearSuggestion();
                    return;
                }
                lastOrientationDegrees = degrees;
                int target = rotationForDegrees(degrees);
                if (target == getDisplayRotation()) {
                    clearSuggestion();
                    return;
                }
                if (pendingRotation != target) {
                    pendingRotation = target;
                    handler.removeCallbacks(evaluatePending);
                    handler.postDelayed(evaluatePending, ORIENTATION_STABILITY_MS);
                }
            }
        };
    }

    private int rotationForDegrees(int degrees) {
        int nearestRotation = ((degrees + 45) / 90) % 4;
        return (4 - nearestRotation) % 4;
    }

    private void onForegroundActivityChanged() {
        if (!running || !orientationEnabled || !screenOn) return;
        if (pendingRotation >= 0) {
            showPendingIfValid();
            return;
        }
        // If the device was already held in a different orientation when the user
        // switched apps, reevaluate that position instead of waiting for another sensor move.
        if (lastOrientationDegrees != ORIENTATION_UNKNOWN) {
            int target = rotationForDegrees(lastOrientationDegrees);
            if (target != getDisplayRotation()) {
                pendingRotation = target;
                handler.removeCallbacks(evaluatePending);
                handler.postDelayed(evaluatePending, ORIENTATION_STABILITY_MS);
            }
        }
    }

    private void showPendingIfValid() {
        int target = pendingRotation;
        int current = getDisplayRotation();
        if (target < 0) {
            overlay.hide();
            return;
        }
        if (target == current) {
            clearSuggestion();
            return;
        }
        if (!canShowSuggestion(target, current)) {
            // Keep pendingRotation so that an app switch to a compatible activity can
            // make the same physical orientation eligible without moving the phone again.
            overlay.hide();
            return;
        }
        if (!overlay.isVisible() || overlay.getSuggestedRotation() != target) {
            overlay.show(current, target);
        }
    }

    private void applyRotation(int surfaceRotation) {
        int currentRotation = getDisplayRotation();
        if (surfaceRotation < Surface.ROTATION_0 || surfaceRotation > Surface.ROTATION_270
                || !canShowSuggestion(surfaceRotation, currentRotation)) {
            clearSuggestion();
            return;
        }
        try {
            boolean applied = Settings.System.putInt(getContentResolver(),
                    Settings.System.USER_ROTATION, surfaceRotation);
            if (!applied) {
                android.widget.Toast.makeText(this, R.string.operation_failed,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        } catch (SecurityException exception) {
            android.widget.Toast.makeText(this, R.string.operation_failed,
                    android.widget.Toast.LENGTH_LONG).show();
        }
        clearSuggestion();
    }

    private void registerSettingsObserver() {
        ContentResolver resolver = getContentResolver();
        settingsObserver = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange, Uri uri) {
                updateSensorState();
                if (!isRotationLocked()) clearSuggestion();
            }
        };
        resolver.registerContentObserver(Settings.System.getUriFor(
                Settings.System.ACCELEROMETER_ROTATION), false, settingsObserver);
        resolver.registerContentObserver(Settings.System.getUriFor(
                Settings.System.USER_ROTATION), false, settingsObserver);
    }

    private void registerScreenReceiver() {
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    // Honor SCREEN_OFF immediately; the watchdog independently verifies
                    // the actual interactive state in case a broadcast is delayed or missed.
                    applyScreenState(false);
                } else if (Intent.ACTION_SCREEN_ON.equals(action)
                        || Intent.ACTION_USER_PRESENT.equals(action)) {
                    // SCREEN_ON can arrive before KeyguardManager reports the unlock.
                    // The watchdog will retry updateSensorState() until the keyguard clears.
                    syncScreenState();
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenReceiver, filter);
        }
        receiverRegistered = true;
    }

    private void syncScreenState() {
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean interactive = powerManager == null || powerManager.isInteractive();
        applyScreenState(interactive);
    }

    private void applyScreenState(boolean interactive) {
        if (interactive != screenOn) {
            screenOn = interactive;
            if (!interactive) {
                lastOrientationDegrees = ORIENTATION_UNKNOWN;
                clearSuggestion();
            }
        }

        // Keep the foreground-activity monitor aligned with the real display state.
        // RotationCompatibility ignores redundant calls when its state is unchanged.
        if (rotationCompatibility != null) {
            rotationCompatibility.setMonitoringEnabled(interactive);
        }
        updateSensorState();
    }

    private void updateSensorState() {
        if (orientationListener == null) return;
        boolean shouldListen = running && canMonitorRotation();
        if (shouldListen && orientationListener.canDetectOrientation()) {
            if (!orientationEnabled) {
                orientationListener.enable();
                orientationEnabled = true;
            }
        } else {
            if (orientationEnabled) orientationListener.disable();
            orientationEnabled = false;
            clearSuggestion();
        }
    }

    /** Conditions needed to monitor the sensor; deliberately independent of app policy. */
    private boolean canMonitorRotation() {
        KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        return running
                && screenOn
                && (keyguard == null || !keyguard.isKeyguardLocked())
                && isRotationLocked()
                && Settings.canDrawOverlays(this)
                && Settings.System.canWrite(this);
    }

    private boolean canShowSuggestion(int targetRotation, int currentRotation) {
        return canMonitorRotation()
                && (rotationCompatibility == null
                || rotationCompatibility.allowsTargetRotation(targetRotation, currentRotation));
    }

    private boolean isRotationLocked() {
        return Settings.System.getInt(getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 1) == 0;
    }

    private int getDisplayRotation() {
        Display display = displayManager == null ? null
                : displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        return display == null ? Surface.ROTATION_0 : display.getRotation();
    }

    private void clearSuggestion() {
        handler.removeCallbacks(evaluatePending);
        pendingRotation = -1;
        if (overlay != null) overlay.hide();
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(sensorWatchdog);
        clearSuggestion();
        if (overlay != null) overlay.dispose();
        if (rotationCompatibility != null) rotationCompatibility.stop();
        if (orientationListener != null && orientationEnabled) orientationListener.disable();
        if (settingsObserver != null) {
            getContentResolver().unregisterContentObserver(settingsObserver);
        }
        if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        if (receiverRegistered && screenReceiver != null) unregisterReceiver(screenReceiver);
        orientationEnabled = false;
        receiverRegistered = false;
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
