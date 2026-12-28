package dev.yuvaan.carhome;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;
import android.util.Log;
import android.media.AudioManager;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.SystemClock;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Scanner;

public class HomeActivity extends Activity {
    static final String MAPS = "com.google.android.apps.maps";
    // Our own map (carmap/), shown until a route needs Google's.
    static final String CARMAP = "dev.yuvaan.carmap";
    static final String YOUTUBE = "com.google.android.youtube";
    static final String SETTINGS = "com.android.settings";
    // The music app the dock, the card and spoken "play" use (Spotify since 30 Nov 2026).
    static final String MUSIC = "com.spotify.music";
    private static final String MEDIA = "media", LAST_APP = "lastApp", WAS_PLAYING = "wasPlaying", RESUMED_BOOT = "resumedBoot";
    static final String CARPLAY = "com.suding.speedplay";
    static final String DIALER = "com.google.android.dialer";

    // Left column and Maps panel, as layout weights.
    private static final int LEFT_WEIGHT = 37, MAPS_WEIGHT = 63;
    // Home address (set on the first tap of Home, long press to change), the
    // exact point of the suggestion it was picked from, and the last location
    // fix, kept for boots before Maps has a new one.
    private static final String PLACES = "places", HOME = "home", HOME_AT = "homeAt", LAST_LAT = "lat", LAST_LON = "lon";

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView songTitle, songArtist;
    private ImageView songIcon, playPause;
    private View musicCard;
    private static final String LIGHT = "Lights";
    private MediaController controller;
    private MediaSessionManager sessions;
    private AppPanel maps, video;
    private SiriWatch siri;
    private View kidColumn;
    private LinearLayout row;
    private View left;
    private View keys;
    private Keys keyboard;
    static volatile HomeActivity live;
    // On screen. Not hasWindowFocus(): the map in the panel usually has that.
    static volatile boolean showing;

    // Our own map between routes, unless --es map google chose Google Maps always.
    private boolean ownMap() {
        return Ui.installed(this, CARMAP) && !"google".equals(getSharedPreferences("map", MODE_PRIVATE).getString("map", ""));
    }

    // The dock's map button swaps the panel between our map and Google Maps.
    void openMaps() {
        if (closeFuel()) return;
        if (maps.pkg.equals(CARMAP) || !ownMap()) maps.show(MAPS, "Maps");
        else maps.show(CARMAP, "Map");
    }

    // Google Maps started or ended a route. Going from one route to the next
    // drops its notification for a moment, so wait before switching back.
    void onRoute(boolean on) {
        main.post(() -> {
            main.removeCallbacks(ourMap);
            if (!on) main.postDelayed(ourMap, AFTER_ROUTE_MS);
        });
    }

    private static final long AFTER_ROUTE_MS = 20 * 1000;
    private final Runnable ourMap = () -> {
        if (maps != null && maps.pkg.equals(MAPS) && ownMap()) maps.show(CARMAP, "Map");
    };

