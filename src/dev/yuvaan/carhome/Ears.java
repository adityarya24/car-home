package dev.yuvaan.carhome;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;

// Listens once. The box itself knows a short list of Hindi commands (Vosk,
// no internet). Anything else, a song, a place, a question, goes to Google's
// recognizer as the same sound, so nothing has to be said twice.
// The model is a folder pushed to files/vosk (see README); without it the
// voice button works as before, through Google's own dialog.
final class Ears {
    interface Heard {
        void command(VoiceCommand c);   // one of the box's own commands
        void words(String spoken, short[] pcm); // Google's text for anything else, and its sound
        void failed(String why);        // a line for the driver, or null: ask with Google's dialog
        void online();                  // not one of ours, Google is listening now
    }

    private static final String TAG = "CarHomeEars";
    private static final int RATE = 16000, CHUNK = RATE / 10, LONGEST = 8 * RATE;
    private static final long STEADY_MS = 1200; // noise can hide the silence that ends a command
    private static final long GOOGLE_MS = 12000;

    private static Model model;
    private static boolean loading;

    private final Context c;
    private final Heard heard;
    private final File test; // a 16 kHz mono wav instead of the mic
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private volatile OutputStream google;
    private SpeechRecognizer recognizer;
    private ParcelFileDescriptor sound;
    private volatile short[] question;

    Ears(Context c, File test, Heard heard) {
        this.c = c;
        this.test = test;
        this.heard = heard;
    }

    // Loads the model in the background; it then stays in memory.
    static synchronized void warm(Context c) {
        File dir = c.getExternalFilesDir("vosk");
        if (model != null || loading || dir == null || !new File(dir, "am/final.mdl").isFile()) return;
        loading = true;
        Thread t = new Thread(() -> {
            long t0 = SystemClock.uptimeMillis();
            Model m = null;
            try {
                m = new Model(dir.getPath());
                Log.i(TAG, "Model ready in " + (SystemClock.uptimeMillis() - t0) + " ms");
            } catch (Throwable e) { // a missing native library is an Error
                Log.w(TAG, "No offline commands", e);
            }
            synchronized (Ears.class) {
                model = m;
                loading = false;
            }
        }, "EarsModel");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    static synchronized boolean ready() {
        return model != null;
    }

    void start() {
        new Thread(this::listen, "Ears").start();
    }

    // Main thread. Nothing is reported after this.
    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
        if (recognizer != null) recognizer.destroy();
        recognizer = null;
        google = null;
        letGo();
    }

    private void tell(Runnable r) {
        main.post(() -> {
            if (!stopped) r.run();
        });
    }

    private void listen() {
        short[] all = new short[LONGEST];
        int n = 0;
        try (Sound in = new Sound(test); Recognizer r = new Recognizer(model, RATE, grammar())) {
            r.setWords(true);
            short[] buf = new short[CHUNK];
            String steady = "", result = null;
            boolean spoke = false;
            long since = 0;
            while (!stopped && result == null) {
                int got = in.read(buf);
                got = Math.min(got, LONGEST - n);
                System.arraycopy(buf, 0, all, n, got);
                n += got;
                boolean end = r.acceptWaveForm(buf, got);
                if (end) {
                    result = r.getResult();
                } else {
                    String now = new JSONObject(r.getPartialResult()).optString("partial");
                    if (!now.equals(steady)) since = SystemClock.uptimeMillis();
                    steady = now;
                    boolean held = VoiceCommand.offline(now) != null && SystemClock.uptimeMillis() - since > STEADY_MS;
                    // English gives the Hindi model nothing at all, so it would wait on.
                    spoke = now.isEmpty() && Loud.spokeAndStopped(all, n);
                    if (held || spoke || n >= LONGEST) result = r.getFinalResult();
                }
            }
            if (stopped) return;
            JSONObject said = new JSONObject(result);
            String text = said.optString("text");
            VoiceCommand cmd = VoiceCommand.offline(text);
            boolean more = cmd != null && !text.startsWith("मोड ") && others(all, n, said.getJSONArray("result"));
            Log.i(TAG, "Box heard \"" + text + "\" -> " + cmd + (more ? ", with more words around it" : "") + ", " + n / 16 + " ms");
            if (cmd != null && !more) {
                tell(() -> heard.command(cmd));
                return;
            }
            if (text.isEmpty() && !spoke) {
                tell(() -> heard.failed("Didn't hear anything"));
                return;
            }
            toGoogle(in, all, n);
        } catch (Throwable e) {
            if (stopped) return;
            Log.w(TAG, "Listening failed", e);
            tell(() -> heard.failed(null));
        }
    }

    private static String grammar() {
        JSONArray a = new JSONArray(VoiceCommand.offlinePhrases());
        a.put("[unk]");
        return a.toString();
    }

