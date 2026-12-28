package dev.yuvaan.carhome;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;

// The steering voice button opens this app's launch activity (the box's
// setting_key_voice_assist names our package). Listen once, then do the
// thing ourselves: Google's plain voice search only searches, and the
// assistant would open Maps full screen instead of in our panel.
public class VoiceKey extends Activity {
    private static final String TAG = "CarHomeVoice";
    private static final int LISTEN = 1;
    private static final long BUSY_MS = 8000;
    // One listen at a time: the box and SiriWatch may both open us for one press.
    private static long openedAt;

    static boolean busy() {
        return android.os.SystemClock.uptimeMillis() - openedAt < BUSY_MS;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) return;
        // Test without talking: am start -n dev.yuvaan.carhome/.VoiceKey --es say "navigate to India Gate"
        // Add --es brain ws://127.0.0.1:8899 to ask a test server instead of Gemini.
        String say = getIntent().getStringExtra("say");
        brainServer = getIntent().getStringExtra("brain");
        // Any app may start us, so only a server on the box itself (adb reverse).
        if (brainServer != null && !brainServer.matches("ws://127\\.0\\.0\\.1:\\d+")) brainServer = null;
        if (say != null) {
            current = this;
            if (!run(say, null)) finish();
            return;
        }
        if (busy()) {
            finish();
            return;
        }
        current = this;
        openedAt = android.os.SystemClock.uptimeMillis();
        String wav = getIntent().getStringExtra("wav");
        if (Ears.ready()) {
            listen(wav == null ? null : new File(getExternalFilesDir(null), wav));
        } else {
            Ears.warm(this);
            askGoogle();
        }
    }

    private Ears ears;
    private TextView pill;
    private AudioFocusRequest focus;
    private Brain brain;
    private String brainServer;
    private static VoiceKey current; // the newest one; an older one must not undo its work

    private void show(String line) {
        if (pill != null) {
            pill.setText(line);
            return;
        }
        pill = Ui.text(this, line, 20, Color.WHITE, true);
        pill.setBackground(Ui.flat(this, 26, Color.rgb(20, 24, 36)));
        pill.setPadding(Ui.dp(this, 26), Ui.dp(this, 12), Ui.dp(this, 26), Ui.dp(this, 12));
        FrameLayout over = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.dp(this, 28);
        over.addView(pill, lp);
        over.setOnClickListener(v -> finish()); // a tap anywhere cancels
        setContentView(over);
        getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());
        getWindow().getInsetsController().setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    private void holdMusic() {
        if (focus != null) return;
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).build();
        getSystemService(AudioManager.class).requestAudioFocus(focus);
    }

    // Our own ears first, with the music held meanwhile.
    private void listen(File test) {
        holdMusic();
        show("●  Listening…");
        ears = new Ears(this, test, new Ears.Heard() {
            @Override
            public void command(VoiceCommand c) {
                act(c, "");
                finish();
            }

            @Override
            public void words(String spoken, short[] pcm) {
                if (!run(spoken, pcm)) finish();
            }

            @Override
            public void online() {
                openedAt = android.os.SystemClock.uptimeMillis();
                show("●  Working on it…");
            }

            @Override
            public void failed(String why) {
                hush();
                if (why == null) {
                    pill.setVisibility(android.view.View.GONE);
                    askGoogle();
                    return;
                }
                Toast.makeText(VoiceKey.this, why, Toast.LENGTH_SHORT).show();
                finish();
            }
        });
        ears.start();
    }

    // What no command matched, for the AI. The music stays held until it is done.
    private void think(String spoken, short[] pcm) {
        openedAt = android.os.SystemClock.uptimeMillis();
        if (ears != null) ears.stop();
        ears = null;
        holdMusic();
        show("●  Thinking…");
        brain = new Brain(this, brainServer, new Brain.Said() {
            @Override
            public void speaking() {
                openedAt = 0; // the button may now cut in with the next question
                show("●  Tap to stop");
            }

            @Override
            public void command(VoiceCommand c) {
                hush();
                act(c, "");
                finish();
            }

            @Override
            public void done() {
                finish();
            }

            @Override
            public void failed(String why) {
                Toast.makeText(VoiceKey.this, why, Toast.LENGTH_LONG).show();
                finish();
            }
        });
        HomeActivity home = HomeActivity.live;
        brain.ask(pcm, spoken, home == null ? "" : home.about());
    }

    // Stop listening and talking, and let the music go on.
    private void hush() {
        if (brain != null) brain.stop();
        brain = null;
        if (ears != null) ears.stop();
        ears = null;
        if (focus != null) getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        focus = null;
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (ears != null || brain != null) finish(); // something else came on screen
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        hush();
        if (current != this) return;
        current = null;
        openedAt = 0;
        if (!HomeActivity.showing) CarTap.showOverApps(true); // see HomeActivity.onPause
    }

    private void askGoogle() {
        Intent listen = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: play…, navigate to…, next");
        try {
            startActivityForResult(listen, LISTEN);
        } catch (Exception e) {
            Log.w(TAG, "No recognizer, falling back to the assistant", e);
            start(new Intent(Intent.ACTION_VOICE_COMMAND));
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        ArrayList<String> heard = data == null ? null : data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        openedAt = 0;
        if (result == RESULT_OK && heard != null && !heard.isEmpty()) {
            if (run(heard.get(0), null)) return;
        }
        finish();
    }

    // true: the AI is on it, so stay.
    private boolean run(String spoken, short[] pcm) {
        VoiceCommand c = VoiceCommand.parse(spoken);
        Log.i(TAG, "Heard \"" + spoken + "\" -> " + c);
        if (c.kind == VoiceCommand.Kind.SEARCH && (brainServer != null || Brain.hasKey(this))) {
            think(spoken, pcm);
            return true;
        }
        act(c, spoken);
        return false;
    }

    private void act(VoiceCommand c, String spoken) {
        switch (c.kind) {
            case OPEN:
                if (!open(c.query)) start(new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, spoken));
                break;
            case NAVIGATE: {
                Intent nav = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(c.query)))
                        .setPackage(HomeActivity.MAPS);
                HomeActivity home = HomeActivity.live;
                if (home != null && home.navigate(nav)) start(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
                else start(nav);
                break;
            }
            case FUEL:
                // Only filled in: the amount may be misheard, so Save stays a touch.
                start(new Intent(this, HomeActivity.class).putExtra("paid", c.query)
                        .putExtra("full", spoken.toLowerCase(java.util.Locale.ROOT).contains("full")));
                break;
            case PLAY_MUSIC:
                // A search link: Spotify accepts "play from search" from us, both
                // as an intent and on its session, and then plays nothing.
                start(new Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(c.query)))
                        .setPackage(HomeActivity.MUSIC));
                CarTap.firstSongSoon(c.query);
                break;
            case PLAY_VIDEO:
                // A results link, since YouTube ignores ACTION_SEARCH while a video is open.
                start(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query="
                        + Uri.encode(c.query))).setPackage(HomeActivity.YOUTUBE));
                CarTap.firstVideoSoon(HomeActivity.YOUTUBE, c.query);
                break;
            case NEXT: key(KeyEvent.KEYCODE_MEDIA_NEXT); break;
            case PREVIOUS: key(KeyEvent.KEYCODE_MEDIA_PREVIOUS); break;
            case PAUSE: key(KeyEvent.KEYCODE_MEDIA_PAUSE); break;
            case RESUME: key(KeyEvent.KEYCODE_MEDIA_PLAY); break;
            case LOUDER: volume(AudioManager.ADJUST_RAISE); break;
            case SOFTER: volume(AudioManager.ADJUST_LOWER); break;
            case HOME: case PUMP: case KIDS: case KIDS_OFF: case MAP: case LIGHT_ON: case LIGHT_OFF: {
                HomeActivity home = HomeActivity.live;
                if (home != null) home.does(c.kind);
                start(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
                break;
            }
            default:
                start(new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, c.query));
        }
    }

    // "open youtube": the launcher app whose name matches what was said.
    private boolean open(String name) {
        String want = name.replace(" ", "");
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo r : getPackageManager().queryIntentActivities(main, 0)) {
            String label = r.loadLabel(getPackageManager()).toString().toLowerCase(java.util.Locale.ROOT).replace(" ", "");
            if (label.equals(want) || (want.length() >= 4 && label.startsWith(want))) {
                String pkg = r.activityInfo.packageName;
                if (pkg.equals(getPackageName())) continue;
                if (pkg.equals(HomeActivity.MAPS)) {
                    start(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
                } else {
                    Ui.open(this, pkg);
                }
                return true;
            }
        }
        return false;
    }

    private void volume(int way) {
        AudioManager audio = getSystemService(AudioManager.class);
        for (int i = 0; i < 2; i++) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, way, AudioManager.FLAG_SHOW_UI);
    }

    private void key(int code) {
        AudioManager audio = getSystemService(AudioManager.class);
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void start(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Log.w(TAG, "Can't start " + i, e);
            Toast.makeText(this, "Couldn't do that", Toast.LENGTH_SHORT).show();
        }
    }
}
