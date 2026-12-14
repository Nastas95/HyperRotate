package com.nastas95.hyperrotate;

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
import android.util.Log;
import android.view.Display;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.WindowManager;

public final class RotationService extends Service {
    public static final String ACTION_START = "com.nastas95.hyperrotate.action.START";
    public static final String ACTION_STOP = "com.nastas95.hyperrotate.action.STOP";
    private static final String TAG = "HyperRotateService";
    private static final String CHANNEL_ID = "hyperrotate_rotation";
    private static final int NOTIFICATION_ID = 4218;
    static final int ROTATION_THRESHOLD_DEGREES = 25;
    private static final long STABILITY_DELAY_MS = 300L;
    private static final long STATE_CHECK_INTERVAL_MS = 1_000L;
    private static final int ORIENTATION_UNKNOWN = OrientationEventListener.ORIENTATION_UNKNOWN;
    private static volatile boolean running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private DisplayManager displayManager;
    private RotationOverlay overlay;
    private RotationCompatibility foreground;
    private OrientationEventListener sensor;
    private ContentObserver settingsObserver;
    private BroadcastReceiver screenReceiver;
    private boolean receiverRegistered;
    private boolean screenInteractive;
    private boolean sensorEnabled;
    private int pendingRotation = -1;
    private int lastOrientationDegrees = ORIENTATION_UNKNOWN;
    private int lastDisplayRotation = Surface.ROTATION_0;

    private final Runnable settlePending = this::updateSuggestion;
    private final Runnable stateWatchdog = new Runnable() {
        @Override public void run() {
            if (!running) return;
            syncInteractiveState();
            main.postDelayed(this, STATE_CHECK_INTERVAL_MS);
        }
    };

