package com.wanjotech.mediastudio.camera;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.util.Size;
import android.util.SizeF;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads real camera hardware characteristics. Needs no CAMERA permission.
 * Picks the best rear sensor, then derives the spoof values from it.
 */
public final class CameraProfileHarvester {

    private static final double FULL_FRAME_DIAGONAL_MM = 43.266615;

    public static CameraProfile harvest(Context ctx) {
        CameraProfile.Builder b = new CameraProfile.Builder();
        stampDevice(b);

        CameraCharacteristics best = null;
        String bestId = null;
        int bestScore = Integer.MIN_VALUE;

        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm != null) {
                for (String id : cm.getCameraIdList()) {
                    CameraCharacteristics c = cm.getCameraCharacteristics(id);
                    Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                    if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) continue;

                    Size px = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
                    Integer level = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
                    int score = (px == null ? 0 : px.getWidth() * px.getHeight() / 1000)
                            + (level == null ? 0 : level * 4_000_000);
                    if (score > bestScore) { bestScore = score; best = c; bestId = id; }
                }
                if (best == null) {   // no rear sensor at all -> take anything
                    for (String id : cm.getCameraIdList()) {
                        best = cm.getCameraCharacteristics(id); bestId = id; break;
                    }
                }
            }
        } catch (Exception ignored) {}

        if (best == null) return b.build();

        b.cameraId = bestId == null ? "0" : bestId;

        Integer facing = best.get(CameraCharacteristics.LENS_FACING);
        boolean front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
        b.facing = front ? "user" : "environment";
        b.label = "camera2 " + b.cameraId + (front ? ", facing front" : ", facing back");

        Size px = best.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        if (px != null && px.getWidth() > 0) {
            b.pixelWidth = px.getWidth();
            b.pixelHeight = px.getHeight();
        }

        Integer orientation = best.get(CameraCharacteristics.SENSOR_ORIENTATION);
        if (orientation != null) b.orientation = orientation;

        Integer level = best.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
        if (level != null) b.hardwareLevel = level;

        SizeF physical = best.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        float focalMm = 0f;
        float[] focals = best.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        if (focals != null && focals.length > 0) {
            focalMm = focals[0];
            for (float f : focals) if (f > focalMm) focalMm = f;   // main sensor, not ultrawide
            b.focalMm = focalMm;
        }

        if (physical != null && physical.getWidth() > 0 && physical.getHeight() > 0) {
            b.sensorWidthMm = physical.getWidth();
            b.sensorHeightMm = physical.getHeight();
            double diagonal = Math.hypot(physical.getWidth(), physical.getHeight());
            double crop = FULL_FRAME_DIAGONAL_MM / diagonal;
            if (focalMm > 0) b.focal35mm = (float) Math.round(focalMm * crop);
        } else if (focalMm > 0) {
            b.focal35mm = (float) Math.round(focalMm * 6.0f);
        }

        float[] apertures = best.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES);
        if (apertures != null && apertures.length > 0) {
            float min = apertures[0];
            for (float a : apertures) if (a < min) min = a;
            b.fNumber = min;
        }

        android.util.Range<Integer> iso = best.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        if (iso != null) { b.isoMin = iso.getLower(); b.isoMax = iso.getUpper(); }

        android.util.Range<Long> exp = best.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
        if (exp != null) { b.exposureMinNs = exp.getLower(); b.exposureMaxNs = exp.getUpper(); }

        Float zoom = best.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        if (zoom != null && zoom > 0) b.maxDigitalZoom = zoom;

        Boolean flash = best.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
        if (flash != null) b.flash = flash;

        android.util.Range<Integer>[] fps =
                best.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (fps != null) {
            int max = 30;
            for (android.util.Range<Integer> r : fps) if (r.getUpper() > max) max = r.getUpper();
            b.fpsMax = max;
        }

        b.deviceId = sha256(b.manufacturer + "|" + b.model + "|" + b.device + "|"
                + b.cameraId + "|" + b.pixelWidth + "x" + b.pixelHeight);
        b.groupId = sha256(b.manufacturer + "|" + b.model + "|" + b.device);

        return b.build();
    }

    private static void stampDevice(CameraProfile.Builder b) {
        b.make = capitalise(Build.MANUFACTURER);
        b.manufacturer = Build.MANUFACTURER;
        b.model = Build.MODEL;
        b.device = Build.DEVICE;
        b.androidRelease = Build.VERSION.RELEASE;
        b.sdkInt = Build.VERSION.SDK_INT;
    }

    private static String capitalise(String s) {
        if (s == null || s.isEmpty()) return "Android";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase();
    }

    private static String sha256(String in) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(in.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(64);
            for (byte x : h) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return in;
        }
    }

    private CameraProfileHarvester() {}
}