    // The model hears "Arijit Singh ke gaane bajao" as just "gaane bajao". So
    // look for sound as loud as the command itself before or after it.
    static boolean others(short[] pcm, int n, JSONArray words) throws org.json.JSONException {
        double first = words.getJSONObject(0).getDouble("start");
        double last = words.getJSONObject(words.length() - 1).getDouble("end");
        return Loud.outside(pcm, n, first, last);
    }

    // What was said so far and half a second of the live mic, through a pipe.
    private void toGoogle(Sound in, short[] all, int n) throws IOException {
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
            google = out;
            main.post(() -> {
                sound = pipe[0];
                if (stopped) letGo();
                else ask();
            });
            question = Arrays.copyOf(all, n);
            write(out, all, n);
            // A little more, in case the driver only paused. Then close: an open
            // pipe keeps Google waiting for seconds after the last word.
            short[] buf = new short[CHUNK];
            for (int i = 0; i < 5 && !stopped && google != null; i++) write(out, buf, in.read(buf));
        } catch (IOException e) {
            Log.i(TAG, "Google closed the sound"); // it has heard enough
        }
    }

    private static void write(OutputStream out, short[] pcm, int n) throws IOException {
        byte[] b = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            b[2 * i] = (byte) pcm[i];
            b[2 * i + 1] = (byte) (pcm[i] >> 8);
        }
        out.write(b);
    }

    // Our copy of the pipe's reading end. Android passes it on a moment after
    // startListening returns; kept longer, it would leave our writer waiting.
    private void letGo() {
        if (sound == null) return;
        try {
            sound.close();
        } catch (IOException ignored) {
        }
        sound = null;
    }

    private static String first(Bundle b) {
        ArrayList<String> t = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return t == null || t.isEmpty() || t.get(0) == null ? "" : t.get(0).trim();
    }

    private void ask() {
        heard.online();
        recognizer = SpeechRecognizer.createSpeechRecognizer(c);
        recognizer.setRecognitionListener(new RecognitionListener() {
            private String settled = "", latest = "";

            @Override
            public void onResults(Bundle b) {
                google = null;
                letGo();
                String t = first(b);
                if (t.isEmpty()) t = (settled + " " + latest).trim();
                if (t.isEmpty()) heard.failed("Didn't catch that, try again");
                else heard.words(t, question);
            }

            @Override
            public void onError(int error) {
                google = null;
                letGo();
                Log.w(TAG, "Google error " + error);
                switch (error) {
                    case SpeechRecognizer.ERROR_NO_MATCH:
                    case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                        heard.failed("Didn't catch that, try again");
                        break;
                    case SpeechRecognizer.ERROR_NETWORK:
                    case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                        heard.failed("No internet");
                        break;
                    default:
                        heard.failed(null);
                }
            }

            @Override public void onReadyForSpeech(Bundle b) { letGo(); }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            
            // With sound from a pipe the text comes here, and onResults is empty.
            @Override
            public void onPartialResults(Bundle b) {
                String t = first(b);
                if (t.isEmpty()) return;
                if (b.getBoolean("final_result")) {
                    settled = (settled + " " + t).trim();
                    latest = "";
                } else {
                    latest = t;
                }
            }

            @Override public void onEvent(int i, Bundle b) {}
        });
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true) // its online one stalls for 5 s on a pipe
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, sound)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE));
        main.postDelayed(() -> {
            if (stopped || google == null) return;
            google = null;
            Log.w(TAG, "Google never answered");
            heard.failed("Didn't catch that, try again");
        }, GOOGLE_MS);
    }

    // The mic, or a wav file played at normal speed with silence after it.
    private static final class Sound implements AutoCloseable {
        private AudioRecord mic;
        private DataInputStream file;

        Sound(File test) throws IOException {
            if (test != null) {
                file = new DataInputStream(new FileInputStream(test));
                file.readFully(new byte[44]);
                return;
            }
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, RATE * 2 * 3);
            if (mic.getState() != AudioRecord.STATE_INITIALIZED) {
                mic.release();
                throw new IOException("No mic");
            }
            mic.startRecording();
        }

        int read(short[] buf) throws IOException {
            if (mic != null) {
                int n = mic.read(buf, 0, buf.length);
                if (n <= 0) throw new IOException("Mic stopped: " + n);
                return n;
            }
            SystemClock.sleep(buf.length * 1000L / RATE);
            Arrays.fill(buf, (short) 0);
            for (int i = 0; i < buf.length && file.available() >= 2; i++) buf[i] = Short.reverseBytes(file.readShort());
            return buf.length;
        }

        @Override
        public void close() throws IOException {
            if (file != null) file.close();
            if (mic == null) return;
            mic.stop();
            mic.release();
        }
    }
}
