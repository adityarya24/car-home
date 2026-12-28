package dev.yuvaan.carhome;

import android.accessibilityservice.AccessibilityService;
import android.annotation.SuppressLint;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.provider.Settings;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

// Finishes a spoken "play": the first result on Spotify's search page, or the
// first video on YouTube's. Neither app plays straight from a search for us.
// It only acts for a few seconds after a command, and only in those two apps.
//
// It also gives back the left-edge swipe for Back that the box's own
// launcher had: full-screen apps like Netflix hide the side bar, and there
// is no other way out of them. And over other apps it draws the Dock on
// top of the box's own bar, which shuffles recent apps.
public class CarTap extends AccessibilityService {
    private static final String TAG = "CarHomeTap";
    private static final long GIVE_UP_MS = 12000, POLL_MS = 700, SETTLE_MS = 1500;
    // The car's bezel covers the first ~25px, so the strip is wide; it skips
    // the top, where apps keep their own back arrow and menu button.
    private static final int EDGE_DP = 30, TOP_DP = 70, SWIPE_DP = 40;

    private static volatile CarTap current;
    private static String wantPkg;
    private static String wantQuery;
    private static long from, until;
    // Spotify: when the results were first seen, whether the first one has been
    // tapped, and the song that was on before.
    private static long resultsAt;
    private static boolean tapped;
    private static String songBefore;
    private static long atBefore;

    private final Handler main = new Handler(Looper.getMainLooper());
    private View edge;
    private Dock dock;

    // YouTube results for this query: tap the first video. Waits until the
    // search box shows the query, so an older results page isn't used.
    static void firstVideoSoon(String pkg, String query) {
        arm(pkg, query);
    }

    // Spotify results for this query: tap the first one. A song plays at once;
    // a playlist, album or artist opens its page, where Play is pressed too.
    static void firstSongSoon(String query) {
        // Paused counts: music stops while the box listens, and the old song
        // coming back afterwards is not the new one.
        songBefore = HomeActivity.spotifySong(true);
        atBefore = HomeActivity.spotifyAt();
        arm(HomeActivity.MUSIC, query);
    }

