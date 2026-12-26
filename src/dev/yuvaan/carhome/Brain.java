package dev.yuvaan.carhome;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.LinkedBlockingQueue;

// Answers what no command matches: the question's own sound goes to Gemini
// Live and the answer comes back as speech. Or it asks for one of the box's
// own commands ("mood kharab hai, kuch achha laga do" -> play ...).
// Needs a Gemini key, typed in on the box (see README); it never leaves
// files the app alone can read, and is never logged.
final class Brain {
    interface Said {
        void speaking();                // the first sound of the answer
        void command(VoiceCommand c);   // do this instead of an answer
        void done();
        void failed(String why);
    }

    private static final String TAG = "CarHomeBrain";
    private static final String LIVE = "wss://generativelanguage.googleapis.com"
            + "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    private static final String MODEL = "models/gemini-live-1";
    private static final int CONNECT_MS = 8000, ANSWER_MS = 20000, RATE = 24000;
    private static final long TALK_MS = 3 * 60 * 1000; // a question this soon belongs to the last one

    private static final String RULES = "You are the voice of a car's screen in India, talking to its driver. "
            + "Answer in the language of the question: Hindi or Hinglish gets easy everyday spoken Hindi with common English words, English gets English. "
            + "Speak one to three short sentences, no lists, no links, no question back. "
            + "Use Google Search for anything that changes: weather, news, scores, prices, opening times. "
            + "If you are not sure, say so. "
            + "When the driver wants something done that car_command covers, call it at once without speaking. "
            + "Anything else on the car (windows, AC, calls, messages) you cannot do: say so.";
    private static final String COMMANDS = "Does something on the car screen. The command is in English, exactly one of these forms: "
            + "'play <song, artist or mood>', 'play <what> on youtube', 'navigate to <place>', 'take me home', 'petrol pump', "
            + "'next song', 'previous song', 'pause music', 'play music', 'volume up', 'volume down', 'light on', 'light off'.";

    private static String talk = "";
    private static long talkAt;

    private final Context c;
    private final Said said;
    private final String server; // a test server, or null
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private volatile WebSocket socket;
    private final Speech speech = new Speech();

    Brain(Context c, String server, Said said) {
        this.c = c;
        this.server = server;
        this.said = said;
    }

    // ---- the key

    private static File keyFile(Context c) {
        return new File(c.getNoBackupFilesDir(), "gemini.key");
    }

    static boolean hasKey(Context c) {
        return keyFile(c).isFile();
    }

    private static String key(Context c) throws IOException {
        return new String(Files.readAllBytes(keyFile(c).toPath()), StandardCharsets.US_ASCII);
    }

    // "" forgets it.
    static void setKey(Context c, String key) throws IOException {
        if (key.isEmpty()) Files.deleteIfExists(keyFile(c).toPath());
        else Files.write(keyFile(c).toPath(), key.getBytes(StandardCharsets.US_ASCII));
    }

    // Opens a conversation with this key and closes it again, so a key that is
    // fine but may not use this model is caught too. Not on the main thread.
    // null = works, else a line for the screen.
    static String tryKey(String key) {
        try (WebSocket s = new WebSocket(LIVE, "x-goog-api-key: " + key, CONNECT_MS)) {
            s.send(setup(""));
            while (!s.read().has("setupComplete")) ;
            return null;
        } catch (WebSocket.Closed e) {
            Log.w(TAG, "Key check: " + e.code + " " + e.getMessage());
            return "Google says: " + (e.getMessage().isEmpty() ? "error " + e.code : e.getMessage());
        } catch (IOException | JSONException e) {
            return why(e);
        }
    }

    // ---- a question

    // pcm: 16 kHz sound of the question, or null to ask with the text.
    void ask(short[] pcm, String text, String about) {
        Thread t = new Thread(() -> {
            try {
                run(pcm, text, about);
            } catch (Throwable e) {
                if (stopped) return;
                String why = why(e);
                Log.w(TAG, "No answer: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                tell(() -> said.failed(why));
            } finally {
                WebSocket s = socket;
                if (s != null) s.close();
                speech.end();
            }
        }, "Brain");
        t.start();
    }

    // Main thread. Silent at once, and nothing is reported after this.
    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
        speech.stop();
        // A socket may not be closed on the main thread.
        new Thread(() -> {
            WebSocket s = socket;
            if (s != null) s.cut();
        }).start();
    }

