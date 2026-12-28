package dev.yuvaan.carhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.Locale;

// Over the whole home screen: speed inside the rev counter on the left, six
// readings on the right, and fault codes in words along the bottom.
final class EnginePanel extends FrameLayout {
    static final int TILE = Color.rgb(27, 33, 45), DIM = Color.rgb(174, 182, 196), BLUE = Color.rgb(61, 139, 255),
            GREEN = Color.rgb(96, 211, 148), AMBER = Color.rgb(255, 190, 92), RED = Color.rgb(255, 107, 107);
    private static final int MAX_RPM = 5000, HIGH_RPM = 4000;

    private final Dials dials;
    private final TextView demo;
    private final Runnable closed;

    EnginePanel(Context c, Runnable startDemo, Runnable closed) {
        super(c);
        this.closed = closed;
        setBackground(Ui.backdrop());
        setClickable(true); // nothing underneath gets the touches
        dials = new Dials(c);
        addView(dials, new LayoutParams(-1, -1));
        TextView x = button(c, "✕");
        x.setOnClickListener(v -> close());
        LayoutParams lp = new LayoutParams(Ui.dp(c, 64), Ui.dp(c, 44), Gravity.TOP | Gravity.RIGHT);
        lp.topMargin = Ui.dp(c, 8);
        lp.rightMargin = Ui.dp(c, 16);
        addView(x, lp);
        demo = button(c, "Show a demo");
        demo.setOnClickListener(v -> startDemo.run());
        lp = new LayoutParams(Ui.dp(c, 150), Ui.dp(c, 44), Gravity.TOP | Gravity.RIGHT);
        lp.topMargin = Ui.dp(c, 8);
        lp.rightMargin = Ui.dp(c, 90);
        addView(demo, lp);
    }

    void show(Engine e) {
        dials.now = e;
        dials.invalidate();
        demo.setVisibility(e == null ? VISIBLE : GONE);
    }

    void close() {
        ViewGroup v = (ViewGroup) getParent();
        if (v != null) v.removeView(this);
        closed.run();
    }

    static int color(int state) {
        return state == Engine.BAD ? RED : state == Engine.SOON ? AMBER : GREEN;
    }

    private static TextView button(Context c, String s) {
        TextView t = Ui.text(c, s, 16, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.flat(c, 14, TILE));
        return t;
    }

    private static final class Dials extends View {
        private static final float BOARD = 720, MID_X = 178, MID_Y = 226, R = 138, FROM = 135, SWEEP = 270;
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL),
                medium = Typeface.create("sans-serif-medium", Typeface.NORMAL), plain = Typeface.create("sans-serif", Typeface.NORMAL);
        private final RectF box = new RectF();
        Engine now;

        Dials(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            // Whichever is tighter, so nothing is cut off on a wider or flatter screen.
            float s = Math.min(getWidth() / BOARD, getHeight() / 480f);
            c.save();
            c.scale(s, s);
            Engine e = now == null ? new Engine() : now;
            write(c, "Engine", 20, 38, 22, Color.WHITE, medium, Paint.Align.LEFT);
            if (e.demo) {
                paint.setColor(AMBER);
                c.drawRoundRect(104, 19, 172, 45, 13, 13, paint);
                write(c, "DEMO", 138, 38, 15, Color.rgb(20, 24, 33), medium, Paint.Align.CENTER);
            }
            dial(c, e);
            float x1 = 350, x2 = 533;
            tile(c, x1, 64, "Engine temp", number("%.0f°", e.coolant), e.heatWord(), color(e.heat()));
            tile(c, x2, 64, "Battery", number("%.1f V", e.volts), e.batteryWord(), color(e.battery()));
            boolean cruising = !Float.isNaN(e.kmpl());
            tile(c, x1, 170, "Mileage now", cruising ? number("%.0f", e.kmpl()) : "–", cruising ? "km per litre"
                    : e.running() && e.kmh < 5 ? "Standing" : "", DIM);
            tile(c, x2, 170, "Turbo", number("%.1f bar", e.boost), "", DIM);
            tile(c, x1, 276, "Engine load", e.load < 0 ? "–" : e.load + "%", "", DIM);
            tile(c, x2, 276, "Air going in", number("%.0f°", e.intake), "", DIM);
            faults(c, e);
            c.restore();
        }

