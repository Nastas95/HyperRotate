package com.nastas95.hyperrotate;

import static org.junit.Assert.assertEquals;

import android.view.Surface;

import org.junit.Test;

public final class RotationServiceTest {
    @Test
    public void rotationForDegreesReturnsCorrectRotationWithinThreshold() {
        // Portrait (cardinal angle 0°)
        assertEquals(Surface.ROTATION_0, RotationService.rotationForDegrees(0));
        assertEquals(Surface.ROTATION_0, RotationService.rotationForDegrees(20));
        assertEquals(Surface.ROTATION_0, RotationService.rotationForDegrees(25));
        assertEquals(Surface.ROTATION_0, RotationService.rotationForDegrees(335));
        assertEquals(Surface.ROTATION_0, RotationService.rotationForDegrees(340));

        // Landscape Right (cardinal angle 90°) -> ROTATION_270
        assertEquals(Surface.ROTATION_270, RotationService.rotationForDegrees(65));
        assertEquals(Surface.ROTATION_270, RotationService.rotationForDegrees(90));
        assertEquals(Surface.ROTATION_270, RotationService.rotationForDegrees(115));

        // Reverse Portrait (cardinal angle 180°) -> ROTATION_180
        assertEquals(Surface.ROTATION_180, RotationService.rotationForDegrees(155));
        assertEquals(Surface.ROTATION_180, RotationService.rotationForDegrees(180));
        assertEquals(Surface.ROTATION_180, RotationService.rotationForDegrees(205));

        // Landscape Left (cardinal angle 270°) -> ROTATION_90
        assertEquals(Surface.ROTATION_90, RotationService.rotationForDegrees(245));
        assertEquals(Surface.ROTATION_90, RotationService.rotationForDegrees(270));
        assertEquals(Surface.ROTATION_90, RotationService.rotationForDegrees(295));
    }

    @Test
    public void rotationForDegreesReturnsDeadZoneOutsideThreshold() {
        // Angles outside the +/- 25° threshold return -1
        assertEquals(-1, RotationService.rotationForDegrees(26));
        assertEquals(-1, RotationService.rotationForDegrees(45));
        assertEquals(-1, RotationService.rotationForDegrees(64));
        assertEquals(-1, RotationService.rotationForDegrees(116));
        assertEquals(-1, RotationService.rotationForDegrees(135));
        assertEquals(-1, RotationService.rotationForDegrees(154));
        assertEquals(-1, RotationService.rotationForDegrees(206));
        assertEquals(-1, RotationService.rotationForDegrees(225));
        assertEquals(-1, RotationService.rotationForDegrees(244));
        assertEquals(-1, RotationService.rotationForDegrees(296));
        assertEquals(-1, RotationService.rotationForDegrees(315));
        assertEquals(-1, RotationService.rotationForDegrees(334));
    }

    @Test
    public void rotationForDegreesHandlesInvalidInputs() {
        assertEquals(-1, RotationService.rotationForDegrees(-1));
        assertEquals(-1, RotationService.rotationForDegrees(360));
        assertEquals(-1, RotationService.rotationForDegrees(400));
    }
}
