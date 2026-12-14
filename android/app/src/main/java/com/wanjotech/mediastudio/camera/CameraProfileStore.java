package com.wanjotech.mediastudio.camera;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;

/** Persists the profile; harvests once, then reuses. */
public final class CameraProfileStore {

    private static final String FILE = "wj_camera_profile.json";
    private static volatile CameraProfile cached;

    public static CameraProfile get(Context ctx) {
        CameraProfile p = cached;
        if (p != null) return p;

        File f = new File(ctx.getFilesDir(), FILE);
        if (f.exists()) {
            try {
                p = CameraProfile.fromJson(new JSONObject(read(f)));
                cached = p;
                return p;
            } catch (Exception ignored) {}
        }
        p = CameraProfileHarvester.harvest(ctx);
        cached = p;
        try { write(f, p.toJson().toString()); } catch (Exception ignored) {}
        return p;
    }

    public static void refresh(Context ctx) {
        cached = null;
        File f = new File(ctx.getFilesDir(), FILE);
        if (f.exists()) f.delete();
        get(ctx);
    }

    private static String read(File f) throws Exception {
        byte[] buf = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
        }
        return new String(buf, "UTF-8");
    }

    private static void write(File f, String s) throws Exception {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            out.write(s.getBytes("UTF-8"));
        }
    }

    private CameraProfileStore() {}
}
