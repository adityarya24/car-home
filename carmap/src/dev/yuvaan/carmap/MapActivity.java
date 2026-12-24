package dev.yuvaan.carmap;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.util.Log;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.Locale;

// A dark 3D map that follows the car. The map itself is assets/map.html
// (MapLibre, with OpenFreeMap tiles); this feeds it the GPS.
public class MapActivity extends Activity implements LocationListener {
    private static final String TAG = "CarMap", LAT = "lat", LON = "lon";

    private WebView web;
    private LocationManager lm;
    private boolean ready;
    private Location last;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        lm = getSystemService(LocationManager.class);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(16, 21, 31));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                ready = true;
                if (last != null) show(last);
            }

            // The page is the whole app: links in the map credits go nowhere.
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true;
            }
        });
        setContentView(web);
        // Start where the car was last seen, before the first fix.
        android.content.SharedPreferences p = getPreferences(MODE_PRIVATE);
        String at = p.contains(LAT) ? "#" + p.getFloat(LAT, 0) + "," + p.getFloat(LON, 0) : "";
        web.loadUrl("file:///android_asset/map.html" + at);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        }
    }

    // Behind Google Maps, or behind another app, it uses no GPS and draws nothing.
    @Override
    protected void onStart() {
        super.onStart();
        web.onResume();
        listen();
    }

    @Override
    protected void onStop() {
        super.onStop();
        web.onPause();
        lm.removeUpdates(this);
        if (last != null) getPreferences(MODE_PRIVATE).edit()
                .putFloat(LAT, (float) last.getLatitude()).putFloat(LON, (float) last.getLongitude()).apply();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] granted) {
        listen();
    }

    private void listen() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        try {
            for (String p : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (last == null || l.getElapsedRealtimeNanos() > last.getElapsedRealtimeNanos())) last = l;
            }
            if (ready && last != null) show(last);
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "No GPS", e);
        }
    }

    @Override
    public void onLocationChanged(Location l) {
        last = l;
        if (ready) show(l);
    }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    private void show(Location l) {
        // GPS heading means nothing at walking pace, so the map keeps its last one.
        boolean heading = l.hasBearing() && l.getSpeed() > 1.5f;
        web.evaluateJavascript(String.format(Locale.ROOT, "car(%f,%f,%s,%f)", l.getLatitude(), l.getLongitude(),
                heading ? String.valueOf(l.getBearing()) : "null", l.getSpeed() * 3.6f), null);
    }
}
