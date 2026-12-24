package dev.yuvaan.carhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

// Once per start of the box: the car's lights come on in the dark, the road
// lights up, and it says hello. A touch skips it.
//
// The name and the voice are the owner's own, so they live on the box, not in
// the app: --es name on HomeActivity, and sound files in
// Android/data/dev.yuvaan.carhome/files/greeting (see README).
final class Welcome extends View {
    // With pictures of the front of the car: the engine starts, the headlights
    // flash and come on with the rev, and the view pulls back for the words.
    // The times follow files/greeting/engine.mp3.
    private static final float FRONT_SECONDS = 10.2f, PLAIN_SECONDS = 5.4f;
    private static final long FRONT_VOICE_MS = 6200, PLAIN_VOICE_MS = 1700; // as the words appear
    private static final String ENGINE = "engine.mp3";
    private static final String PREFS = "welcome", NAME = "name", BOOT = "boot";
    private static final String TAG = "CarHomeWelcome";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable car;
    private final CarPhoto photo, dark, lit;
    final float seconds;
    private final Path lights = new Path(), road = new Path();
    private final String hello, name;
    private float at;
    private long began;
    private MediaPlayer player, engine;

    Welcome(Context c, int hour) {
        super(c);
        car = c.getDrawable(R.drawable.car).mutate();
        CarPhoto off = CarPhoto.load(c, "front-dark.png"), on = CarPhoto.load(c, "front-lit.png");
        dark = on == null ? null : off;
        lit = off == null ? null : on;
        photo = lit != null ? null : CarPhoto.load(c, "car.png");
        seconds = lit != null ? FRONT_SECONDS : PLAIN_SECONDS;
        hello = part(hour).hello;
        name = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(NAME, "");
        // The tail lights of res/drawable/car.xml.
        lights.moveTo(20, 70); lights.quadTo(34, 64, 56, 70); lights.lineTo(54, 84); lights.quadTo(34, 84, 19, 86); lights.close();
        lights.moveTo(180, 70); lights.quadTo(166, 64, 144, 70); lights.lineTo(146, 84); lights.quadTo(166, 84, 181, 86); lights.close();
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
        MORNING("Good morning"), AFTERNOON("Good afternoon"), EVENING("Good evening"), NIGHT("Drive safe");
        final String hello;
        Part(String hello) { this.hello = hello; }
    }

    static Part part(int hour) {
        if (hour >= 4 && hour < 12) return Part.MORNING;
        if (hour >= 12 && hour < 17) return Part.AFTERNOON;
        if (hour >= 17 && hour < 22) return Part.EVENING;
        return Part.NIGHT;
    }

    private final Runnable voice = this::speak;

    void play() {
        File f = lit == null ? null : new File(getContext().getExternalFilesDir("greeting"), ENGINE);
        if (f == null || !f.exists()) {
            begin();
            return;
        }
        // The picture waits for the sound, so the lights stay on the beat.
        engine = start(f, this::begin);
        postDelayed(this::begin, 1500);
    }

    private void begin() {
        if (began != 0) return;
        began = SystemClock.uptimeMillis();
        postDelayed(voice, lit != null ? FRONT_VOICE_MS : PLAIN_VOICE_MS);
        invalidate();
    }

