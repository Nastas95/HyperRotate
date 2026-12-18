package com.nastas95.hyperrotate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.nastas95.hyperrotate.PermissionState.EnablePlan;
import com.nastas95.hyperrotate.PermissionState.NextStep;
import com.nastas95.hyperrotate.PermissionState.Shizuku;

import org.junit.Test;

public class PermissionStateTest {

    private static PermissionState state(boolean overlay, boolean write, boolean usage,
                                         boolean battery, boolean autostart, Shizuku shizuku) {
        return new PermissionState(overlay, write, usage, battery, autostart, shizuku);
    }

    @Test
    public void allGrantedStartsImmediately() {
        PermissionState s = state(true, true, true, true, true, Shizuku.NOT_RUNNING);
        assertTrue(s.coreGranted());
        assertTrue(s.allGranted());
        assertEquals(NextStep.NONE, s.nextMissing());
        assertEquals(EnablePlan.START, s.enablePlan());
    }

    @Test
    public void coreGrantedButExtrasMissingWarnsOnly() {
        PermissionState s = state(true, true, true, false, false, Shizuku.READY);
        assertTrue(s.coreGranted());
        assertFalse(s.allGranted());
        assertEquals(NextStep.BATTERY, s.nextMissing());
        assertEquals(EnablePlan.WARN_BACKGROUND, s.enablePlan());
    }

    @Test
    public void nextMissingIsCoreFirstOneStepAtATime() {
        assertEquals(NextStep.OVERLAY,
                state(false, false, false, false, false, Shizuku.READY).nextMissing());
        assertEquals(NextStep.WRITE_SETTINGS,
                state(true, false, false, false, false, Shizuku.READY).nextMissing());
        assertEquals(NextStep.USAGE_ACCESS,
                state(true, true, false, false, false, Shizuku.READY).nextMissing());
        assertEquals(NextStep.AUTOSTART,
                state(true, true, true, true, false, Shizuku.READY).nextMissing());
    }

    @Test
    public void shizukuShortcutOnlyWhenRunning() {
        assertEquals(EnablePlan.SETUP_WITH_SHIZUKU,
                state(false, true, true, true, true, Shizuku.READY).enablePlan());
        assertEquals(EnablePlan.SETUP_WITH_SHIZUKU,
                state(false, true, true, true, true, Shizuku.NOT_AUTHORIZED).enablePlan());
        assertEquals(EnablePlan.SETUP_MANUALLY,
                state(false, true, true, true, true, Shizuku.NOT_RUNNING).enablePlan());
        assertEquals(EnablePlan.SETUP_MANUALLY,
                state(false, true, true, true, true, Shizuku.TOO_OLD).enablePlan());
    }

    @Test
    public void manualModeNeverDependsOnShizuku() {
        PermissionState s = state(true, true, true, true, true, Shizuku.TOO_OLD);
        assertFalse(s.shizukuReady());
        assertEquals(EnablePlan.START, s.enablePlan());
    }
}
