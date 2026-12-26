package dev.yuvaan.carhome;

import android.app.WallpaperManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

// Once per start of the box: the car's lights come on in the dark, the road
// lights up, and it says hello. A touch skips it.
//
// If there is a film at files/welcome/film.mp4 it plays instead of the drawing,
// with the same words and voice over it. Without one, or if it won't play, the
// drawing does the job.
//
// The name and the voice are the owner's own, so they live on the box, not in
// the app: --es name on HomeActivity, and sound files in
// Android/data/dev.yuvaan.carhome/files/greeting (see README).
final class Welcome extends FrameLayout {
    private static final float DRAWN = 5.4f;
    // The film: words from here to there, then home shows through it.
    private static final float WORDS_IN = 2.9f, WORDS_OUT = 4.7f;
    // With our own boot animation the film's opening has already been on the
    // screen while Android started, so it goes on from the frame that held.
    private static final File OPENING = new File("/data/bootanimation.zip");
    private static final float OPENED = 50 / 30f;
    // That frame is also put wherever Android shows something of its own between
    // the two: the wallpaper, and the box's picture for its starting screen.
    private static final File STARTING = new File("/cache/clogo.png");
    private static final String HELD = "held";
    private static final long FILM_WAIT_MS = 4000; // the box is busy just after a start
    private static final String PREFS = "welcome", NAME = "name", BOOT = "boot";
    private static final String TAG = "CarHomeWelcome";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable car;
    private final Path lights = new Path(), road = new Path();
    private final String hello, name;
    private float at;
    private long began, speakAt;
    private MediaPlayer player, film;
    private float seconds = DRAWN, wordsAt = 2.0f, from;
    private boolean left;
    private final boolean quiet;
    private Bitmap held;

    // quiet: the car was off for a moment only; the same picture, no voice.
    Welcome(Context c, int hour, boolean quiet) {
        super(c);
        this.quiet = quiet;
        setWillNotDraw(false);
        car = c.getDrawable(R.drawable.car).mutate();
        hello = part(hour).hello;
        name = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(NAME, "");
        // The tail lights of res/drawable/car.xml.
        lights.moveTo(20, 70); lights.quadTo(34, 64, 56, 70); lights.lineTo(54, 84); lights.quadTo(34, 84, 19, 86); lights.close();
        lights.moveTo(180, 70); lights.quadTo(166, 64, 144, 70); lights.lineTo(146, 84); lights.quadTo(166, 84, 181, 86); lights.close();
        // Before the first frame, so nothing else shows ahead of the held one.
        from = OPENING.isFile() && film().isFile() ? OPENED : 0;
        hold();
    }

    private File film() {
        return new File(getContext().getExternalFilesDir("welcome"), "film.mp4");
    }

