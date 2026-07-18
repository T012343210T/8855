package com.livepath.app;

import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.util.Log;
import android.util.SizeF;

/**
 * Picks the right back-facing camera id.
 * Heuristic: among all back-facing cameras, the one with the
 * shortest focal length (widest field of view) is treated as the
 * ultrawide lens. Android has no universal "this is ultrawide" flag,
 * so this is the best signal available across devices/manufacturers.
 */
public class CameraHelper {

    private static final String TAG = "LivePathCamera";

    public static String pickMainCameraId(CameraManager manager) {
        return pickCameraId(manager, false);
    }

    public static String pickUltrawideCameraId(CameraManager manager) {
        return pickCameraId(manager, true);
    }

    private static String pickCameraId(CameraManager manager, boolean wantUltrawide) {
        String bestId = null;
        String fallbackId = null;
        float bestFov = -1f;
        float worstFov = Float.MAX_VALUE;
        String widestId = null;
        String narrowestId = null;

        try {
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics ch = manager.getCameraCharacteristics(id);
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) {
                    continue;
                }
                if (fallbackId == null) fallbackId = id;

                float[] focalLengths = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                SizeF sensorSize = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                if (focalLengths == null || focalLengths.length == 0 || sensorSize == null) {
                    continue;
                }

                float focal = focalLengths[0];
                // horizontal field of view in degrees
                double fovRad = 2 * Math.atan(sensorSize.getWidth() / (2 * focal));
                float fovDeg = (float) Math.toDegrees(fovRad);

                Log.d(TAG, "camera " + id + " focal=" + focal + " fovDeg=" + fovDeg);

                if (fovDeg > bestFov) {
                    bestFov = fovDeg;
                    widestId = id;
                }
                if (fovDeg < worstFov) {
                    worstFov = fovDeg;
                    narrowestId = id;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "error listing cameras", e);
        }

        if (wantUltrawide) {
            // only trust the "widest" pick if it's meaningfully wider than the main lens
            if (widestId != null && narrowestId != null && !widestId.equals(narrowestId) && bestFov - worstFov > 15f) {
                return widestId;
            }
            return null; // no distinct ultrawide detected
        } else {
            // "main" camera = narrowest FOV back lens if we could tell them apart, else first back camera
            if (narrowestId != null) return narrowestId;
            return fallbackId;
        }
    }
}
