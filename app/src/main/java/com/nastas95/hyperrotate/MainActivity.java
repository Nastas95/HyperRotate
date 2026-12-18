package com.nastas95.hyperrotate;

import static android.content.pm.PackageManager.PERMISSION_GRANTED;

import android.app.AppOpsManager;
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
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.nastas95.hyperrotate.privileged.IHyperRotateUserService;
import com.nastas95.hyperrotate.privileged.PrivilegedUserService;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.bottomsheet.BottomSheetDialog;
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
    private static final String KEY_HYPEROS_AUTOSTART_CONFIRMED = "hyperos_autostart_confirmed";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ActivityResultLauncher<Intent> overlayPermissionLauncher;
    private ActivityResultLauncher<Intent> writeSettingsLauncher;
    private ActivityResultLauncher<Intent> batterySettingsLauncher;
    private MaterialButton serviceButton;
    private MaterialButton moreSettingsButton;
    private MaterialTextView serviceStatus;
    private MaterialTextView rotationStatus;
    private MaterialTextView shizukuStatus;
    private MaterialTextView pillStatus;
    private MaterialTextView permissionsStatus;
    private MaterialButton overlayPermissionButton;
    private MaterialButton writePermissionButton;
    private MaterialButton usageAccessButton;
    private MaterialButton batteryPermissionButton;
    private MaterialButton autostartPermissionButton;
    private SwitchCompat autostartSwitch;
    private MaterialCardView permissionsCard;
    private MaterialCardView pillCard;
    private LinearLayout manualSetup;
    private LinearLayout contentRoot;
    private Shizuku.UserServiceArgs userServiceArgs;
    private IHyperRotateUserService userService;
    private boolean userServiceBinding;
    /** The one privileged action waiting for Shizuku, if any. */
    private enum Pending { NONE, ENABLE, PILL }
    private Pending pending = Pending.NONE;
    private int pendingHiddenValue = -1;
    private boolean awaitingAutostartReturn = false;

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
                if (grantResult == PERMISSION_GRANTED && pending != Pending.NONE) {
                    bindPrivilegedService();
                } else {
                    Pending failed = pending;
                    pending = Pending.NONE;
                    pendingHiddenValue = -1;
                    runOnUiThread(() -> {
                        toast(R.string.shizuku_permission_denied);
                        // Degrade to manual mode instead of dead-ending.
                        if (failed == Pending.ENABLE) continueEnableManually();
                    });
                }
            };

    private final ServiceConnection userServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            userService = IHyperRotateUserService.Stub.asInterface(binder);
            userServiceBinding = false;
            if (pending == Pending.ENABLE) executeEnableSetup();
            else if (pending == Pending.PILL) executePillChange();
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
        if (awaitingAutostartReturn) {
            awaitingAutostartReturn = false;
            Boolean granted = checkHyperOsAutostart();
            if (granted == null) {
                showAutostartConfirmDialog();
            } else {
                getPreferences().edit()
                        .putBoolean(KEY_HYPEROS_AUTOSTART_CONFIRMED, granted).apply();
                toast(granted ? R.string.hyperos_autostart_on
                        : R.string.hyperos_autostart_still_off);
            }
        }
        refreshState();
    }

    private View buildContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        contentRoot = content;
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(18), dp(20), dp(28));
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
        MaterialTextView title = text(getString(R.string.app_name), 30, true);
        titleBlock.addView(title, matchWrap());
        header.addView(titleBlock, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        moreSettingsButton = button(R.string.hamburger_label);
        moreSettingsButton.setContentDescription(getString(R.string.more_settings));
        moreSettingsButton.setMinWidth(dp(48));
        header.addView(moreSettingsButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)));
        moreSettingsButton.setOnClickListener(view -> showMoreSettings());
        content.addView(header, matchWrap());

        LinearLayout rotation = section(content, R.string.rotation_section, true);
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
        manualSetup = new LinearLayout(this);
        manualSetup.setOrientation(LinearLayout.VERTICAL);
        MaterialTextView manualTitle = text(getString(R.string.manual_permissions_title), 14, true);
        LinearLayout.LayoutParams manualTitleParams = matchWrap();
        manualTitleParams.topMargin = dp(4);
        manualSetup.addView(manualTitle, manualTitleParams);
        overlayPermissionButton = button(R.string.overlay_permission);
        writePermissionButton = button(R.string.write_permission);
        usageAccessButton = button(R.string.usage_access_permission);
        batteryPermissionButton = button(R.string.battery_permission);
        autostartPermissionButton = button(R.string.hyperos_autostart_permission);
        addButton(manualSetup, overlayPermissionButton);
        addButton(manualSetup, writePermissionButton);
        addButton(manualSetup, usageAccessButton);
        addButton(manualSetup, batteryPermissionButton);
        addButton(manualSetup, autostartPermissionButton);
        overlayPermissionButton.setOnClickListener(view -> requestOverlayPermission());
        writePermissionButton.setOnClickListener(view -> requestWritePermission());
        usageAccessButton.setOnClickListener(view -> openUsageAccessSettings());
        batteryPermissionButton.setOnClickListener(view -> openBatterySettings());
        autostartPermissionButton.setOnClickListener(view -> openHyperOsAutostartSettings());
        permissions.addView(manualSetup, matchWrap());
        permissionsStatus = text("", 14, false);
        permissionsStatus.setVisibility(View.GONE);
        permissions.addView(permissionsStatus, matchWrap());

        LinearLayout pill = section(content, R.string.shizuku_section);
        shizukuStatus = text("", 14, false);
        pill.addView(shizukuStatus, matchWrap());
        pillStatus = text("", 14, false);
        pill.addView(pillStatus, matchWrap());
        LinearLayout pillActions = new LinearLayout(this);
        pillActions.setOrientation(LinearLayout.HORIZONTAL);
        pillActions.setGravity(android.view.Gravity.CENTER_VERTICAL);
        MaterialButton hidePill = primaryButton(R.string.hide_pill);
        MaterialButton showPill = button(R.string.show_pill);
        LinearLayout.LayoutParams pillButtonParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        pillButtonParams.topMargin = dp(10);
        pillButtonParams.bottomMargin = dp(5);
        pillButtonParams.setMarginEnd(dp(8));
        pillActions.addView(hidePill, pillButtonParams);
        LinearLayout.LayoutParams showParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        showParams.topMargin = dp(10);
        showParams.bottomMargin = dp(5);
        pillActions.addView(showPill, showParams);
        pill.addView(pillActions, matchWrap());
        hidePill.setOnClickListener(view -> requestPillChange(1));
        showPill.setOnClickListener(view -> requestPillChange(0));
        MaterialButton getShizuku = button(R.string.open_shizuku);
        addButton(pill, getShizuku);
        getShizuku.setOnClickListener(view -> openShizukuDownload());

        autostartSwitch = new SwitchCompat(this);
        autostartSwitch.setText(R.string.autostart_title);
        autostartSwitch.setTextSize(15);
        autostartSwitch.setChecked(getPreferences().getBoolean(KEY_AUTOSTART, true));
        LinearLayout.LayoutParams switchParams = matchWrap();
        switchParams.topMargin = dp(14);
        pill.addView(autostartSwitch, switchParams);
        autostartSwitch.setOnCheckedChangeListener((buttonView, checked) ->
                getPreferences().edit().putBoolean(KEY_AUTOSTART, checked).apply());

        return scroll;
    }

    private LinearLayout section(LinearLayout parent, int titleResource) {
        return section(parent, titleResource, false);
    }

    private LinearLayout section(LinearLayout parent, int titleResource, boolean prominent) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(24));
        card.setCardElevation(0);
        card.setStrokeWidth(dp(1));
        card.setStrokeColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOutlineVariant, 0x33000000));
        card.setCardBackgroundColor(MaterialColors.getColor(this,
                prominent ? com.google.android.material.R.attr.colorPrimaryContainer
                        : com.google.android.material.R.attr.colorSurfaceContainerLow,
                prominent ? 0xFFEADDFF : 0xFFF5F3FA));
        LinearLayout inside = new LinearLayout(this);
        inside.setOrientation(LinearLayout.VERTICAL);
        inside.setPadding(dp(18), dp(18), dp(18), dp(18));
        MaterialTextView heading = text(getString(titleResource), 17, true);
        inside.addView(heading, matchWrap());
        card.addView(inside);
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(14);
        parent.addView(card, params);
        if (titleResource == R.string.permissions_section) permissionsCard = card;
        if (titleResource == R.string.shizuku_section) pillCard = card;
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
        switch (currentState().enablePlan()) {
            case START -> startRotationServiceNow();
            case WARN_BACKGROUND -> showBackgroundWarning();
            case SETUP_WITH_SHIZUKU -> showShizukuSetupDialog();
            case SETUP_MANUALLY -> showManualSetupDialog();
        }
    }

    /** One dialog, one choice: let Shizuku grant access, or do it manually. */
    private void showShizukuSetupDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.setup_title)
                .setMessage(R.string.setup_shizuku_message)
                .setNegativeButton(R.string.not_now, null)
                .setNeutralButton(R.string.continue_manually,
                        (dialog, which) -> continueEnableManually())
                .setPositiveButton(R.string.setup_with_shizuku,
                        (dialog, which) -> enableWithShizuku())
                .show();
    }

    private void showManualSetupDialog() {
        PermissionState.Shizuku shizuku = currentState().shizuku;
        new AlertDialog.Builder(this)
                .setTitle(R.string.setup_title)
                .setMessage(shizuku == PermissionState.Shizuku.TOO_OLD
                        ? R.string.setup_shizuku_too_old_message
                        : R.string.setup_manual_message)
                .setNegativeButton(R.string.not_now, null)
                .setNeutralButton(R.string.open_shizuku, (dialog, which) -> openShizukuDownload())
                .setPositiveButton(R.string.continue_manually,
                        (dialog, which) -> continueEnableManually())
                .show();
    }

    private void enableWithShizuku() {
        pending = Pending.ENABLE;
        pendingHiddenValue = 1;
        requestShizukuOrBind();
    }

    /** Manual mode: open settings for the first missing permission only. */
    private void continueEnableManually() {
        switch (currentState().nextMissing()) {
            case OVERLAY -> { toast(R.string.step_overlay); requestOverlayPermission(); }
            case WRITE_SETTINGS -> { toast(R.string.step_write_settings); requestWritePermission(); }
            case USAGE_ACCESS -> { toast(R.string.step_usage_access); openUsageAccessSettings(); }
            case BATTERY, AUTOSTART -> showBackgroundWarning();
            case NONE -> {
                if (Settings.System.getInt(getContentResolver(),
                        Settings.System.ACCELEROMETER_ROTATION, 1) != 0) {
                    toast(R.string.rotation_lock_off);
                } else {
                    startRotationServiceNow();
                }
            }
        }
    }

    /** Ask Shizuku for permission if needed, otherwise bind the user service. */
    private void requestShizukuOrBind() {
        try {
            if (Shizuku.checkSelfPermission() == PERMISSION_GRANTED) {
                bindPrivilegedService();
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST);
                toast(R.string.shizuku_permission_required);
            }
        } catch (Throwable exception) {
            Pending failed = pending;
            pending = Pending.NONE;
            pendingHiddenValue = -1;
            toast(R.string.shizuku_unavailable);
            if (failed == Pending.ENABLE) continueEnableManually();
        }
    }

    private void startRotationServiceNow() {
        try {
            ContextCompat.startForegroundService(this,
                    new Intent(this, RotationService.class).setAction(RotationService.ACTION_START));
            refreshStateLater();
        } catch (RuntimeException exception) {
            toast(R.string.operation_failed);
        }
    }

    private void executeEnableSetup() {
        if (pending != Pending.ENABLE || userService == null) return;
        pending = Pending.NONE;
        pendingHiddenValue = -1;
        IHyperRotateUserService service = userService;
        worker.execute(() -> {
            int appOpsFailures;
            int autoStartResult = 0;
            int pillResult;
            String pillValue;
            int batteryResult;
            try {
                appOpsFailures = service.grantCoreAccess(getPackageName());
                if (getPreferences().getBoolean(KEY_AUTOSTART, true)) {
                    autoStartResult = service.tryEnableHyperOsAutoStart(getPackageName());
                }
                pillResult = service.setGestureLineHidden(1);
                pillValue = service.getGestureLineSetting();
                batteryResult = service.whitelistBatteryApp(getPackageName());
            } catch (Exception exception) {
                appOpsFailures = 7;
                autoStartResult = 1;
                pillResult = 1;
                pillValue = "ERROR";
                batteryResult = 1;
            }
            final int failures = appOpsFailures;
            final int autoStart = autoStartResult;
            final boolean bootStartRequested = getPreferences().getBoolean(KEY_AUTOSTART, true);
            final int pillExit = pillResult;
            final String currentPill = pillValue;
            final int batteryExit = batteryResult;
            runOnUiThread(() -> {
                updatePillStatus(currentPill);
                refreshState();
                if (bootStartRequested) {
                    toast(autoStart == 0 ? R.string.hyperos_autostart_attempted
                            : R.string.hyperos_autostart_manual);
                    if (autoStart == 0) {
                        getPreferences().edit().putBoolean(KEY_HYPEROS_AUTOSTART_CONFIRMED, true).apply();
                    }
                }
                if (pillExit != 0) {
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.pill_change_failed_title)
                            .setMessage(R.string.pill_change_failed_message)
                            .setNegativeButton(R.string.not_now, null)
                            .setPositiveButton(R.string.continue_manually,
                                    (dialog, which) -> continueEnableManually())
                            .show();
                } else if (failures != 0 && !currentState().coreGranted()) {
                    continueEnableManually();
                } else {
                    if (batteryExit != 0 && !isBatteryExempt()) {
                        showBackgroundWarning();
                    } else {
                        startRotationServiceNow();
                    }
                }
            });
        });
    }

    /** Gather every permission fact once; all decisions read this. */
    private PermissionState currentState() {
        return new PermissionState(
                Settings.canDrawOverlays(this),
                Settings.System.canWrite(this),
                hasUsageAccess(),
                isBatteryExempt(),
                getPreferences().getBoolean(KEY_HYPEROS_AUTOSTART_CONFIRMED, false),
                shizukuState());
    }

    private PermissionState.Shizuku shizukuState() {
        try {
            if (!Shizuku.pingBinder()) return PermissionState.Shizuku.NOT_RUNNING;
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 10) {
                return PermissionState.Shizuku.TOO_OLD;
            }
            return Shizuku.checkSelfPermission() == PERMISSION_GRANTED
                    ? PermissionState.Shizuku.READY
                    : PermissionState.Shizuku.NOT_AUTHORIZED;
        } catch (Throwable exception) {
            return PermissionState.Shizuku.NOT_RUNNING;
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

    private void showMoreSettings() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(18), dp(24), dp(24));

        MaterialButton githubButton = primaryButton(R.string.open_github);
        LinearLayout.LayoutParams githubParams = matchWrap();
        githubParams.topMargin = dp(18);
        panel.addView(githubButton, githubParams);
        githubButton.setOnClickListener(view -> openGithub());

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(panel);
        dialog.show();
    }

    private void openGithub() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.github_url))));
        } catch (RuntimeException exception) {
            toast(R.string.operation_failed);
        }
    }

    private boolean isBatteryExempt() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        return powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestPillChange(int hidden) {
        switch (shizukuState()) {
            case NOT_RUNNING -> toast(R.string.shizuku_unavailable);
            case TOO_OLD -> toast(R.string.shizuku_too_old);
            case READY, NOT_AUTHORIZED -> {
                pending = Pending.PILL;
                pendingHiddenValue = hidden;
                requestShizukuOrBind();
            }
        }
    }

    private void bindPrivilegedService() {
        if (pending == Pending.NONE) return;
        if (userService != null) {
            if (pending == Pending.ENABLE) executeEnableSetup();
            else executePillChange();
            return;
        }
        if (userServiceBinding) return;
        userServiceBinding = true;
        try {
            Shizuku.bindUserService(userServiceArgs, userServiceConnection);
        } catch (Throwable exception) {
            userServiceBinding = false;
            Pending failed = pending;
            pending = Pending.NONE;
            pendingHiddenValue = -1;
            toast(R.string.shizuku_unavailable);
            if (failed == Pending.ENABLE) continueEnableManually();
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
        PermissionState state = currentState();
        setPermissionButton(overlayPermissionButton, R.string.overlay_permission, state.overlay);
        setPermissionButton(writePermissionButton, R.string.write_permission, state.writeSettings);
        setPermissionButton(usageAccessButton, R.string.usage_access_permission, state.usageAccess);
        setPermissionButton(batteryPermissionButton, R.string.battery_permission, state.batteryExempt);
        setPermissionButton(autostartPermissionButton, R.string.hyperos_autostart_permission,
                state.autostartConfirmed);

        boolean allGranted = state.allGranted();
        manualSetup.setVisibility(allGranted ? View.GONE : View.VISIBLE);
        permissionsStatus.setVisibility(allGranted ? View.VISIBLE : View.GONE);
        if (allGranted) permissionsStatus.setText(R.string.all_permissions_granted);
        reorderSetupCards(allGranted);

        boolean running = RotationService.isRunning();
        serviceButton.setText(running ? R.string.disable_rotation : R.string.enable_rotation);
        serviceStatus.setText(running ? R.string.service_active : R.string.service_inactive);
        boolean rotationLocked = Settings.System.getInt(getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 1) == 0;
        rotationStatus.setText(rotationLocked ? R.string.rotation_lock_on : R.string.rotation_lock_off);
        if (autostartSwitch != null) {
            autostartSwitch.setChecked(getPreferences().getBoolean(KEY_AUTOSTART, true));
        }
        refreshShizukuStatus(state.shizuku);
    }

    private boolean isHyperOsAutostartGrantedOrConfirmed() {
        Boolean granted = checkHyperOsAutostart();
        if (granted != null) {
            getPreferences().edit()
                    .putBoolean(KEY_HYPEROS_AUTOSTART_CONFIRMED, granted).apply();
            return granted;
        }
        return getPreferences().getBoolean(KEY_HYPEROS_AUTOSTART_CONFIRMED, false);
    }

    /**
     * HyperOS stores autostart as MIUI app-op 10008 (OP_AUTO_START).
     * Returns null when the hidden op cannot be read on this build.
     */
    private Boolean checkHyperOsAutostart() {
        try {
            AppOpsManager appOps = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
            if (appOps == null) return null;
            int uid = getApplicationInfo().uid;
            Object mode = AppOpsManager.class
                    .getMethod("checkOpNoThrow", int.class, int.class, String.class)
                    .invoke(appOps, 10008, uid, getPackageName());
            if (!(mode instanceof Integer)) return null;
            return (Integer) mode == AppOpsManager.MODE_ALLOWED;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private void openHyperOsAutostartSettings() {
        // Explain first, then open the HyperOS screen.
        new AlertDialog.Builder(this)
                .setTitle(R.string.hyperos_autostart_permission)
                .setMessage(R.string.hyperos_autostart_confirm_message)
                .setNegativeButton(R.string.not_now, null)
                .setPositiveButton(R.string.open_settings, (dialog, which) ->
                        launchHyperOsAutostartSettings())
                .show();
    }

    private void launchHyperOsAutostartSettings() {
        awaitingAutostartReturn = true;
        Intent intent = new Intent();
        try {
            intent.setComponent(new ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            startActivity(intent);
        } catch (Exception e1) {
            try {
                intent = new Intent("miui.intent.action.OP_AUTO_START");
                intent.addCategory(Intent.CATEGORY_DEFAULT);
                startActivity(intent);
            } catch (Exception e2) {
                try {
                    intent = new Intent();
                    intent.setComponent(new ComponentName("com.miui.securitycenter",
                            "com.miui.powercenter.autostart.AutoStartManagementActivity"));
                    startActivity(intent);
                } catch (Exception e3) {
                    awaitingAutostartReturn = false;
                    openAppDetailsSettings();
                    return;
                }
            }
        }
    }

    private void showAutostartConfirmDialog() {
        // Android cannot read this HyperOS switch: ask, don't assume.
        new AlertDialog.Builder(this)
                .setTitle(R.string.hyperos_autostart_permission)
                .setMessage(R.string.hyperos_autostart_done_message)
                .setNegativeButton(R.string.not_yet, null)
                .setPositiveButton(R.string.done, (dialog, which) -> {
                    getPreferences().edit()
                            .putBoolean(KEY_HYPEROS_AUTOSTART_CONFIRMED, true).apply();
                    refreshState();
                })
                .show();
    }

    /** Core works; battery/autostart may kill it in background. Warn once. */
    private void showBackgroundWarning() {
        PermissionState state = currentState();
        new AlertDialog.Builder(this)
                .setTitle(R.string.background_warning_title)
                .setMessage(!state.batteryExempt
                        ? R.string.background_warning_battery
                        : R.string.background_warning_autostart)
                .setNegativeButton(R.string.proceed_anyway,
                        (dialog, which) -> startRotationServiceNow())
                .setPositiveButton(R.string.configure_now, (dialog, which) -> {
                    if (!state.batteryExempt) openBatterySettings();
                    else openHyperOsAutostartSettings();
                })
                .show();
    }

    private void reorderSetupCards(boolean accessGranted) {
        if (contentRoot == null || permissionsCard == null || pillCard == null) return;
        int pillIndex = contentRoot.indexOfChild(pillCard);
        int permissionsIndex = contentRoot.indexOfChild(permissionsCard);
        if (accessGranted && pillIndex > permissionsIndex) {
            contentRoot.removeView(pillCard);
            contentRoot.addView(pillCard, permissionsIndex);
        } else if (!accessGranted && permissionsIndex > pillIndex) {
            contentRoot.removeView(permissionsCard);
            contentRoot.addView(permissionsCard, pillIndex);
        }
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
        refreshShizukuStatus(shizukuState());
    }

    private void refreshShizukuStatus(PermissionState.Shizuku shizuku) {
        if (shizukuStatus == null) return;
        shizukuStatus.setText(switch (shizuku) {
            case NOT_RUNNING -> R.string.shizuku_unavailable;
            case TOO_OLD -> R.string.shizuku_too_old;
            case NOT_AUTHORIZED -> R.string.shizuku_permission_needed;
            case READY -> R.string.shizuku_ready;
        });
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