        private void dial(Canvas c, Engine e) {
            box.set(MID_X - R, MID_Y - R, MID_X + R, MID_Y + R);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(15);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Color.rgb(38, 46, 61));
            c.drawArc(box, FROM, SWEEP, false, paint);
            if (e.rpm > 0) {
                paint.setColor(e.rpm >= HIGH_RPM ? RED : BLUE);
                c.drawArc(box, FROM, SWEEP * Math.min(1, e.rpm / (float) MAX_RPM), false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            for (int k = 0; k <= MAX_RPM / 1000; k++) {
                double a = Math.toRadians(FROM + SWEEP * k * 1000 / MAX_RPM);
                write(c, "" + k, MID_X + (float) Math.cos(a) * (R - 25), MID_Y + (float) Math.sin(a) * (R - 25) + 6, 16,
                        k * 1000 >= HIGH_RPM ? RED : DIM, plain, Paint.Align.CENTER);
            }
            write(c, e.kmh < 0 ? "–" : "" + e.kmh, MID_X, MID_Y + 24, 84, Color.WHITE, light, Paint.Align.CENTER);
            write(c, "km/h", MID_X, MID_Y + 50, 16, DIM, plain, Paint.Align.CENTER);
            write(c, e.rpm < 0 ? "– rpm" : String.format(Locale.ENGLISH, "%,d rpm", Math.round(e.rpm / 10f) * 10), MID_X, MID_Y + 112, 19,
                    Color.WHITE, medium, Paint.Align.CENTER);
        }

        private void tile(Canvas c, float x, float y, String label, String value, String word, int color) {
            paint.setColor(TILE);
            c.drawRoundRect(x, y, x + 171, y + 96, 16, 16, paint);
            write(c, label, x + 14, y + 25, 15, DIM, plain, Paint.Align.LEFT);
            write(c, value, x + 14, y + 60, 32, Color.WHITE, light, Paint.Align.LEFT);
            write(c, word, x + 14, y + 83, 15, color, medium, Paint.Align.LEFT);
        }

        private void faults(Canvas c, Engine e) {
            boolean any = e.faults.length > 0;
            paint.setColor(any ? Color.rgb(62, 47, 24) : TILE);
            c.drawRoundRect(16, 386, 704, 464, 16, 16, paint);
            if (now == null) {
                write(c, "No OBD adapter connected", 34, 420, 18, Color.WHITE, medium, Paint.Align.LEFT);
                write(c, "Readings show here once one is plugged in and paired.", 34, 447, 15, DIM, plain, Paint.Align.LEFT);
                return;
            }
            paint.setColor(any ? AMBER : GREEN);
            c.drawCircle(42, 425, 8, paint);
            String more = e.faults.length > 1 ? "   +" + (e.faults.length - 1) + " more" : "";
            write(c, any ? e.faults[0] + "  " + Engine.meaning(e.faults[0]) + more : "No fault codes", 64, 420, 18, Color.WHITE,
                    medium, Paint.Align.LEFT);
            write(c, any ? "Show this code to the mechanic." : "The car reports nothing wrong.", 64, 447, 15, DIM, plain, Paint.Align.LEFT);
        }

        private static String number(String format, float v) {
            return Float.isNaN(v) ? "–" : String.format(Locale.ENGLISH, format, v);
        }

        private void write(Canvas c, String s, float x, float y, float size, int color, Typeface face, Paint.Align align) {
            text.setTypeface(face);
            text.setTextSize(size);
            text.setColor(color);
            text.setTextAlign(align);
            c.drawText(s, x, y, text);
        }
    }
}
