package com.wanjotech.mediastudio.camera;

import android.location.Location;
import android.media.ExifInterface;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Stamps harvested camera metadata onto a JPEG so it reads as camera-original. */
public final class ExifForger {

    public static byte[] forge(byte[] jpeg, CameraProfile p, Location loc) {
        File tmp = null;
        try {
            tmp = File.createTempFile("wjexif", ".jpg");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(jpeg); }

            ExifInterface e = new ExifInterface(tmp.getAbsolutePath());
            e.setAttribute(ExifInterface.TAG_MAKE, p.make);
            e.setAttribute(ExifInterface.TAG_MODEL, p.model);
            e.setAttribute(ExifInterface.TAG_SOFTWARE, "Wanjotech Media Studio");
            e.setAttribute(ExifInterface.TAG_F_NUMBER, rational(Math.round(p.fNumber * 10), 10));
            e.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, rational(Math.round(p.focalMm * 100), 100));
            e.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, String.valueOf(Math.round(p.focal35mm)));
            e.setAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS, String.valueOf(clampIso(p)));
            e.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, rational(1, Math.max(30, Math.round(p.fpsMax * 2))));
            e.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, String.valueOf(p.pixelWidth));
            e.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, String.valueOf(p.pixelHeight));
            e.setAttribute(ExifInterface.TAG_WHITE_BALANCE, "0");
            e.setAttribute(ExifInterface.TAG_FLASH, p.flash ? "16" : "0");
            // canvas output is already upright, so Orientation stays normal
            e.setAttribute(ExifInterface.TAG_ORIENTATION, "1");
            e.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL,
                    new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(new Date()));

            if (loc != null) {
                double[] dms = toDms(loc.getLatitude());
                e.setAttribute(ExifInterface.TAG_GPS_LATITUDE, dms[0] + "/1," + dms[1] + "/1," + dms[2] + "/1000");
                e.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, loc.getLatitude() >= 0 ? "N" : "S");
                dms = toDms(loc.getLongitude());
                e.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, dms[0] + "/1," + dms[1] + "/1," + dms[2] + "/1000");
                e.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, loc.getLongitude() >= 0 ? "E" : "W");
            }

            e.saveAttributes();
            return readAll(tmp);
        } catch (Exception ex) {
            return jpeg;
        } finally {
            if (tmp != null) tmp.delete();
        }
    }

    private static int clampIso(CameraProfile p) {
        int mid = (p.isoMin + p.isoMax) / 4;
        return Math.max(p.isoMin, Math.min(p.isoMax, Math.max(mid, 100)));
    }

    private static double[] toDms(double deg) {
        deg = Math.abs(deg);
        int d = (int) deg;
        double mf = (deg - d) * 60;
        int m = (int) mf;
        int s = (int) Math.round((mf - m) * 60 * 1000);
        return new double[]{d, m, s};
    }

    private static String rational(long num, long den) {
        return num + "/" + den;
    }

    private static byte[] readAll(File f) throws Exception {
        byte[] buf = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
        }
        return buf;
    }

    private ExifForger() {}
}
