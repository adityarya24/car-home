package dev.yuvaan.carhome;

import android.app.Activity;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;

// Where the Gemini key goes in: typed, or pasted from a laptop that shows
// this screen (scrcpy, Ctrl+V). Shown as dots, checked with Google, then kept.
public class KeyEntry extends Activity {
    private EditText in;
    private TextView note, save;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.backdrop());
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, Ui.dp(this, 12), pad, 0);
        box.addView(Ui.text(this, "Gemini API key", 20, Color.WHITE, true));
        in = new EditText(this);
        in.setSingleLine();
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        in.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        in.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        in.setSaveEnabled(false);
        in.setTextColor(Color.WHITE);
        in.setHintTextColor(Color.rgb(151, 160, 176));
        in.setHint("Paste or type the key");
        in.setOnEditorActionListener((v, a, e) -> {
            save();
            return true;
        });
        box.addView(in);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        save = button(row, "Save", v -> save());
        button(row, "Paste", v -> in.onTextContextMenuItem(android.R.id.paste));
        if (Brain.hasKey(this)) button(row, "Remove", v -> keep("", "Key removed"));
        button(row, "Close", v -> finish());
        box.addView(row);
        note = Ui.text(this, Brain.hasKey(this) ? "A key is saved. A new one replaces it."
                : "From aistudio.google.com. It stays on this box.", 14, Color.rgb(200, 206, 218), false);
        note.setSingleLine(false);
        box.addView(note);
        setContentView(box);
        in.requestFocus();
    }

    private TextView button(LinearLayout row, String label, View.OnClickListener l) {
        TextView t = Ui.text(this, label, 16, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.flat(this, 14, Color.rgb(31, 38, 51)));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 100), Ui.dp(this, 44));
        lp.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 8));
        row.addView(t, lp);
        return t;
    }

    private void save() {
        if (!save.isEnabled()) return; // Enter comes as both down and up
        String key = in.getText().toString().trim();
        if (!key.matches("[\\x21-\\x7e]{20,200}")) {
            note.setText(key.isEmpty() ? "Nothing typed yet" : "That doesn't look like a whole key");
            return;
        }
        note.setText("Checking with Google…");
        save.setEnabled(false);
        new Thread(() -> {
            String wrong = Brain.tryKey(key);
            runOnUiThread(() -> {
                save.setEnabled(true);
                if (wrong == null) keep(key, "Works. Ask anything with the voice button.");
                else note.setText(wrong);
            });
        }).start();
    }

    private void keep(String key, String done) {
        try {
            Brain.setKey(this, key);
            note.setText(done);
            in.setText("");
            // It may have come through the clipboard.
            if (!key.isEmpty()) getSystemService(ClipboardManager.class).clearPrimaryClip();
        } catch (IOException e) {
            Log.w("CarHomeBrain", "Can't keep the key", e);
            note.setText("Couldn't save it");
        }
    }
}
