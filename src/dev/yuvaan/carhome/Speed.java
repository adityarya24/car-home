package dev.yuvaan.carhome;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

// Speed from the box's GPS, and whether the car is on a drive. A stop at a
// light is still a drive; two minutes without moving is parked.
final class Speed implements LocationListener {
    interface Listener {
        void onSpeed(int kmh, boolean driving); // kmh -1: GPS has gone quiet
    }

    static final float START_KMH = 10, STILL_KMH = 3;
    static final int START_FIXES = 3; // one a second; a lone jump is GPS noise
    static final long PARKED_MS = 2 * 60 * 1000, QUIET_MS = 5000;

    private final LocationManager lm;
    private final Listener out;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean driving;
    private long lastFix = -QUIET_MS, lastMoved = -PARKED_MS;
    private int kmh = -1, fast;

    Speed(Context c, Listener out) {
        lm = c.getSystemService(LocationManager.class);
        this.out = out;
    }

    void start() {
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
        } catch (SecurityException | IllegalArgumentException e) {
            Log.w("CarHome", "No GPS speed", e);
        }
        main.removeCallbacks(check);
        main.post(check);
    }

    void stop() {
        lm.removeUpdates(this);
        main.removeCallbacks(check);
    }

    @Override
    public void onLocationChanged(Location l) {
        fix(speed(l), SystemClock.elapsedRealtime());
        out.onSpeed(kmh, driving);
    }

    // Indoors a still box reports speeds smaller than their own error, enough
    // to look like a drive. Only believe a speed that is larger than its error.
    static float speed(Location l) {
        if (!l.hasSpeed()) return 0;
        float mps = l.getSpeed();
        return l.hasSpeedAccuracy() && mps < l.getSpeedAccuracyMetersPerSecond() ? 0 : mps * 3.6f;
    }

    // Needed on older Androids, where these have no default body.
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    void fix(float speed, long now) {
        lastFix = now;
        // GPS wanders a little while standing still.
        kmh = speed < STILL_KMH ? 0 : Math.round(speed);
        fast = speed >= START_KMH ? fast + 1 : 0;
        if (fast >= START_FIXES) driving = true;
        if (speed >= STILL_KMH) lastMoved = now;
        settle(now);
    }

    void settle(long now) {
        if (now - lastFix >= QUIET_MS) kmh = -1;
        // No GPS (a tunnel, a flyover) says nothing about being parked.
        else if (now - lastMoved >= PARKED_MS) driving = false;
    }

    int kmh() { return kmh; }

    boolean driving() { return driving; }

    private final Runnable check = new Runnable() {
        @Override
        public void run() {
            settle(SystemClock.elapsedRealtime());
            out.onSpeed(kmh, driving);
            main.postDelayed(this, 1000);
        }
    };
}
