package dev.yuvaan.carhome;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

// Shared look: glass panels over a soft colour wallpaper.
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static Drawable glass(Context c, float radius, int alpha) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.argb(alpha, 255, 255, 255));
        g.setCornerRadius(dp(c, radius));
        g.setStroke(Math.max(1, dp(c, 1)), Color.argb(70, 255, 255, 255));
        return g;
    }

    static Drawable flat(Context c, float radius, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    // Behind every full screen of ours.
    static Drawable backdrop() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(20, 24, 33), Color.rgb(12, 15, 21)});
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        return t;
    }

    // An app button: its real icon on a glass tile, label underneath.
    static View appTile(Context c, String label, Drawable icon, View.OnClickListener onClick) {
        return appTile(c, label, icon, onClick, 34, 10);
    }

    static View appTile(Context c, String label, Drawable icon, View.OnClickListener onClick, int iconDp, int textSp) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 4));
        box.setBackground(flat(c, 16, Color.rgb(28, 34, 46)));
        ImageView iv = new ImageView(c);
        if (icon != null) iv.setImageDrawable(icon);
        box.addView(iv, new LinearLayout.LayoutParams(dp(c, iconDp), dp(c, iconDp)));
        TextView t = text(c, label, textSp, Color.WHITE, false);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 3);
        box.addView(t, lp);
        box.setOnClickListener(onClick);
        box.setClickable(true);
        return box;
    }

    // An emoji on a warm rounded square, for tiles that aren't an app.
    static Drawable emojiIcon(Context c, String emoji) {
        int size = dp(c, 68);
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new android.graphics.LinearGradient(0, 0, size, size,
                Color.rgb(255, 196, 84), Color.rgb(255, 110, 140), Shader.TileMode.CLAMP));
        cv.drawRoundRect(0, 0, size, size, size * 0.24f, size * 0.24f, bg);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size * 0.6f);
        p.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(emoji, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2, p);
        return new android.graphics.drawable.BitmapDrawable(c.getResources(), b);
    }

    static Drawable icon(Context c, String pkg) {
        try {
            return c.getPackageManager().getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean installed(Context c, String pkg) {
        return c.getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    static void open(Context c, String pkg) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) {
            Toast.makeText(c, pkg + " not installed", Toast.LENGTH_SHORT).show();
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(c, "Can't open " + pkg, Toast.LENGTH_SHORT).show();
        }
    }
}
