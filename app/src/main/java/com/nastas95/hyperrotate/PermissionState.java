package com.nastas95.hyperrotate;

/**
 * Single source of truth for permission state.
 *
 * Two independent axes, never mixed:
 *  - user permissions (overlay, write settings, usage access, battery,
 *    HyperOS autostart): granted by the user in system settings;
 *  - Shizuku: an optional shortcut that can grant the above and hide the
 *    navigation pill. The app must work without it (manual mode).
 *
 * Pure Java on purpose: unit-testable without Android.
 */
public final class PermissionState {

    public enum Shizuku { NOT_RUNNING, TOO_OLD, NOT_AUTHORIZED, READY }

    /** The one thing the user should do next, in order. */
    public enum NextStep { NONE, OVERLAY, WRITE_SETTINGS, USAGE_ACCESS, BATTERY, AUTOSTART }

    public final boolean overlay;
    public final boolean writeSettings;
    public final boolean usageAccess;
    public final boolean batteryExempt;
    public final boolean autostartConfirmed;
    public final Shizuku shizuku;

    public PermissionState(boolean overlay, boolean writeSettings, boolean usageAccess,
                           boolean batteryExempt, boolean autostartConfirmed, Shizuku shizuku) {
        this.overlay = overlay;
        this.writeSettings = writeSettings;
        this.usageAccess = usageAccess;
        this.batteryExempt = batteryExempt;
        this.autostartConfirmed = autostartConfirmed;
        this.shizuku = shizuku;
    }

    /** Permissions without which rotation cannot work at all. */
    public boolean coreGranted() {
        return overlay && writeSettings && usageAccess;
    }

    /** Core plus the background-survival extras. */
    public boolean allGranted() {
        return coreGranted() && batteryExempt && autostartConfirmed;
    }

    public boolean shizukuReady() {
        return shizuku == Shizuku.READY;
    }

    /** First missing permission, core first. NONE when everything is granted. */
    public NextStep nextMissing() {
        if (!overlay) return NextStep.OVERLAY;
        if (!writeSettings) return NextStep.WRITE_SETTINGS;
        if (!usageAccess) return NextStep.USAGE_ACCESS;
        if (!batteryExempt) return NextStep.BATTERY;
        if (!autostartConfirmed) return NextStep.AUTOSTART;
        return NextStep.NONE;
    }

    /**
     * What enabling the service should do:
     *  - START: everything granted, just start;
     *  - WARN_BACKGROUND: core granted, extras missing: warn once, user may proceed;
     *  - SETUP_WITH_SHIZUKU: core missing but Shizuku can grant it;
     *  - SETUP_MANUALLY: core missing, walk the user through settings one step at a time.
     */
    public enum EnablePlan { START, WARN_BACKGROUND, SETUP_WITH_SHIZUKU, SETUP_MANUALLY }

    public EnablePlan enablePlan() {
        if (allGranted()) return EnablePlan.START;
        if (coreGranted()) return EnablePlan.WARN_BACKGROUND;
        return shizukuReady() || shizuku == Shizuku.NOT_AUTHORIZED
                ? EnablePlan.SETUP_WITH_SHIZUKU
                : EnablePlan.SETUP_MANUALLY;
    }
}