    // Any file whose name starts with morning, afternoon, evening or night is
    // for that time; the rest are for any time. One is picked at random.
    static List<File> choices(File[] all, Part part) {
        List<File> timed = new ArrayList<>(), any = new ArrayList<>();
        if (all != null) for (File f : all) {
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (!n.matches(".*\\.(mp3|m4a|ogg|wav)") || n.equals(ENGINE)) continue;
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

    private void speak() {
        File dir = getContext().getExternalFilesDir("greeting");
        List<File> files = choices(dir == null ? null : dir.listFiles(), part(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)));
        if (files.isEmpty()) return;
        player = start(files.get((int) (Math.random() * files.size())), null);
    }

    private MediaPlayer start(File f, Runnable started) {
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
                am.requestAudioFocus(focus);
                x.start();
                if (started != null) started.run();
            });
            p.setOnCompletionListener(x -> {
                x.release();
                if (player == x) player = null;
                if (engine == x) engine = null;
                am.abandonAudioFocusRequest(focus);
            });
            p.prepareAsync();
            return p;
        } catch (Exception e) {
            Log.w(TAG, "Can't play " + f, e);
            p.release();
            return null;
        }
    }

    // The voice may run longer than the picture; only a touch cuts it off.
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            removeCallbacks(voice);
            for (MediaPlayer p : new MediaPlayer[]{player, engine}) {
                if (p != null) try { p.setVolume(0, 0); } catch (IllegalStateException ignored) { }
            }
            leave();
        }
        return true;
    }

    private void leave() {
        ViewGroup v = (ViewGroup) getParent();
        if (v != null) v.post(() -> v.removeView(this));
    }

    void frame(float seconds) {
        at = seconds;
    }

    // 0 before `from`, 1 after `to`, eased between.
    private float over(float from, float to) {
        float x = Math.max(0, Math.min(1, (at - from) / (to - from)));
        return x * x * (3 - 2 * x);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (began != 0) at = (SystemClock.uptimeMillis() - began) / 1000f;
        float w = getWidth(), h = getHeight(), gone = over(seconds - 0.6f, seconds);
        int layer = c.saveLayerAlpha(0, 0, w, h, Math.round(255 * (1 - gone)));
        c.drawColor(Color.rgb(5, 6, 9));

        float carW = h * 0.62f * (1 + 0.06f * over(0, seconds)), mid = (w - Ui.dp(getContext(), Dock.WIDTH_DP)) / 2, bottom = h * 0.93f;

        float on = Math.max(over(0.35f, 0.45f) - over(0.6f, 0.7f), over(0.9f, 1.05f));
        if (photo != null) bottom -= h * 0.05f; // room for its reflection
        if (lit != null) drawFront(c, mid, h);
        else drawCar(c, mid, bottom, carW, on);

        float said = lit != null ? over(6.0f, 7.1f) : over(2.0f, 2.7f), rise = (1 - said) * h * 0.03f;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        text.setColor(Color.WHITE);
        text.setAlpha(Math.round(255 * said));
        text.setTextSize(h * 0.105f);
        c.drawText(name.isEmpty() ? hello : hello + ", " + name, mid, h * 0.24f + rise, text);
        c.restoreToCount(layer);

        if (began == 0) return;
        if (at < seconds) postInvalidateDelayed(16);
        else leave();
    }

    private void drawFront(Canvas c, float mid, float h) {
        float back = over(4.1f, 6.7f);
        float close = h * (1.52f + 0.02f * at), far = h * 0.72f;
        float width = close + (far - close) * back;
        float lampY = h * (0.44f + 0.15f * back);

        // The body trembles with the engine: as it catches, a little at idle, most on the rev.
        float rev = over(3.35f, 3.6f) - over(4.0f, 5.0f);
        float shake = over(0.55f, 0.65f) * (0.35f + 1.1f * (1 - over(0.7f, 1.5f)) + 1.5f * rev) * (1 - over(5.2f, 6.2f));
        lampY += shake * h / 480 * (float) Math.sin(at * 2 * Math.PI * 11);
        float bottom = lampY + dark.height(width) * (1 - CarPhoto.HEAD_Y);

        // Lamps warm up and die down rather than switch: two slow flashes, then on with the rev.
        float on = Math.max(Math.max(over(0.62f, 0.86f) - over(1.0f, 1.55f), over(1.75f, 1.98f) - over(2.12f, 2.7f)),
                over(3.35f, 3.75f));
        dark.draw(c, mid, bottom, width, Math.round(255 * over(0, 0.6f)));
        if (on <= 0) return;
        lit.draw(c, mid, bottom, width, Math.round(255 * on));

        float flare = on * (0.45f + 0.55f * Math.max(rev, 0.35f * (1 - over(2.6f, 2.8f))));
        for (int side = -1; side <= 1; side += 2) {
            float x = mid + side * width * CarPhoto.HEAD_X;
            glow(c, x, lampY, width * 0.36f, 1, Math.round(150 * flare));
            glow(c, x, lampY, width * 0.10f, 1, Math.round(235 * flare));
            glow(c, x, lampY, width * 0.60f, 0.025f, Math.round(200 * flare));
        }
    }

    private void glow(Canvas c, float x, float y, float r, float flat, int alpha) {
        c.save();
        c.translate(x, y);
        c.scale(1, flat);
        paint.setShader(new RadialGradient(0, 0, r, new int[]{Color.argb(alpha, 222, 236, 255),
                Color.argb(alpha * 2 / 5, 205, 226, 255), Color.argb(alpha / 10, 190, 216, 255), Color.argb(0, 190, 216, 255)},
                new float[]{0, 0.3f, 0.65f, 1}, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, r, paint);
        c.restore();
        paint.setShader(null);
    }

    private void drawCar(Canvas c, float mid, float bottom, float carW, float on) {
        float h = getHeight(), carH = photo == null ? carW * 0.7f : photo.height(carW), left = mid - carW / 2, top = bottom - carH, u = carW / 200;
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
        if (body > 0 && photo != null) photo.draw(c, mid, bottom, carW, body);
        else if (body > 0) {
            car.setAlpha(body);
            car.setBounds(Math.round(left), Math.round(top), Math.round(left + carW), Math.round(bottom));
            car.draw(c);
        }

        // Tail lights: one blink, as when unlocking, then on.
        if (on > 0) {
            float glow = on * (1 - 0.55f * over(1.6f, 2.4f));
            for (int side = -1; side <= 1; side += 2) {
                float x = mid + side * (photo == null ? 63 * u : carW * CarPhoto.LAMP_X);
                float y = top + (photo == null ? 76 * u : carH * CarPhoto.LAMP_Y), r = 62 * u;
                paint.setShader(new RadialGradient(x, y, r, Color.argb(Math.round(170 * glow), 255, 40, 60),
                        Color.argb(0, 255, 40, 60), Shader.TileMode.CLAMP));
                c.drawCircle(x, y, r, paint);
            }
            paint.setShader(null);
            if (photo != null) return; // its lamps are lit in the picture
            paint.setColor(Color.argb(Math.round(255 * on), 255, 52, 72));
            c.save();
            c.translate(left, top);
            c.scale(u, u);
            c.drawPath(lights, paint);
            c.restore();
        }
    }
}
