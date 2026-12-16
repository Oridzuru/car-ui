package com.autonavi.portable;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Opt-in Android Emulator integration test only. Never feeds any data into the navigation SDK. */
final class EmulatorReplay {
    private final LaneProjection reference;
    private final LocationManager location;
    private final File file;
    private final long expires;

    private EmulatorReplay(Context context, LaneProjection reference, File file, long expires) {
        this.location = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        this.reference = reference;
        this.file = file;
        this.expires = expires;
    }

    static EmulatorReplay open(Context context) {
        if (!"ranchu".equals(Build.HARDWARE) && !"goldfish".equals(Build.HARDWARE)) return null;
        try {
            File dir = context.getExternalFilesDir(null);
            if (dir == null) return null;
            File file = new File(dir, "carui-lane-replay-v1.json");
            if (!file.isFile() || file.length() > 32768) return null;
            byte[] input = new byte[(int) file.length()];
            try (DataInputStream stream = new DataInputStream(new FileInputStream(file))) {
                stream.readFully(input);
            }
            JSONObject data = new JSONObject(new String(input, StandardCharsets.UTF_8));
            long expires = data.getLong("expires");
            long ttl = expires - System.currentTimeMillis() / 1000;
            if (ttl <= 0 || ttl > 900) return null;
            JSONArray points = data.getJSONArray("coordinates");
            int count = points.length();
            if (count < 2 || count > 512) return null;
            double[] lon = new double[count], lat = new double[count];
            for (int i = 0; i < count; i++) {
                JSONArray point = points.getJSONArray(i);
                lon[i] = point.getDouble(0);
                lat[i] = point.getDouble(1);
                if (!(Math.abs(lon[i]) <= 180 && Math.abs(lat[i]) < 90)) return null;
            }
            return new EmulatorReplay(context, new LaneProjection(lon, lat), file, expires);
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w("RoadLaneView", "invalid emulator fixture");
            return null;
        }
    }

    double sample(int lanes) {
        try {
            if (System.currentTimeMillis() / 1000 >= expires || !file.isFile()) return Double.NaN;
            Location fix = location.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (fix == null) return Double.NaN;
            long age = SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos();
            if (age < 0 || age > 2500000000L) return Double.NaN;
            return reference.match(fix.getLongitude(), fix.getLatitude(), lanes);
        } catch (RuntimeException denied) {
            return Double.NaN;
        }
    }
}
