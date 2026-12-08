package com.nastas95.hyperrotate;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.pm.ActivityInfo;

import org.junit.Test;

public final class RotationCompatibilityTest {
    @Test
    public void fixedOrientationsNeverShowAnAlternativeRotation() {
        int[] fixed = {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                ActivityInfo.SCREEN_ORIENTATION_NOSENSOR,
                ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
                ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
                ActivityInfo.SCREEN_ORIENTATION_LOCKED
        };
        for (int orientation : fixed) {
            for (int target = 0; target < 4; target++) {
                assertFalse(RotationCompatibility.isTargetAllowed(orientation, target, true));
                assertFalse(RotationCompatibility.isTargetAllowed(orientation, target, false));
            }
        }
    }

    @Test
    public void sensorPortraitAllowsOnlyPortraitDisplayRotations() {
        assertTrue(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, 0, true));
        assertTrue(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, 2, true));
        assertFalse(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, 1, true));
        assertFalse(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, 3, true));
    }

    @Test
    public void portraitClassIsInvertedOnLandscapeNaturalDevices() {
        assertTrue(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, 1, false));
        assertTrue(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, 3, false));
        assertFalse(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, 0, false));
    }

    @Test
    public void userLandscapeAllowsOnlyLandscapeDisplayRotations() {
        assertTrue(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, 1, true));
        assertFalse(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, 0, true));
    }

    @Test
    public void flexibleOrientationsRemainEligible() {
        int[] flexible = {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
                ActivityInfo.SCREEN_ORIENTATION_USER,
                ActivityInfo.SCREEN_ORIENTATION_SENSOR,
                ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR,
                ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        };
        for (int orientation : flexible) {
            for (int target = 0; target < 4; target++) {
                assertTrue(RotationCompatibility.isTargetAllowed(orientation, target, true));
            }
        }
    }

    @Test
    public void inheritedAndUnknownOrientationsFailClosed() {
        assertFalse(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_BEHIND, 1, true));
        assertFalse(RotationCompatibility.isTargetAllowed(Integer.MIN_VALUE, 1, true));
        assertFalse(RotationCompatibility.isTargetAllowed(
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, -1, true));
    }
}