    // The box's own app (carsyso) rewrites the enabled accessibility list on
    // every boot and leaves this service out, so the dock and the Back swipe
    // vanish after a restart (6 Nov 2026). Home calls this on start and
    // resume to put it back; platform signing gives WRITE_SECURE_SETTINGS.
    static void keepEnabled(Context c) {
        String me = c.getPackageName() + "/" + CarTap.class.getName();
        try {
            String now = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (now == null) now = "";
            for (String s : now.split(":")) if (s.equalsIgnoreCase(me)) return;
            Settings.Secure.putString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, now.isEmpty() ? me : now + ":" + me);
            Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            Log.i(TAG, "Turned the accessibility service back on");
        } catch (SecurityException e) {
            Log.w(TAG, "Can't turn the accessibility service back on", e);
        }
    }

    static boolean ready() {
        return current != null;
    }

    private static void arm(String pkg, String query) {
        wantPkg = pkg;
        wantQuery = query.trim().toLowerCase(Locale.ROOT);
        resultsAt = 0;
        tapped = false;
        from = SystemClock.uptimeMillis() + SETTLE_MS;
        until = from + GIVE_UP_MS;
        CarTap t = current;
        if (t != null) t.poll();
    }

    @Override
    protected void onServiceConnected() {
        current = this;
        addEdge();
        addDock();
        Log.i(TAG, "Ready");
    }

    @Override
    public void onDestroy() {
        if (current == this) current = null;
        if (edge != null) getSystemService(WindowManager.class).removeView(edge);
        if (dock != null) getSystemService(WindowManager.class).removeView(dock);
        super.onDestroy();
    }

    // A thin strip down the left edge: swipe right from it to go back.
    @SuppressLint("ClickableViewAccessibility")
    private void addEdge() {
        edge = new View(this);
        float swipe = SWIPE_DP * getResources().getDisplayMetrics().density;
        float[] downX = new float[1];
        boolean[] done = new boolean[1];
        edge.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX[0] = ev.getRawX();
                    done[0] = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!done[0] && ev.getRawX() - downX[0] > swipe) {
                        done[0] = true;
                        performGlobalAction(GLOBAL_ACTION_BACK);
                    }
                    break;
            }
            return true;
        });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Ui.dp(this, EDGE_DP), WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.LEFT | Gravity.TOP;
        lp.y = Ui.dp(this, TOP_DP);
        try {
            getSystemService(WindowManager.class).addView(edge, lp);
        } catch (WindowManager.BadTokenException e) {
            // The service was turned off again before it finished connecting.
            Log.w(TAG, "No edge swipe", e);
            edge = null;
            return;
        }
        edge.setVisibility(homeInFront() ? View.GONE : View.VISIBLE);
    }

    // The edge swipe is for other apps only: Back does nothing on home. The
    // dock is always up, over home's own copy too, and just switches mode.
    // HomeActivity calls this as it comes and goes.
    static void showOverApps(boolean show) {
        CarTap t = current;
        if (t == null) return;
        if (t.edge != null) t.edge.setVisibility(show ? View.VISIBLE : View.GONE);
        if (t.dock != null) t.dock.setOverApps(show);
    }

    // 0 while the welcome fills the screen, back to 1 as home shows through.
    private static volatile float dockAlpha = 1;

    static void fadeDock(float alpha) {
        dockAlpha = alpha;
        CarTap t = current;
        if (t != null) t.applyDockAlpha();
    }

    private void applyDockAlpha() {
        if (dock == null) return;
        // Gone at 0, so that a touch there reaches the welcome.
        dock.setVisibility(dockAlpha == 0 ? View.GONE : View.VISIBLE);
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) dock.getLayoutParams();
        if (lp.alpha == dockAlpha) return;
        lp.alpha = dockAlpha;
        getSystemService(WindowManager.class).updateViewLayout(dock, lp);
    }

    private static boolean homeInFront() {
        return HomeActivity.live != null && HomeActivity.showing;
    }

    private void addDock() {
        Dock[] self = new Dock[1];
        Dock d = new Dock(this, () -> {
            HomeActivity home = HomeActivity.live;
            if (!self[0].overApps() && home != null) home.openMaps();
            else Dock.home(this);
        }, !homeInFront());
        self[0] = d;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Ui.dp(this, Dock.WIDTH_DP), WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.RIGHT | Gravity.TOP;
        try {
            getSystemService(WindowManager.class).addView(d, lp);
        } catch (WindowManager.BadTokenException e) {
            Log.w(TAG, "No dock", e);
            return;
        }
        dock = d;
        applyDockAlpha();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (wantPkg != null && e.getPackageName() != null && wantPkg.contentEquals(e.getPackageName())) tryNow();
    }

    @Override
    public void onInterrupt() {
    }

    private void poll() {
        main.removeCallbacks(pollTick);
        main.post(pollTick);
    }

    private final Runnable pollTick = new Runnable() {
        @Override
        public void run() {
            if (wantPkg == null) return;
            tryNow();
            if (wantPkg != null) main.postDelayed(this, POLL_MS);
        }
    };

    private void tryNow() {
        if (wantPkg == null) return;
        if (SystemClock.uptimeMillis() > until) {
            Log.w(TAG, "Gave up looking in " + wantPkg);
            boolean music = tapped;
            wantPkg = null;
            if (music) HomeActivity.backHomeSoon();
            return;
        }
        if (SystemClock.uptimeMillis() < from) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null || !wantPkg.contentEquals(root.getPackageName())) return;
        if (HomeActivity.MUSIC.equals(wantPkg)) {
            playSong(root);
            return;
        }
        if (find(root, n -> text(n).equals(wantQuery)) == null) return;
        // Results read "<title> - <length> - ... - play video"; the mini player
        // is just "play video", so skip that one.
        AccessibilityNodeInfo hit = find(root, n -> desc(n).endsWith(" - play video"));
        if (hit == null) return;
        for (AccessibilityNodeInfo n = hit; n != null; n = n.getParent()) {
            if (n.isClickable()) {
                Log.i(TAG, "Pressing \"" + text(hit) + desc(hit) + "\" in " + wantPkg);
                n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                wantPkg = null;
                return;
            }
        }
    }

    // Spotify gives its result rows no text and no click action, so they are
    // found by place and touched like a finger would.
    private void playSong(AccessibilityNodeInfo root) {
        long now = SystemClock.uptimeMillis();
        if (tapped) {
            String song = HomeActivity.spotifySong(false);
            // Asking for the same song again starts it over.
            if (song != null && (!song.equals(songBefore) || HomeActivity.spotifyAt() < atBefore)) {
                Log.i(TAG, "Song started");
                wantPkg = null;
                HomeActivity.backHomeSoon();
                return;
            }
            // The page's own button ("Play playlist", or just "Play" on an
            // album), not the mini player's on the left.
            Rect page = bounds(root);
            AccessibilityNodeInfo play = find(root, n -> (desc(n).equals("play") || desc(n).startsWith("play "))
                    && bounds(n).left > page.left + page.width() * 3 / 10);
            if (play == null || now < resultsAt) return;
            Rect at = bounds(play);
            if (!at.intersect(page) || at.height() < Ui.dp(this, 8)) return;
            Log.i(TAG, "Pressing \"" + desc(play) + "\"");
            touch(at.centerX(), at.centerY());
            resultsAt = now + 2500; // time to start before pressing again
            return;
        }
        AccessibilityNodeInfo box = find(root, n -> n.isEditable() && text(n).equals(wantQuery));
        if (box == null) return;
        int under = bounds(box).bottom;
        // The filters above the results scroll too, but sideways and labelled.
        AccessibilityNodeInfo list = find(root, n -> n.isScrollable() && desc(n).isEmpty() && bounds(n).top > under);
        AccessibilityNodeInfo row = list == null || list.getChildCount() == 0 ? null : list.getChild(0);
        if (row == null || bounds(row).height() < Ui.dp(this, 40)) {
            resultsAt = 0;
            return;
        }
        if (resultsAt == 0) resultsAt = now;
        if (now - resultsAt < SETTLE_MS) return; // pictures and order settle first
        Rect at = bounds(row);
        Log.i(TAG, "Tapping the first result");
        touch(at.left + at.width() / 4, at.centerY());
        tapped = true;
        resultsAt = now + 1000;
        until = now + 8000;
    }

    private void touch(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null);
    }

    private static Rect bounds(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r;
    }

    private interface Test { boolean ok(AccessibilityNodeInfo n); }

    // Depth-first, so the first match is the one nearest the top of the page.
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo n, Test t) {
        if (n == null) return null;
        if (n.isVisibleToUser() && t.ok(n)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo hit = find(n.getChild(i), t);
            if (hit != null) return hit;
        }
        return null;
    }

    private static String text(AccessibilityNodeInfo n) {
        return n.getText() == null ? "" : n.getText().toString().trim().toLowerCase(Locale.ROOT);
    }

    private static String desc(AccessibilityNodeInfo n) {
        return n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim().toLowerCase(Locale.ROOT);
    }
}
