package dev.yuvaan.carhome;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;

// The app bar down the right edge: the clock, then the same apps in the same
// places every time, so a hand finds them without looking. The box's own bar
// there shuffles recent apps. Home has it in its layout; CarTap draws it over
// other apps, on top of the box's bar.
final class Dock extends LinearLayout {
    static final int WIDTH_DP = 72;


    private final TextClock time;
    private final ImageView last, maps;
    private final Drawable dots, house;
    private boolean overApps;

    // onMaps: Maps lives in the home screen's panel, so each caller decides
    // what "open Maps" means. On home the last button opens all apps; over
    // apps it is Home, and the dock shows the clock, since home's is hidden.
    Dock(Context c, Runnable onMaps, boolean overApps) {
        super(c);
        setOrientation(VERTICAL);
        setBackgroundColor(Color.rgb(10, 12, 16));
        dots = c.getDrawable(R.drawable.ic_apps);
        house = c.getDrawable(R.drawable.ic_house);
        int p = Ui.dp(c, 5);
        setPadding(p, p, p, p);

        time = new TextClock(c);
        time.setFormat12Hour("h:mm");
        time.setFormat24Hour("h:mm");
        time.setTextSize(17);
        time.setTextColor(Color.WHITE);
        time.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        time.setGravity(Gravity.CENTER);
        time.setOnClickListener(v -> home(c));
        addView(time, new LayoutParams(-1, Ui.dp(c, 30)));

        maps = app(c, c.getDrawable(R.drawable.ic_map), v -> onMaps.run());
        app(c, c.getDrawable(R.drawable.ic_music), v -> Ui.open(c, HomeActivity.MUSIC));
        app(c, c.getDrawable(R.drawable.ic_video), v -> Ui.open(c, HomeActivity.YOUTUBE));
        app(c, c.getDrawable(R.drawable.ic_phone), v -> Ui.open(c, HomeActivity.DIALER));
        last = app(c, dots, v -> {
            if (this.overApps) home(c);
            else c.startActivity(new Intent(c, AppsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        });
        setOverApps(overApps);
    }

    // CarTap's dock stays on screen all the time and only changes mode, so
    // the box's own bar never shows through while home comes and goes.
    void setOverApps(boolean overApps) {
        this.overApps = overApps;
        time.setVisibility(overApps ? VISIBLE : GONE);
        last.setImageDrawable(overApps ? house : dots);
        // Lit while the map is what is on screen.
        ((View) maps.getParent()).setSelected(!overApps);
    }

    boolean overApps() {
        return overApps;
    }

    static void home(Context c) {
        c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private ImageView app(Context c, Drawable icon, View.OnClickListener l) {
        FrameLayout slot = new FrameLayout(c);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, Ui.flat(c, 16, Color.rgb(52, 62, 82)));
        bg.addState(new int[]{android.R.attr.state_selected}, Ui.flat(c, 16, Color.rgb(31, 38, 51)));
        slot.setBackground(bg);
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(icon);
        int size = Ui.dp(c, 30);
        slot.addView(iv, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        slot.setOnClickListener(l);
        LayoutParams lp = new LayoutParams(-1, 0, 1);
        lp.topMargin = Ui.dp(c, 3);
        addView(slot, lp);
        return iv;
    }
}
