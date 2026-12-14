package com.wanjotech.mediastudio.camera;

import org.json.JSONObject;

/** Immutable hardware-derived disguise profile. Built once, read many times. */
public final class CameraProfile {

    public final String facing, cameraId, label, deviceId, groupId;
    public final int pixelWidth, pixelHeight, orientation, hardwareLevel;
    public final float sensorWidthMm, sensorHeightMm, focalMm, focal35mm, fNumber;
    public final int isoMin, isoMax, sdkInt;
    public final long exposureMinNs, exposureMaxNs;
    public final float maxDigitalZoom, fpsMax;
    public final boolean flash;
    public final String make, model, manufacturer, device, androidRelease;

    private CameraProfile(Builder b) {
        facing = b.facing; cameraId = b.cameraId; label = b.label;
        deviceId = b.deviceId; groupId = b.groupId;
        pixelWidth = b.pixelWidth; pixelHeight = b.pixelHeight;
        orientation = b.orientation; hardwareLevel = b.hardwareLevel;
        sensorWidthMm = b.sensorWidthMm; sensorHeightMm = b.sensorHeightMm;
        focalMm = b.focalMm; focal35mm = b.focal35mm; fNumber = b.fNumber;
        isoMin = b.isoMin; isoMax = b.isoMax; sdkInt = b.sdkInt;
        exposureMinNs = b.exposureMinNs; exposureMaxNs = b.exposureMaxNs;
        maxDigitalZoom = b.maxDigitalZoom; fpsMax = b.fpsMax; flash = b.flash;
        make = b.make; model = b.model; manufacturer = b.manufacturer;
        device = b.device; androidRelease = b.androidRelease;
    }

    public double aspectRatio() { return (double) pixelWidth / (double) pixelHeight; }

    public JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("facing", facing); o.put("label", label);
        o.put("deviceId", deviceId); o.put("groupId", groupId);
        o.put("pixelWidth", pixelWidth); o.put("pixelHeight", pixelHeight);
        o.put("orientation", orientation); o.put("hardwareLevel", hardwareLevel);
        o.put("sensorWidthMm", sensorWidthMm); o.put("sensorHeightMm", sensorHeightMm);
        o.put("focalMm", focalMm); o.put("focal35mm", focal35mm); o.put("fNumber", fNumber);
        o.put("isoMin", isoMin); o.put("isoMax", isoMax);
        o.put("exposureMinNs", exposureMinNs); o.put("exposureMaxNs", exposureMaxNs);
        o.put("maxDigitalZoom", maxDigitalZoom); o.put("fpsMax", fpsMax);
        o.put("flash", flash); o.put("make", make); o.put("model", model);
        o.put("manufacturer", manufacturer); o.put("device", device);
        o.put("androidRelease", androidRelease); o.put("sdkInt", sdkInt);
        return o;
    }

    public static CameraProfile fromJson(JSONObject o) {
        Builder b = new Builder();
        b.facing = o.optString("facing", "environment");
        b.label = o.optString("label", "camera2 0, facing back");
        b.deviceId = o.optString("deviceId", "");
        b.groupId = o.optString("groupId", "");
        b.pixelWidth = o.optInt("pixelWidth", 4032);
        b.pixelHeight = o.optInt("pixelHeight", 3024);
        b.orientation = o.optInt("orientation", 90);
        b.hardwareLevel = o.optInt("hardwareLevel", 1);
        b.sensorWidthMm = (float) o.optDouble("sensorWidthMm", 5.76);
        b.sensorHeightMm = (float) o.optDouble("sensorHeightMm", 4.29);
        b.focalMm = (float) o.optDouble("focalMm", 4.3);
        b.focal35mm = (float) o.optDouble("focal35mm", 26);
        b.fNumber = (float) o.optDouble("fNumber", 1.8);
        b.isoMin = o.optInt("isoMin", 50);
        b.isoMax = o.optInt("isoMax", 3200);
        b.exposureMinNs = o.optLong("exposureMinNs", 16000);
        b.exposureMaxNs = o.optLong("exposureMaxNs", 33000000);
        b.maxDigitalZoom = (float) o.optDouble("maxDigitalZoom", 8);
        b.fpsMax = (float) o.optDouble("fpsMax", 30);
        b.flash = o.optBoolean("flash", false);
        b.make = o.optString("make", "Google");
        b.model = o.optString("model", "Pixel");
        b.manufacturer = o.optString("manufacturer", "Google");
        b.device = o.optString("device", "device");
        b.androidRelease = o.optString("androidRelease", "14");
        b.sdkInt = o.optInt("sdkInt", 34);
        b.cameraId = o.optString("cameraId", "0");
        return b.build();
    }

    public static final class Builder {
        String facing = "environment", cameraId = "0", label = "camera2 0, facing back";
        String deviceId = "", groupId = "";
        int pixelWidth = 4032, pixelHeight = 3024, orientation = 90, hardwareLevel = 1;
        float sensorWidthMm = 5.76f, sensorHeightMm = 4.29f, focalMm = 4.3f;
        float focal35mm = 26f, fNumber = 1.8f, maxDigitalZoom = 8f, fpsMax = 30f;
        int isoMin = 50, isoMax = 3200, sdkInt = 34;
        long exposureMinNs = 16000L, exposureMaxNs = 33000000L;
        boolean flash = false;
        String make = "Google", model = "Pixel", manufacturer = "Google";
        String device = "device", androidRelease = "14";
        public CameraProfile build() { return new CameraProfile(this); }
    }
}