    private final DisplayManager.DisplayListener displayListener =
            new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) { }
                @Override public void onDisplayRemoved(int id) { }
                @Override public void onDisplayChanged(int id) {
                    if (id != Display.DEFAULT_DISPLAY) return;
                    int rotation = getDisplayRotation();
                    if (rotation == lastDisplayRotation) return;
                    lastDisplayRotation = rotation;
                    lastOrientationDegrees = ORIENTATION_UNKNOWN;
                    resetSuggestion();
                }
            };

    public static boolean isRunning() { return running; }

    @Override public void onCreate() {
        super.onCreate();
        displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        WindowManager windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        overlay = new RotationOverlay(this, windowManager, this::applyRotation);
        foreground = new RotationCompatibility(this, main);
        foreground.start(this::onForegroundChanged);
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        screenInteractive = power == null || power.isInteractive();
        lastDisplayRotation = getDisplayRotation();
        createNotificationChannel();
        createSensor();
        observeSettings();
        registerDisplayListener();
        registerScreenReceiver();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            BootReceiver.cancelRetries(this);
            stopHelper(startId);
            return START_NOT_STICKY;
        }
        try {
            Notification notification = makeNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (RuntimeException exception) {
            Log.e(TAG, "Foreground service could not start", exception);
            stopHelper(startId);
            return START_NOT_STICKY;
        }
        BootReceiver.cancelRetries(this);
        running = true;
        main.removeCallbacks(stateWatchdog);
        main.post(stateWatchdog);
        syncInteractiveState();
        if (foreground != null) foreground.refreshForegroundActivity();
        updateSensorState();
        return START_STICKY;
    }

    private void stopHelper(int startId) {
        running = false;
        main.removeCallbacks(stateWatchdog);
        resetSuggestion();
        stopSelfResult(startId);
    }

    private void createSensor() {
        sensor = new OrientationEventListener(this, SensorManager.SENSOR_DELAY_UI) {
            @Override public void onOrientationChanged(int degrees) {
                if (degrees == ORIENTATION_UNKNOWN || !mayMonitorSensor()) {
                    lastOrientationDegrees = ORIENTATION_UNKNOWN;
                    if (!mayMonitorSensor()) {
                        resetSuggestion();
                    }
                    return;
                }
                lastOrientationDegrees = degrees;
                int target = rotationForDegrees(degrees);
                int current = getDisplayRotation();

                if (target < 0 || target == current) {
                    if (pendingRotation != -1) {
                        pendingRotation = -1;
                        main.removeCallbacks(settlePending);
                    }
                    if (overlay != null && overlay.isVisible()) {
                        overlay.hide();
                    }
                    return;
                }

                if (target != pendingRotation) {
                    pendingRotation = target;
                    main.removeCallbacks(settlePending);
                    main.postDelayed(settlePending, STABILITY_DELAY_MS);
                }
            }
        };
    }

    static int rotationForDegrees(int degrees) {
        if (degrees < 0 || degrees >= 360) return -1;
        int nearestSector = ((degrees + 45) / 90) % 4;
        int cardinalAngle = nearestSector * 90;
        int rawDiff = Math.abs(degrees - cardinalAngle);
        int diff = rawDiff > 180 ? 360 - rawDiff : rawDiff;
        if (diff > ROTATION_THRESHOLD_DEGREES) return -1;
        return (4 - nearestSector) % 4;
    }

    private void onForegroundChanged() {
        if (!running || !sensorEnabled || !screenInteractive) return;
        updateSuggestion();
    }

    private void updateSuggestion() {
        int target = pendingRotation;
        int current = getDisplayRotation();
        if (target < 0 || target == current || !mayMonitorSensor()) {
            if (target == current) pendingRotation = -1;
            overlay.hide();
            return;
        }
        if (foreground == null || !foreground.allowsTargetRotation(target, current)) {
            // Keep the physical proposal pending; the next foreground-activity event
            // rechecks it without requiring the user to move the phone again.
            Log.d(TAG, "Suggestion suppressed: foreground activity is unknown or does not allow target rotation " + target);
            overlay.hide();
            return;
        }
        if (!overlay.isVisible() || overlay.getSuggestedRotation() != target) {
            if (!overlay.show(current, target)) {
                main.removeCallbacks(settlePending);
                main.postDelayed(settlePending, STATE_CHECK_INTERVAL_MS);
            }
        }
    }

    private void applyRotation(int target) {
        int current = getDisplayRotation();
        if (target < Surface.ROTATION_0 || target > Surface.ROTATION_270
                || !mayMonitorSensor() || foreground == null
                || !foreground.allowsTargetRotation(target, current)) {
            resetSuggestion();
            return;
        }
        try {
            if (!Settings.System.putInt(getContentResolver(),
                    Settings.System.USER_ROTATION, target)) {
                Log.e(TAG, "Android rejected USER_ROTATION=" + target);
                android.widget.Toast.makeText(this, R.string.operation_failed,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        } catch (SecurityException exception) {
            Log.e(TAG, "Missing permission to change USER_ROTATION", exception);
            android.widget.Toast.makeText(this, R.string.operation_failed,
                    android.widget.Toast.LENGTH_LONG).show();
        }
        resetSuggestion();
    }

    private void observeSettings() {
        ContentResolver resolver = getContentResolver();
        settingsObserver = new ContentObserver(main) {
            @Override public void onChange(boolean selfChange, Uri uri) {
                updateSensorState();
                if (!rotationLocked()) resetSuggestion();
            }
        };
        resolver.registerContentObserver(Settings.System.getUriFor(
                Settings.System.ACCELEROMETER_ROTATION), false, settingsObserver);
        resolver.registerContentObserver(Settings.System.getUriFor(
                Settings.System.USER_ROTATION), false, settingsObserver);
    }

    private void registerDisplayListener() {
        if (displayManager != null) displayManager.registerDisplayListener(displayListener, main);
    }

    private void registerScreenReceiver() {
        screenReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    setInteractive(false);
                } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    syncInteractiveState();
                } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                    syncInteractiveState();
                    if (foreground != null) foreground.refreshForegroundActivity();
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

    private void syncInteractiveState() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        setInteractive(power == null || power.isInteractive());
    }

    private void setInteractive(boolean interactive) {
        if (screenInteractive != interactive) {
            screenInteractive = interactive;
            if (!interactive) {
                lastOrientationDegrees = ORIENTATION_UNKNOWN;
                resetSuggestion();
            }
        }
        if (foreground != null) foreground.setMonitoringEnabled(interactive);
        updateSensorState();
    }

    private void updateSensorState() {
        if (sensor == null) return;
        boolean shouldEnable = running && mayMonitorSensor() && sensor.canDetectOrientation();
        if (shouldEnable == sensorEnabled) return;
        sensorEnabled = shouldEnable;
        if (sensorEnabled) sensor.enable();
        else {
            sensor.disable();
            resetSuggestion();
        }
    }

    private boolean mayMonitorSensor() {
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return running && screenInteractive
                && (keyguard == null || !keyguard.isKeyguardLocked())
                && rotationLocked()
                && Settings.canDrawOverlays(this)
                && Settings.System.canWrite(this);
    }

    private boolean rotationLocked() {
        return Settings.System.getInt(getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 1) == 0;
    }

    private int getDisplayRotation() {
        Display display = displayManager == null ? null
                : displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        return display == null ? Surface.ROTATION_0 : display.getRotation();
    }

    private void resetSuggestion() {
        main.removeCallbacks(settlePending);
        pendingRotation = -1;
        lastOrientationDegrees = ORIENTATION_UNKNOWN;
        if (overlay != null) overlay.hide();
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

    private Notification makeNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, RotationService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.service_notification_title))
                .setContentText(getString(R.string.service_notification_text))
                .setContentIntent(content).setOngoing(true).setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        getString(R.string.stop_action), stopPending).build())
                .build();
    }

    @Override public void onDestroy() {
        running = false;
        main.removeCallbacks(stateWatchdog);
        resetSuggestion();
        if (overlay != null) overlay.dispose();
        if (foreground != null) foreground.stop();
        if (sensor != null && sensorEnabled) sensor.disable();
        if (settingsObserver != null) {
            getContentResolver().unregisterContentObserver(settingsObserver);
        }
        if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        if (receiverRegistered && screenReceiver != null) unregisterReceiver(screenReceiver);
        sensorEnabled = false;
        receiverRegistered = false;
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