    static void setName(Context c, String name) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(NAME, name.trim()).apply();
    }

    // Not again when only the launcher restarts, which can happen mid-drive.
    static boolean due(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (p.getInt(BOOT, -2) == boot) return false;
        p.edit().putInt(BOOT, boot).apply();
        return true;
    }

    enum Part {
        MORNING("Good morning"), AFTERNOON("Good afternoon"), EVENING("Good evening"), NIGHT("Hello");
        final String hello;
        Part(String hello) { this.hello = hello; }
    }

    static Part part(int hour) {
        if (hour >= 4 && hour < 12) return Part.MORNING;
        if (hour >= 12 && hour < 17) return Part.AFTERNOON;
        if (hour >= 17 && hour < 22) return Part.EVENING;
        return Part.NIGHT;
    }

    void play() {
        if (left) return;
        CarTap.fadeDock(0);
        File f = film();
        if (f.isFile()) roll(f);
        else begin();
    }

    private final Runnable draw = this::drawInstead;

    private void begin() {
        if (left || began != 0) return;
        removeCallbacks(draw);
        began = SystemClock.uptimeMillis() - (long) (from * 1000);
        speakAt = began + (long) (wordsAt * 1000) - 300; // as the words appear
        speak();
        invalidate();
    }

    private void drawInstead() {
        if (began != 0) return;
        Log.w(TAG, "No film, drawing instead");
        stopFilm();
        removeAllViews();
        seconds = DRAWN;
        wordsAt = 2.0f;
        from = 0;
        begin();
    }

    private void hold() {
        Context c = getContext();
        File f = new File(c.getExternalFilesDir("welcome"), "hold.png");
        if (from == 0 || !f.isFile()) return;
        Bitmap b = BitmapFactory.decodeFile(f.getPath());
        if (b == null) return;
        held = b;
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getLong(HELD, 0) == f.lastModified() && STARTING.isFile()) return;
        new Thread(() -> {
            try {
                Files.copy(f.toPath(), STARTING.toPath(), StandardCopyOption.REPLACE_EXISTING);
                STARTING.setReadable(true, false);
                WallpaperManager w = c.getSystemService(WallpaperManager.class);
                w.suggestDesiredDimensions(b.getWidth(), b.getHeight());
                w.setBitmap(b, null, false, WallpaperManager.FLAG_SYSTEM);
                p.edit().putLong(HELD, f.lastModified()).apply();
            } catch (Exception e) {
                Log.w(TAG, "Can't put the held frame in place", e);
            }
        }).start();
    }

    private void roll(File f) {
        seconds = 60; // until its length is known
        wordsAt = WORDS_IN;
        TextureView screen = new TextureView(getContext());
        addView(screen, new LayoutParams(-1, -1));
        postDelayed(draw, FILM_WAIT_MS);
        screen.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
                if (left || film != null || began != 0) return;
                MediaPlayer p = new MediaPlayer();
                film = p;
                try {
                    p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
                    p.setSurface(new Surface(t));
                    p.setDataSource(f.getPath());
                    p.setOnPreparedListener(x -> {
                        if (film != x) return;
                        seconds = x.getDuration() / 1000f;
                        if (from == 0) x.start();
                        else x.seekTo((long) (from * 1000), MediaPlayer.SEEK_CLOSEST);
                    });
                    p.setOnSeekCompleteListener(x -> {
                        if (film == x) x.start();
                    });
                    p.setOnInfoListener((x, what, extra) -> {
                        if (film == x && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) begin();
                        return false;
                    });
                    p.setOnErrorListener((x, what, extra) -> {
                        Log.w(TAG, "Film error " + what + " " + extra);
                        if (film == x) {
                            if (began == 0) drawInstead();
                            else leave();
                        }
                        return true;
                    });
                    p.prepareAsync();
                } catch (Exception e) {
                    Log.w(TAG, "Can't play " + f, e);
                    drawInstead();
                }
            }

            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
                stopFilm();
                return true;
            }
        });
    }

    private void stopFilm() {
        MediaPlayer p = film;
        film = null;
        if (p != null) p.release();
    }

    // Any file whose name starts with morning, afternoon, evening or night is
    // for that time; the rest are for any time. One is picked at random.
    static List<File> choices(File[] all, Part part) {
        List<File> timed = new ArrayList<>(), any = new ArrayList<>();
        if (all != null) for (File f : all) {
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (!n.matches(".*\\.(mp3|m4a|ogg|wav)")) continue;
            boolean other = false, mine = false;
            for (Part p : Part.values()) {
                if (!n.startsWith(p.name().toLowerCase(java.util.Locale.ROOT))) continue;
                if (p == part) mine = true;
                else other = true;
            }
            if (mine) timed.add(f);
            else if (!other) any.add(f);
        }
        return timed.isEmpty() ? any : timed;
    }

    // Loaded right away and held until its moment: just after a start the box can
    // take a second to open a file.
    private void speak() {
        if (quiet) return;
        File dir = getContext().getExternalFilesDir("greeting");
        List<File> files = choices(dir == null ? null : dir.listFiles(), part(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)));
        if (files.isEmpty()) return;
        File f = files.get((int) (Math.random() * files.size()));
        AudioAttributes how = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        // Music that is already on goes quiet for it, as for a turn.
        AudioManager am = getContext().getSystemService(AudioManager.class);
        AudioFocusRequest focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(how).build();
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(how);
            p.setDataSource(f.getPath());
            p.setOnPreparedListener(x -> {
                // Not the view's own queue: that stops once the view is gone.
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (left) {
                        x.release();
                        player = null;
                        return;
                    }
                    am.requestAudioFocus(focus);
                    x.start();
                }, Math.max(0, speakAt - SystemClock.uptimeMillis()));
            });
            p.setOnCompletionListener(x -> {
                x.release();
                player = null;
                am.abandonAudioFocusRequest(focus);
            });
            p.prepareAsync();
            player = p;
        } catch (Exception e) {
            Log.w(TAG, "Can't play " + f, e);
            p.release();
        }
    }

    // The voice may run longer than the picture; only a touch cuts it off.
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (player != null) try { player.setVolume(0, 0); } catch (IllegalStateException ignored) { }
            leave();
        }
        return true;
    }

    void leave() {
        if (left) return;
        left = true;
        removeCallbacks(draw);
        stopFilm();
        CarTap.fadeDock(1);
        ViewGroup v = (ViewGroup) getParent();
        if (v != null) v.post(() -> v.removeView(this));
    }

    // 0 before `from`, 1 after `to`, eased between.
    private float over(float from, float to) {
        float x = Math.max(0, Math.min(1, (at - from) / (to - from)));
        return x * x * (3 - 2 * x);
    }

    // The film is a child, so the words go on after the children.
    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        if (getChildCount() == 0 && (began != 0 || held == null)) return;
        if (began != 0) at = (SystemClock.uptimeMillis() - began) / 1000f;
        else if (held != null) c.drawBitmap(held, null, new Rect(0, 0, getWidth(), getHeight()), null);
        else c.drawColor(Color.BLACK);
        float h = getHeight();
        words(c, getWidth() / 2f, h, over(wordsAt, wordsAt + 0.7f) * (1 - over(WORDS_OUT, WORDS_OUT + 0.5f)), h * 0.24f);
        next();
    }

    private void next() {
        if (began == 0) return;
        float gone = over(seconds - 0.6f, seconds);
        if (getChildCount() > 0) setAlpha(1 - gone);
        if (gone > 0) CarTap.fadeDock(gone);
        if (at < seconds) postInvalidateDelayed(16);
        else leave();
    }

    private void words(Canvas c, float mid, float h, float said, float y) {
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        text.setColor(Color.WHITE);
        text.setAlpha(Math.round(255 * said));
        text.setTextSize(h * 0.105f);
        c.drawText(name.isEmpty() ? hello : hello + ", " + name, mid, y + (1 - said) * h * 0.03f, text);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (getChildCount() > 0) return;
        if (began != 0) at = (SystemClock.uptimeMillis() - began) / 1000f;
        float w = getWidth(), h = getHeight(), gone = over(seconds - 0.6f, seconds);
        int layer = c.saveLayerAlpha(0, 0, w, h, Math.round(255 * (1 - gone)));
        c.drawColor(Color.rgb(5, 6, 9));

        float carW = h * 0.62f * (1 + 0.06f * over(0, seconds)), carH = carW * 0.7f;
        float mid = w / 2, bottom = h * 0.93f, left = mid - carW / 2, top = bottom - carH, u = carW / 200;

        // The road ahead lights up from the car outwards. It starts behind the body.
        float beam = over(1.7f, 2.7f);
        if (beam > 0) {
            float far = h * 0.29f, near = top + carH * 0.6f, y = near - (near - far) * beam;
            float half = carW * (0.4f - 0.3f * beam);
            road.rewind();
            road.moveTo(mid - half, y);
            road.lineTo(mid + half, y);
            road.lineTo(mid + carW * 0.4f, near);
            road.lineTo(mid - carW * 0.4f, near);
            road.close();
            paint.setShader(new LinearGradient(0, far, 0, near, Color.argb(0, 61, 139, 255),
                    Color.argb(235, 61, 139, 255), Shader.TileMode.CLAMP));
            c.drawPath(road, paint);
        }

        int body = Math.round(255 * over(1.0f, 1.9f));
        if (body > 0) {
            car.setAlpha(body);
            car.setBounds(Math.round(left), Math.round(top), Math.round(left + carW), Math.round(bottom));
            car.draw(c);
        }

        // Tail lights: one blink, as when unlocking, then on.
        float on = Math.max(over(0.35f, 0.45f) - over(0.6f, 0.7f), over(0.9f, 1.05f));
        if (on > 0) {
            float glow = on * (1 - 0.55f * over(1.6f, 2.4f));
            for (int side = -1; side <= 1; side += 2) {
                float x = mid + side * 63 * u, y = top + 76 * u, r = 62 * u;
                paint.setShader(new RadialGradient(x, y, r, Color.argb(Math.round(170 * glow), 255, 40, 60),
                        Color.argb(0, 255, 40, 60), Shader.TileMode.CLAMP));
                c.drawCircle(x, y, r, paint);
            }
            paint.setShader(null);
            paint.setColor(Color.argb(Math.round(255 * on), 255, 52, 72));
            c.save();
            c.translate(left, top);
            c.scale(u, u);
            c.drawPath(lights, paint);
            c.restore();
        }

        words(c, mid, h, over(2.0f, 2.7f), h * 0.24f);
        c.restoreToCount(layer);
        next();
    }
}