    private FrameLayout root;
    private DriveView drive;
    private Speed speed;
    private View shortcuts;
    private View nightShade;
    // From the weather call; null until it has answered once.
    private static volatile Boolean isDay;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        log = new CarLog(this);
        setContentView(build());
        live = this;
        siri = new SiriWatch(this);
        siri.start();
        speed = new Speed(this, (kmh, driving) -> {
            log.tick(kmh, driving, android.os.SystemClock.elapsedRealtime());
            if (android.os.SystemClock.uptimeMillis() > previewUntil) onSpeed(kmh, driving);
        });
        speed.start();
        startWeather();
        sessions = getSystemService(MediaSessionManager.class);
        main.postDelayed(this::resumeAfterBoot, 10 * 1000);
        main.postDelayed(() -> CarTap.keepEnabled(this), 30 * 1000);
        main.postDelayed(() -> Ears.warm(this), 15 * 1000); // after the welcome and the first map
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
        CarTap.keepEnabled(this);
        watchMedia();
        main.removeCallbacks(tick);
        main.post(tick);
        showNight();
        showLog(); // the days left, the km left
        showing = true;
        CarTap.showOverApps(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        showing = false;
        if (hello != null) hello.leave(); // it must not keep the dock hidden
        // Not while the voice button listens: that is see-through, home stays in view.
        main.postDelayed(() -> {
            if (!showing && !VoiceKey.busy()) CarTap.showOverApps(true);
        }, 300);
        main.removeCallbacks(tick);
        try {
            sessions.removeOnActiveSessionsChangedListener(sessionsChanged);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (live == this) live = null;
        if (siri != null) siri.stop();
        if (speed != null) speed.stop();
        if (keys != null) getWindowManager().removeView(keys);
        if (maps != null) maps.release();
        if (video != null) video.release();
        main.removeCallbacksAndMessages(null);
        if (controller != null) controller.unregisterCallback(mediaCallback);
        super.onDestroy();
    }

    // Preview the driving screen over adb, until the next GPS check:
    // am start -n dev.yuvaan.carhome/.HomeActivity --ei speed 48
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.hasExtra("speed")) {
            previewUntil = android.os.SystemClock.uptimeMillis() + 15000;
            onSpeed(intent.getIntExtra("speed", 0), true);
        }
        // --es engine demo: the engine screen; --es engine drive: a minute of the driving look.
        String look = intent.getStringExtra("engine");
        if (look != null) {
            closeFuel();
            if (look.equals("demo")) openEngine();
            demo(look.equals("drive"));
        }
        String map = intent.getStringExtra("map");
        if (map != null) {
            getSharedPreferences("map", MODE_PRIVATE).edit().putString("map", map).apply();
            if (maps.pkg.equals(ownMap() ? MAPS : CARMAP)) openMaps();
        }
        String name = intent.getStringExtra("name");
        if (name != null) Welcome.setName(this, name);
        if (intent.hasExtra("ai")) startActivity(new Intent(this, KeyEntry.class));
        if (name != null || intent.hasExtra("welcome")) welcome(root, false);
        if (intent.hasExtra("fuel")) log.setFuel(intent.getStringExtra("fuel"));
        if (intent.hasExtra("tank")) log.setTank(intent.getIntExtra("tank", 45));
        for (String paper : new String[]{CarLog.INSURANCE, CarLog.PUC}) {
            String day = intent.getStringExtra(paper);
            if (day != null) log.setEnds(paper, java.time.LocalDate.parse(day));
        }
        if (intent.hasExtra("paid")) openFuel(intent.getStringExtra("paid"), intent.getBooleanExtra("full", false));
        showLog();
    }

    private Welcome hello;
    private CarLog log;
    private FuelPanel fuel;
    private TextView fuelTile, lightTile;

    private EnginePanel engine;

    private void openEngine() {
        closeFuel();
        engine = new EnginePanel(this, () -> demo(false), this::stopDemo);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -1);
        lp.rightMargin = Ui.dp(this, Dock.WIDTH_DP);
        root.addView(engine, lp);
        engine.show(null);
    }

    // Made-up readings, for a look without a car. Never saved, and gone as soon
    // as the engine screen closes or the car really moves.
    private void demo(boolean driving) {
        stopDemo();
        long from = android.os.SystemClock.uptimeMillis();
        demoTick = new Runnable() {
            @Override
            public void run() {
                float t = (android.os.SystemClock.uptimeMillis() - from) / 1000f;
                if (speed.driving() || driving && t > 60) {
                    stopDemo();
                    return;
                }
                Engine e = Engine.demo(t);
                if (engine != null) engine.show(e);
                if (driving) {
                    previewUntil = android.os.SystemClock.uptimeMillis() + 1000;
                    drive.setEngine(e);
                    onSpeed(e.kmh, true);
                }
                main.postDelayed(this, 100);
            }
        };
        main.post(demoTick);
    }

    private void stopDemo() {
        if (demoTick != null) main.removeCallbacks(demoTick);
        demoTick = null;
        drive.setEngine(null);
        if (engine != null) engine.show(null);
    }

    private Runnable demoTick;

    // paid: what a spoken fill said, or "".
    void openFuel(String paid, boolean full) {
        closeFuel();
        fuel = new FuelPanel(this, log, paid, full, this::nearestPump, this::showLog);
        // The dock stays in reach.
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -1);
        lp.rightMargin = Ui.dp(this, Dock.WIDTH_DP);
        root.addView(fuel, lp);
    }

    // Whichever panel is over the home screen, fuel or engine.
    private boolean closeFuel() {
        boolean open = fuel != null && fuel.isAttachedToWindow();
        if (open) fuel.close();
        fuel = null;
        if (engine != null && engine.isAttachedToWindow()) {
            engine.close();
            open = true;
        }
        engine = null;
        return open;
    }

    private void nearestPump() {
        navigate(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode("petrol pump"))).setPackage(MAPS));
    }

    // What the log says on the home screen itself.
    private void showLog() {
        int km = log.range();
        fuelTile.setText(km < 0 ? log.fuel() : "~" + km + " km");
        drive.setNotice(log.warning());
    }

    private void welcome(FrameLayout over, boolean quiet) {
        if (hello != null) hello.leave();
        hello = new Welcome(this, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), quiet);
        over.addView(hello, new FrameLayout.LayoutParams(-1, -1));
        hello.post(hello::play);
    }

    private long previewUntil; // --ei speed 48 holds the driving look for 15 s

    // Driving hides the shortcuts and gives their room to the speed and road.
    void onSpeed(int kmh, boolean driving) {
        drive.setSpeed(kmh);
        drive.setDriving(driving);
        shortcuts.setVisibility(driving ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onBackPressed() {
        // Home screen: back goes nowhere.
    }

    private View build() {
        root = new FrameLayout(this);
        root.setBackground(Ui.backdrop());

        LinearLayout screen = new LinearLayout(this);
        root.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        row = new LinearLayout(this);
        screen.addView(row, new LinearLayout.LayoutParams(0, -1, 1));
        // The same bar CarTap shows over apps, so the apps never move.
        screen.addView(new Dock(this, this::openMaps, false), new LinearLayout.LayoutParams(Ui.dp(this, Dock.WIDTH_DP), -1));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        this.left = left;
        row.addView(left, new LinearLayout.LayoutParams(0, -1, LEFT_WEIGHT));

        drive = new DriveView(this);
        // Tap for the engine screen, long press for every installed app.
        drive.setOnClickListener(v -> openEngine());
        drive.setOnLongClickListener(v -> {
            startActivity(new Intent(this, AppsActivity.class));
            return true;
        });
        left.addView(drive, new LinearLayout.LayoutParams(-1, 0, 1));
        int side = Ui.dp(this, 10);
        shortcuts = shortcuts();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(side, Ui.dp(this, 6), side, 0);
        left.addView(shortcuts, lp);
        lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 66));
        lp.setMargins(side, Ui.dp(this, 8), side, side);
        left.addView(musicCard(), lp);

        row.addView(mapsPanel(), new LinearLayout.LayoutParams(0, -1, MAPS_WEIGHT));
        // Night: a light shade over everything, Maps included, so the screen
        // doesn't glare or reflect in the windscreen. It never takes touches.
        nightShade = new View(this);
        nightShade.setBackgroundColor(Color.argb(40, 0, 0, 0));
        nightShade.setVisibility(View.GONE);
        root.addView(nightShade, new FrameLayout.LayoutParams(-1, -1));
        showLog();
        if (Welcome.due(this)) welcome(root, CarLog.shortStop(this));
        return root;
    }

    // Called by CarIme when Maps in the panel starts or stops typing. The keys
    // get their own non-focusable window: touching the home window would take
    // focus from Maps and close its search box.
    void showKeys(boolean show, String pkg) {
        main.post(() -> {
            if (keys == null) {
                if (!show) return;
                FrameLayout box = new FrameLayout(this);
                int pad = Ui.dp(this, 10);
                box.setPadding(pad, 0, pad, pad);
                keyboard = new Keys(this, CarIme.REMOTE);
                box.addView(keyboard);
                keys = box;
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        -1, -2, WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.BOTTOM;
                lp.token = getWindow().getDecorView().getWindowToken();
                getWindowManager().addView(keys, lp);
            }
            if (show) keyboard.setChips(MAPS.equals(pkg), CarIme.recents(this));
            keys.setVisibility(show ? View.VISIBLE : View.GONE);
        });
    }

    // Art, song, and two big buttons in one strip. Tap it for the music app.
    private View musicCard() {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.flat(this, 16, TILE));
        int p = Ui.dp(this, 8);
        card.setPadding(p, p, 0, p);
        songIcon = new SquareImage(this);
        songIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        songIcon.setBackground(Ui.flat(this, 11, TILE));
        songIcon.setClipToOutline(true);
        card.addView(songIcon, new LinearLayout.LayoutParams(-2, -1));

        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setGravity(Gravity.CENTER_VERTICAL);
        names.setPadding(Ui.dp(this, 9), 0, 0, 0);
        songTitle = Ui.text(this, "Nothing playing", 14, Color.WHITE, true);
        songTitle.setSingleLine(false);
        songTitle.setMaxLines(2);
        songArtist = Ui.text(this, "Spotify", 12, Color.rgb(151, 160, 176), false);
        names.addView(songTitle);
        names.addView(songArtist);
        card.addView(names, new LinearLayout.LayoutParams(0, -1, 1));

        playPause = control(R.drawable.ic_play, v -> transport(1));
        card.addView(playPause, new LinearLayout.LayoutParams(Ui.dp(this, 42), -1));
        card.addView(control(R.drawable.ic_next, v -> transport(2)), new LinearLayout.LayoutParams(Ui.dp(this, 42), -1));
        card.setOnClickListener(v -> {
            if (controller != null) Ui.open(this, controller.getPackageName());
            else Ui.open(this, MUSIC);
        });
        musicCard = card;
        return card;
    }

    private static final int TILE = Color.rgb(27, 33, 45);

    // Square, as big as its slot allows, so the art grows with the card.
    private static final class SquareImage extends ImageView {
        SquareImage(Context c) { super(c); }

        @Override
        protected void onMeasure(int w, int h) {
            int size = Math.min(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
            setMeasuredDimension(size, size);
        }
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            drive.invalidate(); // the clock
            main.postDelayed(this, 1000);
        }
    };

    private ImageView control(int icon, View.OnClickListener l) {
        ImageView v = new ImageView(this);
        v.setImageResource(icon);
        int p = Ui.dp(this, 9);
        v.setPadding(p, p, p, p);
        v.setOnClickListener(l);
        return v;
    }

    // Four big one-tap jobs, two rows of two, while parked; the apps are in the Dock.
    private View shortcuts() {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this), bottom = new LinearLayout(this);
        grid.addView(top, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        under.topMargin = Ui.dp(this, 7);
        grid.addView(bottom, under);
        shortcut(top, "Home", R.drawable.ic_home_blue, v -> goHome()).setOnLongClickListener(v -> {
            askHome();
            return true;
        });
        fuelTile = shortcut(top, "Petrol", R.drawable.ic_fuel, v -> openFuel("", false));
        shortcut(bottom, "Kids", R.drawable.ic_kid, v -> kidsMode());
        // Car's ambient light kit: tap switches it on or off, long press puts it on music.
        lightTile = shortcut(bottom, LIGHT, R.drawable.ic_light, v -> light((TextView) v, AmbientLight.TOGGLE));
        lightTile.setOnLongClickListener(v -> {
            light((TextView) v, AmbientLight.MUSIC);
            return true;
        });
        return grid;
    }

    // The voice button's own commands. Main thread.
    void does(VoiceCommand.Kind k) {
        switch (k) {
            case HOME: goHome(); break;
            case PUMP: nearestPump(); break;
            case KIDS: closeFuel(); kidsMode(); break;
            case KIDS_OFF: exitKidsMode(); break;
            case MAP: closeFuel(); break;
            case LIGHT_ON: light(lightTile, AmbientLight.ON); break;
            case LIGHT_OFF: light(lightTile, AmbientLight.OFF); break;
            default:
        }
    }

    private void light(TextView b, int job) {
        if (!b.isEnabled()) return;
        b.setEnabled(false);
        b.setText("…");
        AmbientLight.run(this, job, word -> {
            b.setText(word);
            main.postDelayed(() -> {
                b.setText(LIGHT);
                b.setEnabled(true);
            }, 2500);
        });
    }

    private void goHome() {
        SharedPreferences p = getSharedPreferences(PLACES, MODE_PRIVATE);
        String home = p.getString(HOME, "");
        if (home.isEmpty()) {
            askHome();
            return;
        }
        // A picked suggestion has its exact point; typed text is left to Maps to find.
        String q = p.getString(HOME_AT, home);
        navigate(new Intent(Intent.ACTION_VIEW,
                Uri.parse("google.navigation:q=" + Uri.encode(q))).setPackage(MAPS));
    }

    // Typing shows up to four matching places near the car, so it is clear the
    // right "Sector 21" is the one being saved. Picking one keeps its exact point.
    private void askHome() {
        SharedPreferences p = getSharedPreferences(PLACES, MODE_PRIVATE);
        EditText in = new EditText(this);
        in.setSingleLine();
        in.setHint("Type your area, then pick it below");
        in.setText(p.getString(HOME, ""));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        box.addView(in);
        box.addView(list);
        // [0] = point of the picked suggestion, kept until the text is edited again.
        String[] at = {p.getString(HOME_AT, null)};
        int[] typed = {0};
        boolean[] filling = {false};
        in.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                if (filling[0]) return;
                at[0] = null;
                String q = s.toString().trim();
                int mine = ++typed[0];
                if (q.length() < 3) {
                    list.removeAllViews();
                    return;
                }
                // Wait for a pause in typing, and drop answers to older text.
                main.postDelayed(() -> {
                    if (mine != typed[0]) return;
                    new Thread(() -> {
                        List<String[]> found = suggestPlaces(HomeActivity.this, q);
                        main.post(() -> {
                            if (mine != typed[0]) return;
                            list.removeAllViews();
                            for (String[] f : found) {
                                TextView row = Ui.text(HomeActivity.this, "📍 " + f[0], 15, Color.WHITE, false);
                                row.setPadding(0, Ui.dp(HomeActivity.this, 9), 0, Ui.dp(HomeActivity.this, 9));
                                row.setOnClickListener(v -> {
                                    filling[0] = true;
                                    in.setText(f[0]);
                                    in.setSelection(f[0].length());
                                    filling[0] = false;
                                    at[0] = f[1];
                                    list.removeAllViews();
                                });
                                list.addView(row);
                            }
                        });
                    }).start();
                }, 500);
            }
        });
        new AlertDialog.Builder(this)
                .setTitle("Home address")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    SharedPreferences.Editor e = p.edit().putString(HOME, in.getText().toString().trim());
                    if (at[0] != null) e.putString(HOME_AT, at[0]);
                    else e.remove(HOME_AT);
                    e.apply();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // Places matching `q`, nearest to the car first: [label, "lat,lon"]. Photon
    // (OSM data, made for search-as-you-type, no key) rather than the box's
    // geocoder, which answers in Vietnamese. Empty when offline.
    private static List<String[]> suggestPlaces(Context c, String q) {
        List<String[]> out = new java.util.ArrayList<>();
        SharedPreferences p = c.getSharedPreferences(PLACES, MODE_PRIVATE);
        String near = p.contains(LAST_LAT) ? "&lat=" + p.getString(LAST_LAT, "") + "&lon=" + p.getString(LAST_LON, "") : "";
        try {
            URL u = new URL("https://photon.komoot.io/api/?limit=4&lang=en&q=" + Uri.encode(q) + near);
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            conn.setRequestProperty("User-Agent", "CarHome/0.9");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            try (InputStream in = conn.getInputStream(); Scanner sc = new Scanner(in).useDelimiter("\\A")) {
                org.json.JSONArray features = new JSONObject(sc.next()).getJSONArray("features");
                for (int i = 0; i < features.length(); i++) {
                    JSONObject f = features.getJSONObject(i), pr = f.getJSONObject("properties");
                    org.json.JSONArray xy = f.getJSONObject("geometry").getJSONArray("coordinates");
                    StringBuilder label = new StringBuilder();
                    for (String k : new String[]{"name", "street", "district", "city", "state"}) {
                        String v = pr.optString(k, "");
                        if (!v.isEmpty() && label.indexOf(v) < 0) label.append(label.length() > 0 ? ", " : "").append(v);
                    }
                    if (label.length() > 0) out.add(new String[]{label.toString(), xy.getDouble(1) + "," + xy.getDouble(0)});
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private TextView shortcut(LinearLayout row, String label, int icon, View.OnClickListener l) {
        TextView t = Ui.text(this, label, 15, Color.WHITE, true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(Ui.dp(this, 11), 0, Ui.dp(this, 4), 0);
        t.setBackground(Ui.flat(this, 14, TILE));
        Drawable d = getDrawable(icon);
        int size = Ui.dp(this, 22);
        d.setBounds(0, 0, size, size);
        t.setCompoundDrawables(d, null, null, null);
        t.setCompoundDrawablePadding(Ui.dp(this, 8));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        if (row.getChildCount() > 0) lp.leftMargin = Ui.dp(this, 7);
        row.addView(t, lp);
        return t;
    }

    private View mapsPanel() {
        boolean ours = ownMap();
        maps = new AppPanel(this, ours ? CARMAP : MAPS, ours ? "Map" : "Maps", 0.8f, 0);
        return maps;
    }

    // Kids mode: YouTube live on the left (60%) instead of the clock column,
    // Maps on the right. Maps' nav voice ducks the video on its own.
    private void kidsMode() {
        if (video != null) return;
        video = new AppPanel(this, YOUTUBE, "YouTube", 0.75f, 14);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 8);
        column.setPadding(pad, pad, pad, pad);
        column.addView(video, new LinearLayout.LayoutParams(-1, 0, 1));
        // Its own bar under the video, so it never covers YouTube's buttons.
        TextView exit = Ui.text(this, "✕  Exit kids mode", 14, Color.WHITE, true);
        exit.setGravity(Gravity.CENTER);
        exit.setBackground(Ui.flat(this, 14, TILE));
        exit.setOnClickListener(v -> exitKidsMode());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 38));
        lp.topMargin = Ui.dp(this, 8);
        column.addView(exit, lp);
        kidColumn = column;
        left.setVisibility(View.GONE);
        row.addView(column, 0, new LinearLayout.LayoutParams(0, -1, 60));
        maps.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 40));
    }

    private void exitKidsMode() {
        if (video == null) return;
        video.release();
        row.removeView(kidColumn);
        video = null;
        kidColumn = null;
        left.setVisibility(View.VISIBLE);
        maps.setLayoutParams(new LinearLayout.LayoutParams(0, -1, MAPS_WEIGHT));
    }

    // A spoken route: show it in the Maps panel, not full screen.
    boolean navigate(Intent route) {
        closeFuel();
        if (maps == null || !maps.open(route)) return false;
        maps.pkg = MAPS; // so the panel keeps Google Maps running, not our map
        main.removeCallbacks(ourMap);
        return true;
    }

    // Spotify's song now, or null; a paused one only if asked for.
    static String spotifySong(boolean orPaused) {
        MediaController c = spotify();
        if (c == null || !orPaused && c.getPlaybackState().getState() != PlaybackState.STATE_PLAYING) return null;
        MediaMetadata m = c.getMetadata();
        return m.getString(MediaMetadata.METADATA_KEY_TITLE) + " / " + m.getString(MediaMetadata.METADATA_KEY_ARTIST);
    }

    // How far into that song it is, in ms.
    static long spotifyAt() {
        MediaController c = spotify();
        if (c == null) return 0;
        PlaybackState st = c.getPlaybackState();
        boolean moving = st.getState() == PlaybackState.STATE_PLAYING;
        return st.getPosition() + (moving ? SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime() : 0);
    }

    private static MediaController spotify() {
        HomeActivity h = live;
        if (h == null) return null;
        try {
            for (MediaController c : h.sessions.getActiveSessions(new ComponentName(h, MediaListener.class))) {
                if (MUSIC.equals(c.getPackageName()) && c.getMetadata() != null && c.getPlaybackState() != null) return c;
            }
        } catch (SecurityException e) {
            Log.w("CarHomeVoice", "No media access");
        }
        return null;
    }

    // After a spoken "play", come back home once the song is running. It can
    // drop back to loading right after it starts, so look more than once.
    static void backHomeSoon() {
        backHome(8);
    }

    private static void backHome(int tries) {
        HomeActivity h = live;
        if (h == null) return;
        h.main.postDelayed(() -> {
            if (spotifySong(false) != null) h.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            else if (tries > 1) backHome(tries - 1);
        }, 1000);
    }

    // True when pkg runs inside one of the home-screen panels.
    boolean inPanel(String pkg) {
        return pkg != null && (pkg.equals(maps.pkg) || (video != null && pkg.equals(video.pkg)));
    }

    private void hideBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    // ---- Now playing ----

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged = this::pickController;

    private final MediaController.Callback mediaCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            showMedia();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            showMedia();
        }
    };

    private void watchMedia() {
        ComponentName me = new ComponentName(this, MediaListener.class);
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, me);
            pickController(sessions.getActiveSessions(me));
        } catch (SecurityException e) {
            // Granted once over adb: cmd notification allow_listener dev.yuvaan.carhome/.MediaListener
            songTitle.setText("Music access off");
            songArtist.setText("Tap to allow");
            musicCard.setOnClickListener(v ->
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        }
    }

    private void pickController(List<MediaController> list) {
        if (controller != null) controller.unregisterCallback(mediaCallback);
        controller = null;
        if (list != null) {
            // Prefer whatever is playing, else the most recent session.
            for (MediaController c : list) {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                    controller = c;
                    break;
                }
            }
            if (controller == null && !list.isEmpty()) controller = list.get(0);
        }
        if (controller != null) controller.registerCallback(mediaCallback, main);
        showMedia();
    }

    private void showMedia() {
        if (controller == null) {
            songTitle.setText("Nothing playing");
            songArtist.setText("Spotify");
            songIcon.setImageDrawable(Ui.icon(this, MUSIC));
            playPause.setImageResource(R.drawable.ic_play);
            return;
        }
        MediaMetadata m = controller.getMetadata();
        String title = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        // A player that is open but has no song yet.
        boolean empty = title == null || title.isEmpty();
        songTitle.setText(empty ? "Nothing playing" : title);
        songArtist.setText(empty || artist == null ? "" : artist);
        android.graphics.Bitmap art = m == null ? null : m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art != null) songIcon.setImageBitmap(art);
        else songIcon.setImageDrawable(Ui.icon(this, controller.getPackageName()));
        PlaybackState s = controller.getPlaybackState();
        playPause.setImageResource(s != null && s.getState() == PlaybackState.STATE_PLAYING ? R.drawable.ic_pause : R.drawable.ic_play);
        rememberPlaying(s);
    }

    // What was playing when the car went off. Only a real pause clears it:
    // switching off kills the app, which reports stopped, not paused.
    private void rememberPlaying(PlaybackState s) {
        if (s == null) return;
        SharedPreferences.Editor e = getSharedPreferences(MEDIA, MODE_PRIVATE).edit();
        if (s.getState() == PlaybackState.STATE_PLAYING) {
            e.putString(LAST_APP, controller.getPackageName()).putBoolean(WAS_PLAYING, true).apply();
        } else if (s.getState() == PlaybackState.STATE_PAUSED) {
            e.putBoolean(WAS_PLAYING, false).apply();
        }
    }

    // Once per boot: if music was on when the car switched off, play it again.
    private void resumeAfterBoot() {
        SharedPreferences p = getSharedPreferences(MEDIA, MODE_PRIVATE);
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (p.getInt(RESUMED_BOOT, -2) == boot) return;
        p.edit().putInt(RESUMED_BOOT, boot).apply();
        String app = p.getString(LAST_APP, null);
        if (!p.getBoolean(WAS_PLAYING, false) || app == null || playing()) return;
        Log.i("CarHome", "Resuming " + app + " after boot " + boot);
        getSystemService(AudioManager.class).dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY));
        getSystemService(AudioManager.class).dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY));
        // The system may not know the last player yet: ask the app directly.
        main.postDelayed(() -> {
            if (playing()) return;
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(app)
                        .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PLAY));
                sendBroadcast(i);
            }
        }, 6000);
    }

    private boolean playing() {
        PlaybackState s = controller == null ? null : controller.getPlaybackState();
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    private void transport(int which) {
        if (controller == null) {
            if (which == 1) Ui.open(this, MUSIC);
            return;
        }
        MediaController.TransportControls t = controller.getTransportControls();
        if (which == 0) t.skipToPrevious();
        else if (which == 2) t.skipToNext();
        else {
            PlaybackState s = controller.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) t.pause();
            else t.play();
        }
    }

    // ---- Weather (open-meteo, no key) ----

    private void startWeather() {
        new Thread(() -> {
            String line = fetchWeather(this);
            main.post(() -> {
                if (line != null) drive.setWeather(line);
                showNight();
            });
            // No network yet (just booted, or no signal): try again soon.
            main.postDelayed(this::startWeather, line == null ? 60 * 1000 : 30 * 60 * 1000);
        }).start();
    }

    // What the AI may know: the time, the area to about 10 km, the song, the fuel.
    String about() {
        StringBuilder b = new StringBuilder("Now: ").append(new java.text.SimpleDateFormat(
                "EEEE d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(new java.util.Date())).append('.');
        SharedPreferences p = getSharedPreferences(PLACES, MODE_PRIVATE);
        if (p.contains(LAST_LAT)) {
            b.append(String.format(java.util.Locale.ROOT, " The car is near latitude %.1f, longitude %.1f; call the place by its city.",
                    Double.parseDouble(p.getString(LAST_LAT, "0")), Double.parseDouble(p.getString(LAST_LON, "0"))));
        }
        MediaMetadata m = controller == null ? null : controller.getMetadata();
        String title = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (title != null && !title.isEmpty()) {
            b.append(" Last or current song: ").append(title).append(" by ").append(m.getString(MediaMetadata.METADATA_KEY_ARTIST)).append('.');
        }
        int km = log.range();
        if (km >= 0) b.append(" Fuel left for about ").append(km).append(" km.");
        return b.toString();
    }

    private static String fetchWeather(Context c) {
        Location here = lastLocation(c);
        SharedPreferences p = c.getSharedPreferences(PLACES, MODE_PRIVATE);
        if (here != null) {
            p.edit().putString(LAST_LAT, "" + here.getLatitude()).putString(LAST_LON, "" + here.getLongitude()).apply();
        } else if (!p.contains(LAST_LAT)) {
            return null; // No fix yet: retried in a minute.
        }
        double lat = Double.parseDouble(p.getString(LAST_LAT, "0")), lon = Double.parseDouble(p.getString(LAST_LON, "0"));
        try {
            URL u = new URL("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                    + "&current=temperature_2m,weather_code,is_day&timezone=auto");
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            try (InputStream in = conn.getInputStream(); Scanner sc = new Scanner(in).useDelimiter("\\A")) {
                JSONObject cur = new JSONObject(sc.next()).getJSONObject("current");
                long temp = Math.round(cur.getDouble("temperature_2m"));
                isDay = cur.getInt("is_day") == 1;
                String place = placeName(c, lat, lon);
                return temp + "°  " + describe(cur.getInt("weather_code")) + (place == null ? "" : " · " + place);
            }
        } catch (Exception e) {
            return null;
        }
    }

    // Newest fix from any provider; Maps keeps the fused one fresh.
    private static Location lastLocation(Context c) {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null;
        LocationManager lm = c.getSystemService(LocationManager.class);
        Location best = null;
        for (String p : lm.getProviders(true)) {
            Location l = lm.getLastKnownLocation(p);
            if (l != null && (best == null || l.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos())) best = l;
        }
        return best;
    }

    // The box's geocoder answers with Vietnamese names (it came set up for
    // Vietnam), so anything that isn't plain English falls through to OSM.
    private static String placeName(Context c, double lat, double lon) {
        try {
            List<Address> a = new Geocoder(c, new java.util.Locale("en", "IN")).getFromLocation(lat, lon, 1);
            if (a != null && !a.isEmpty()) {
                Address ad = a.get(0);
                for (String n : new String[]{ad.getSubLocality(), ad.getLocality(), ad.getSubAdminArea()}) {
                    if (plain(n)) return n;
                }
                Log.i("CarHome", "Geocoder gave " + ad.getSubLocality() + " / " + ad.getLocality());
            }
        } catch (Exception ignored) {
        }
        try {
            URL u = new URL("https://nominatim.openstreetmap.org/reverse?format=json&zoom=16&accept-language=en&lat="
                    + lat + "&lon=" + lon);
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            conn.setRequestProperty("User-Agent", "CarHome/0.5");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            try (InputStream in = conn.getInputStream(); Scanner sc = new Scanner(in).useDelimiter("\\A")) {
                JSONObject ad = new JSONObject(sc.next()).getJSONObject("address");
                for (String k : new String[]{"suburb", "neighbourhood", "village", "town", "city", "county"}) {
                    String n = ad.optString(k, null);
                    if (plain(n)) return n;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static boolean plain(String s) {
        return s != null && !s.isEmpty() && s.chars().allMatch(ch -> ch < 128);
    }

    // Sunset from the weather; without it, 7 pm to 6 am counts as night.
    private void showNight() {
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        boolean night = isDay != null ? !isDay : hour >= 19 || hour < 6;
        nightShade.setVisibility(night ? View.VISIBLE : View.GONE);
    }

    private static String describe(int code) {
        if (code == 0) return "Clear";
        if (code <= 3) return "Cloudy";
        if (code <= 48) return "Fog";
        if (code <= 67) return "Rain";
        if (code <= 77) return "Snow";
        if (code <= 82) return "Showers";
        return "Storm";
    }
}