    private void tell(Runnable r) {
        main.post(() -> {
            if (!stopped) r.run();
        });
    }

    private static String why(Throwable e) {
        String m = ("" + e.getMessage()).toLowerCase(java.util.Locale.ROOT);
        if (e instanceof WebSocket.Closed) {
            int code = ((WebSocket.Closed) e).code;
            if (m.contains("api key") || code == 401 || code == 403) return "The AI key doesn't work";
            if (m.contains("credits")) return "The AI key has no credit left";
            if (m.contains("quota") || m.contains("exhausted") || code == 429) return "AI limit reached, try later";
            return "AI didn't answer, try again";
        }
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException
                || e instanceof java.net.NoRouteToHostException) return "No internet";
        return e instanceof java.net.SocketTimeoutException ? "AI took too long, try again" : "AI didn't answer, try again";
    }

    private void run(short[] pcm, String text, String about) throws IOException, JSONException {
        long t0 = SystemClock.uptimeMillis();
        // A test server never gets the real key.
        WebSocket s = server != null ? new WebSocket(server, null, CONNECT_MS)
                : new WebSocket(LIVE, "x-goog-api-key: " + key(c), CONNECT_MS);
        socket = s;
        if (stopped) return;
        s.send(setup(about));
        while (!s.read().has("setupComplete")) if (stopped) return;
        long t1 = SystemClock.uptimeMillis();
        s.timeout(ANSWER_MS);
        if (pcm == null) {
            s.send(input("text", text));
        } else {
            s.send(input("activityStart", new JSONObject()));
            for (int i = 0; i < pcm.length; i += 16000) {
                int n = Math.min(16000, pcm.length - i);
                byte[] b = new byte[2 * n];
                for (int k = 0; k < n; k++) {
                    b[2 * k] = (byte) pcm[i + k];
                    b[2 * k + 1] = (byte) (pcm[i + k] >> 8);
                }
                s.send(input("audio", new JSONObject().put("mimeType", "audio/pcm;rate=16000")
                        .put("data", Base64.encodeToString(b, Base64.NO_WRAP))));
            }
            s.send(input("activityEnd", new JSONObject()));
        }
        StringBuilder asked = new StringBuilder(), answer = new StringBuilder();
        boolean first = true;
        while (!stopped) {
            JSONObject m = s.read();
            JSONObject call = m.optJSONObject("toolCall");
            if (call != null) {
                JSONObject args = call.getJSONArray("functionCalls").getJSONObject(0).optJSONObject("args");
                String wants = args == null ? "" : args.optString("command");
                VoiceCommand cmd = VoiceCommand.parse(wants);
                Log.i(TAG, "Wants \"" + wants + "\" -> " + cmd);
                if (!allowed(cmd.kind)) throw new IOException("Not a command");
                remember(asked.length() > 0 ? asked.toString() : text, "(did: " + wants + ")");
                tell(() -> said.command(cmd));
                return;
            }
            JSONObject sc = m.optJSONObject("serverContent");
            if (sc == null) continue;
            words(sc, "inputTranscription", asked);
            words(sc, "outputTranscription", answer);
            JSONObject turn = sc.optJSONObject("modelTurn");
            JSONArray parts = turn == null ? null : turn.optJSONArray("parts");
            for (int i = 0; parts != null && i < parts.length(); i++) {
                JSONObject sound = parts.getJSONObject(i).optJSONObject("inlineData");
                if (sound == null) continue;
                if (first) {
                    Log.i(TAG, "Connected in " + (t1 - t0) + " ms, first sound " + (SystemClock.uptimeMillis() - t1) + " ms later");
                    first = false;
                    speech.start();
                    tell(said::speaking);
                }
                speech.add(Base64.decode(sound.getString("data"), Base64.DEFAULT));
            }
            if (sc.optBoolean("turnComplete")) break;
        }
        if (stopped) return;
        if (first) throw new IOException("Empty answer");
        remember(asked.length() > 0 ? asked.toString() : text, answer.toString());
        s.close(); // it is all here; only the speaking is left
        speech.finish();
        tell(said::done);
    }

    private static void words(JSONObject sc, String name, StringBuilder to) {
        JSONObject t = sc.optJSONObject(name);
        if (t != null) to.append(t.optString("text"));
    }

    // What a wrong guess, or a web page the model read, may set off.
    private static boolean allowed(VoiceCommand.Kind k) {
        switch (k) {
            case PLAY_MUSIC: case PLAY_VIDEO: case NAVIGATE: case HOME: case PUMP: case NEXT: case PREVIOUS:
            case PAUSE: case RESUME: case LOUDER: case SOFTER: case LIGHT_ON: case LIGHT_OFF:
                return true;
            default:
                return false;
        }
    }

    private static synchronized void remember(String asked, String answer) {
        String old = SystemClock.elapsedRealtime() - talkAt < TALK_MS ? talk : "";
        talk = old + "\nDriver: " + asked + "\nYou: " + answer;
        if (talk.length() > 2000) talk = talk.substring(talk.length() - 2000);
        talkAt = SystemClock.elapsedRealtime();
    }

    private static synchronized String before() {
        boolean fresh = !talk.isEmpty() && SystemClock.elapsedRealtime() - talkAt < TALK_MS;
        return fresh ? "\nThe talk so far:" + talk : "";
    }

    private static JSONObject input(String name, Object value) throws JSONException {
        return new JSONObject().put("realtimeInput", new JSONObject().put(name, value));
    }

    private static JSONObject setup(String about) throws JSONException {
        JSONObject command = new JSONObject().put("name", "car_command").put("description", COMMANDS)
                .put("parameters", new JSONObject().put("type", "OBJECT")
                        .put("properties", new JSONObject().put("command", new JSONObject().put("type", "STRING")))
                        .put("required", new JSONArray().put("command")));
        return new JSONObject().put("setup", new JSONObject()
                .put("model", MODEL)
                .put("generationConfig", new JSONObject()
                        .put("responseModalities", new JSONArray().put("AUDIO"))
                        .put("speechConfig", new JSONObject().put("languageCode", "hi-IN")
                                .put("voiceConfig", new JSONObject().put("prebuiltVoiceConfig",
                                        new JSONObject().put("voiceName", "Kore")))))
                .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(
                        new JSONObject().put("text", RULES + "\n" + about + before()))))
                .put("tools", new JSONArray().put(new JSONObject().put("googleSearch", new JSONObject()))
                        .put(new JSONObject().put("functionDeclarations", new JSONArray().put(command))))
                .put("inputAudioTranscription", new JSONObject())
                .put("outputAudioTranscription", new JSONObject())
                .put("realtimeInputConfig", new JSONObject().put("automaticActivityDetection",
                        new JSONObject().put("disabled", true))));
    }

    // Plays the answer as it comes in; it comes faster than it is spoken.
    private static final class Speech {
        private static final byte[] LAST = new byte[0];
        private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
        private volatile boolean silent;
        private AudioTrack track;
        private Thread player;

        synchronized void start() {
            if (silent) return;
            int least = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(least, RATE / 2)) // a quarter of a second
                    .build();
            track = t;
            t.play();
            player = new Thread(() -> play(t), "BrainSpeech");
            player.start();
        }

        private void play(AudioTrack t) {
            int frames = 0;
            try {
                while (!silent) {
                    byte[] b = queue.take();
                    if (b == LAST) break;
                    for (int at = 0; at < b.length && !silent; ) {
                        int n = t.write(b, at, b.length - at);
                        if (n <= 0) return;
                        at += n;
                    }
                    frames += b.length / 2;
                }
                if (!silent) t.stop(); // plays out what it holds
                long until = SystemClock.uptimeMillis() + 2000;
                while (!silent && t.getPlaybackHeadPosition() < frames && SystemClock.uptimeMillis() < until) Thread.sleep(30);
            } catch (InterruptedException | IllegalStateException ignored) {
            } finally {
                t.release();
            }
        }

        void add(byte[] pcm) {
            if (pcm.length > 0) queue.add(pcm);
        }

        // Waits until the last word is spoken.
        void finish() {
            queue.add(LAST);
            try {
                player.join();
            } catch (InterruptedException ignored) {
            }
        }

        // The answer broke off: say what there is.
        void end() {
            queue.add(LAST);
        }

        synchronized void stop() {
            silent = true;
            queue.add(LAST);
            if (track == null) return;
            try {
                track.pause();
                track.flush();
            } catch (IllegalStateException ignored) { // already released
            }
        }
    }
}
