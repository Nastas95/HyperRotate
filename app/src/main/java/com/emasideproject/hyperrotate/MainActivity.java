package com.emasideproject.hyperrotate;

import static android.content.pm.PackageManager.PERMISSION_GRANTED;

import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.emasideproject.hyperrotate.privileged.IHyperRotateUserService;
import com.emasideproject.hyperrotate.privileged.PrivilegedUserService;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.textview.MaterialTextView;

import rikka.shizuku.Shizuku;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends AppCompatActivity {
    private static final int SHIZUKU_PERMISSION_REQUEST = 4102;
    private static final String PREFERENCES = "hyperrotate_preferences";
    private static final String KEY_AUTOSTART = "start_after_boot";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ActivityResultLauncher<Intent> overlayPermissionLauncher;
    private ActivityResultLauncher<Intent> writeSettingsLauncher;
    private ActivityResultLauncher<Intent> batterySettingsLauncher;
    private MaterialButton serviceButton;
    private MaterialTextView serviceStatus;
    private MaterialTextView rotationStatus;
    private MaterialTextView shizukuStatus;
    private MaterialTextView pillStatus;
    private MaterialTextView usageAccessHelp;
    private MaterialButton overlayPermissionButton;
    private MaterialButton writePermissionButton;
    private MaterialButton usageAccessButton;
    private MaterialButton batteryButton;
    private MaterialButton appSettingsButton;
    private SwitchCompat autostartSwitch;
    private Shizuku.UserServiceArgs userServiceArgs;
    private IHyperRotateUserService userService;
    private boolean userServiceBinding;
    private int pendingHiddenValue = -1;

    private final Shizuku.OnBinderReceivedListener binderReceivedListener =
            () -> runOnUiThread(this::refreshShizukuStatus);
    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> runOnUiThread(() -> {
        userService = null;
        userServiceBinding = false;
        refreshShizukuStatus();
    });
    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
            (requestCode, grantResult) -> {
                if (requestCode != SHIZUKU_PERMISSION_REQUEST) return;
                if (grantResult == PERMISSION_GRANTED && pendingHiddenValue >= 0) {
                    bindPrivilegedService();
                } else {
                    pendingHiddenValue = -1;
                    runOnUiThread(() -> toast(R.string.shizuku_permission_denied));
                }
            };

    private final ServiceConnection userServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            userService = IHyperRotateUserService.Stub.asInterface(binder);
            userServiceBinding = false;
            if (pendingHiddenValue >= 0) executePillChange();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            userService = null;
            userServiceBinding = false;
            refreshShizukuStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        DynamicColors.applyToActivityIfAvailable(this);
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        overlayPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> refreshState());
        writeSettingsLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> refreshState());
        batterySettingsLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> refreshState());
        userServiceArgs = new Shizuku.UserServiceArgs(new ComponentName(
                BuildConfig.APPLICATION_ID, PrivilegedUserService.class.getName()))
                .tag("hyperrotate-gesture-setting")
                .daemon(false)
                .processNameSuffix("privileged")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionResultListener);
        setContentView(buildContent());
        refreshState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshState();
    }

    private View buildContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(20), dp(20), dp(24));
        scroll.addView(content);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        ImageView appIcon = new ImageView(this);
        appIcon.setImageResource(R.mipmap.ic_launcher);
        appIcon.setContentDescription(getString(R.string.app_name));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        iconParams.setMarginEnd(dp(14));
        header.addView(appIcon, iconParams);
        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        MaterialTextView title = text(getString(R.string.app_name), 26, true);
        titleBlock.addView(title, matchWrap());
        MaterialTextView tagline = text(getString(R.string.tagline), 14, false);
        tagline.setAlpha(0.72f);
        titleBlock.addView(tagline, matchWrap());
        header.addView(titleBlock, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        content.addView(header, matchWrap());

        LinearLayout rotation = section(content, R.string.rotation_section);
        serviceStatus = text("", 14, false);
        rotation.addView(serviceStatus, matchWrap());
        rotationStatus = text("", 14, false);
        LinearLayout.LayoutParams rotationStatusParams = matchWrap();
        rotationStatusParams.topMargin = dp(6);
        rotation.addView(rotationStatus, rotationStatusParams);
        serviceButton = primaryButton(R.string.enable_rotation);
        LinearLayout.LayoutParams serviceButtonParams = matchWrap();
        serviceButtonParams.topMargin = dp(14);
        rotation.addView(serviceButton, serviceButtonParams);
        serviceButton.setOnClickListener(view -> toggleRotationService());

        LinearLayout permissions = section(content, R.string.permissions_section);
        overlayPermissionButton = button(R.string.overlay_permission);
        writePermissionButton = button(R.string.write_permission);
        usageAccessButton = button(R.string.usage_access_permission);
        addButton(permissions, overlayPermissionButton);
        addButton(permissions, writePermissionButton);
        addButton(permissions, usageAccessButton);
        overlayPermissionButton.setOnClickListener(view -> requestOverlayPermission());
        writePermissionButton.setOnClickListener(view -> requestWritePermission());
        usageAccessButton.setOnClickListener(view -> openUsageAccessSettings());
        usageAccessHelp = text(getString(R.string.usage_access_unset), 13, false);
        usageAccessHelp.setAlpha(0.76f);
        LinearLayout.LayoutParams usageHelpParams = matchWrap();
        usageHelpParams.topMargin = dp(7);
        permissions.addView(usageAccessHelp, usageHelpParams);

        LinearLayout pill = section(content, R.string.shizuku_section);
        pillStatus = text("", 14, false);
        pill.addView(pillStatus, matchWrap());
        shizukuStatus = text("", 14, false);
        LinearLayout.LayoutParams shizukuStatusParams = matchWrap();
        shizukuStatusParams.topMargin = dp(6);
        pill.addView(shizukuStatus, shizukuStatusParams);
        MaterialButton hidePill = button(R.string.hide_pill);
        MaterialButton showPill = button(R.string.show_pill);
        addButton(pill, hidePill);
        addButton(pill, showPill);
        hidePill.setOnClickListener(view -> requestPillChange(1));
        showPill.setOnClickListener(view -> requestPillChange(0));
        MaterialTextView shizukuHelp = text(getString(R.string.shizuku_help), 13, false);
        shizukuHelp.setAlpha(0.76f);
        LinearLayout.LayoutParams helpParams = matchWrap();
        helpParams.topMargin = dp(10);
        pill.addView(shizukuHelp, helpParams);
        MaterialButton getShizuku = button(R.string.open_shizuku);
        addButton(pill, getShizuku);
        getShizuku.setOnClickListener(view -> openShizukuDownload());

        LinearLayout background = section(content, R.string.battery_section);
        batteryButton = button(R.string.battery_button);
        addButton(background, batteryButton);
        batteryButton.setOnClickListener(view -> openBatterySettings());
        MaterialTextView batteryCaveat = text(getString(R.string.battery_caveat), 13, false);
        batteryCaveat.setAlpha(0.76f);
        LinearLayout.LayoutParams caveatParams = matchWrap();
        caveatParams.topMargin = dp(7);
        background.addView(batteryCaveat, caveatParams);
        autostartSwitch = new SwitchCompat(this);
        autostartSwitch.setText(R.string.autostart_title);
        autostartSwitch.setTextSize(15);
        autostartSwitch.setChecked(getPreferences().getBoolean(KEY_AUTOSTART, false));
        LinearLayout.LayoutParams switchParams = matchWrap();
        switchParams.topMargin = dp(14);
        background.addView(autostartSwitch, switchParams);
        autostartSwitch.setOnCheckedChangeListener((buttonView, checked) ->
                getPreferences().edit().putBoolean(KEY_AUTOSTART, checked).apply());
        MaterialTextView autostartHelp = text(getString(R.string.autostart_summary), 13, false);
        autostartHelp.setAlpha(0.76f);
        background.addView(autostartHelp, matchWrap());
        MaterialTextView hyperOsHelp = text(getString(R.string.hyperos_help), 13, false);
        hyperOsHelp.setAlpha(0.76f);
        LinearLayout.LayoutParams hyperOsParams = matchWrap();
        hyperOsParams.topMargin = dp(10);
        background.addView(hyperOsHelp, hyperOsParams);
        appSettingsButton = button(R.string.open_app_settings);
        addButton(background, appSettingsButton);
        appSettingsButton.setOnClickListener(view -> openAppDetailsSettings());

        return scroll;
    }

    private LinearLayout section(LinearLayout parent, int titleResource) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(18));
        card.setCardElevation(0);
        card.setStrokeWidth(dp(1));
        card.setStrokeColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOutlineVariant, 0x33000000));
        card.setCardBackgroundColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceContainerLow, 0xFFF5F3FA));
        LinearLayout inside = new LinearLayout(this);
        inside.setOrientation(LinearLayout.VERTICAL);
        inside.setPadding(dp(16), dp(14), dp(16), dp(15));
        MaterialTextView heading = text(getString(titleResource), 18, true);
        inside.addView(heading, matchWrap());
        card.addView(inside);
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(12);
        parent.addView(card, params);
        return inside;
    }

    private void addButton(LinearLayout parent, MaterialButton button) {
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(7);
        parent.addView(button, params);
    }

    private MaterialButton button(int labelResource) {
        MaterialButton button = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(labelResource);
        button.setAllCaps(false);
        button.setTextSize(14);
        return button;
    }

    private MaterialButton primaryButton(int labelResource) {
        MaterialButton button = new MaterialButton(this);
        button.setText(labelResource);
        button.setAllCaps(false);
        button.setTextSize(14);
        return button;
    }

    private MaterialTextView text(String value, int sizeSp, boolean bold) {
        MaterialTextView view = new MaterialTextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        if (bold) view.setTypeface(view.getTypeface(), android.graphics.Typeface.BOLD);
        return view;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private void toggleRotationService() {
        if (RotationService.isRunning()) {
            startService(new Intent(this, RotationService.class).setAction(RotationService.ACTION_STOP));
            refreshStateLater();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission();
            return;
        }
        if (!Settings.System.canWrite(this)) {
            requestWritePermission();
            return;
        }
        if (Settings.System.getInt(getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 1) != 0) {
            toast(R.string.rotation_lock_off);
            return;
        }
        try {
            ContextCompat.startForegroundService(this,
                    new Intent(this, RotationService.class).setAction(RotationService.ACTION_START));
            refreshStateLater();
        } catch (RuntimeException exception) {
            toast(R.string.operation_failed);
        }
    }

    private void requestOverlayPermission() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        overlayPermissionLauncher.launch(intent);
    }

    private void requestWritePermission() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        writeSettingsLauncher.launch(intent);
    }

    private void openUsageAccessSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (RuntimeException exception) {
            toast(R.string.operation_failed);
        }
    }

    private void openAppDetailsSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (RuntimeException exception) {
            toast(R.string.operation_failed);
        }
    }

    private void openBatterySettings() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName())) {
            toast(R.string.battery_exempt);
            return;
        }
        try {
            Intent request = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            batterySettingsLauncher.launch(request);
        } catch (RuntimeException exception) {
            try {
                batterySettingsLauncher.launch(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (RuntimeException ignored) {
                toast(R.string.operation_failed);
            }
        }
    }

    private void requestPillChange(int hidden) {
        pendingHiddenValue = hidden;
        try {
            if (!Shizuku.pingBinder()) {
                pendingHiddenValue = -1;
                toast(R.string.shizuku_unavailable);
                return;
            }
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 10) {
                pendingHiddenValue = -1;
                toast(R.string.shizuku_too_old);
                return;
            }
            if (Shizuku.checkSelfPermission() == PERMISSION_GRANTED) {
                bindPrivilegedService();
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST);
                toast(R.string.shizuku_permission_required);
            }
        } catch (Throwable exception) {
            pendingHiddenValue = -1;
            toast(R.string.operation_failed);
        }
    }

    private void bindPrivilegedService() {
        if (pendingHiddenValue < 0) return;
        if (userService != null) {
            executePillChange();
            return;
        }
        if (userServiceBinding) return;
        userServiceBinding = true;
        try {
            Shizuku.bindUserService(userServiceArgs, userServiceConnection);
        } catch (Throwable exception) {
            userServiceBinding = false;
            pendingHiddenValue = -1;
            toast(R.string.operation_failed);
        }
    }

    private void executePillChange() {
        final int hidden = pendingHiddenValue;
        final IHyperRotateUserService service = userService;
        pendingHiddenValue = -1;
        if (hidden < 0 || service == null) return;
        worker.execute(() -> {
            int result;
            String value;
            try {
                result = service.setGestureLineHidden(hidden);
                value = service.getGestureLineSetting();
            } catch (Exception exception) {
                result = 1;
                value = "ERROR";
            }
            final int exitCode = result;
            final String currentValue = value;
            runOnUiThread(() -> {
                updatePillStatus(currentValue);
                toast(exitCode == 0
                        ? (hidden == 1 ? R.string.operation_success_hide : R.string.operation_success_show)
                        : R.string.operation_failed);
            });
        });
    }

    private void openShizukuDownload() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")));
        } catch (RuntimeException exception) {
            toast(R.string.operation_failed);
        }
    }

    private void refreshState() {
        if (serviceButton == null) return;
        boolean overlayGranted = Settings.canDrawOverlays(this);
        boolean writeGranted = Settings.System.canWrite(this);
        setPermissionButton(overlayPermissionButton, R.string.overlay_permission, overlayGranted);
        setPermissionButton(writePermissionButton, R.string.write_permission, writeGranted);
        boolean usageAccessGranted = hasUsageAccess();
        setPermissionButton(usageAccessButton, R.string.usage_access_permission,
                usageAccessGranted);
        usageAccessHelp.setText(usageAccessGranted
                ? R.string.usage_access_status : R.string.usage_access_unset);

        boolean running = RotationService.isRunning();
        serviceButton.setText(running ? R.string.disable_rotation : R.string.enable_rotation);
        serviceStatus.setText(running ? R.string.service_active : R.string.service_inactive);
        boolean rotationLocked = Settings.System.getInt(getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 1) == 0;
        rotationStatus.setText(rotationLocked ? R.string.rotation_lock_on : R.string.rotation_lock_off);
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        boolean exempt = powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName());
        batteryButton.setText(exempt ? R.string.battery_exempt : R.string.battery_not_exempt);
        autostartSwitch.setChecked(getPreferences().getBoolean(KEY_AUTOSTART, false));
        updatePillStatus(Settings.Global.getString(getContentResolver(), "hide_gesture_line"));
        refreshShizukuStatus();
    }

    private void setPermissionButton(MaterialButton button, int labelResource, boolean granted) {
        button.setText(getString(R.string.permission_status,
                getString(labelResource), getString(granted ? R.string.granted : R.string.grant)));
        button.setEnabled(!granted);
    }

    private boolean hasUsageAccess() {
        android.app.AppOpsManager appOps = (android.app.AppOpsManager)
                getSystemService(APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode = appOps.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), getPackageName());
        return mode == android.app.AppOpsManager.MODE_ALLOWED;
    }

    private void refreshShizukuStatus() {
        if (shizukuStatus == null) return;
        try {
            if (!Shizuku.pingBinder()) {
                shizukuStatus.setText(R.string.shizuku_unavailable);
            } else if (Shizuku.isPreV11() || Shizuku.getVersion() < 10) {
                shizukuStatus.setText(R.string.shizuku_too_old);
            } else if (Shizuku.checkSelfPermission() == PERMISSION_GRANTED) {
                shizukuStatus.setText(R.string.shizuku_ready);
            } else {
                shizukuStatus.setText(R.string.shizuku_permission_needed);
            }
        } catch (Throwable exception) {
            shizukuStatus.setText(R.string.shizuku_unavailable);
        }
    }

    private void updatePillStatus(String value) {
        if (pillStatus == null) return;
        if ("1".equals(value)) pillStatus.setText(R.string.pill_hidden);
        else if ("0".equals(value)) pillStatus.setText(R.string.pill_visible);
        else pillStatus.setText(R.string.pill_unset);
    }

    private android.content.SharedPreferences getPreferences() {
        return getSharedPreferences(PREFERENCES, MODE_PRIVATE);
    }

    private void toast(int messageResource) {
        Toast.makeText(this, messageResource, Toast.LENGTH_LONG).show();
    }

    private void refreshStateLater() {
        new android.os.Handler(getMainLooper()).postDelayed(this::refreshState, 300);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        if (userServiceBinding || userService != null) {
            try {
                Shizuku.unbindUserService(userServiceArgs, userServiceConnection, true);
            } catch (Throwable ignored) {
                // The Shizuku binder may have stopped while the activity was closing.
            }
        }
        worker.shutdownNow();
        super.onDestroy();
    }
}
