package dev.yuvaan.carhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

// The top of the left column. Driving: a big speed over the car on a moving
// road. Parked: a big clock, the date and weather, and the car.
final class DriveView extends View {
    // Drawn on a 272-wide board and scaled to whatever width it gets.
    private static final float BOARD = 272;
    private static final int DIM = Color.rgb(174, 182, 196), FAINT = Color.rgb(141, 150, 166), AMBER = Color.rgb(255, 190, 92);
    // The box's screen runs at 30 fps.
    private static final long FRAME_MS = 33;

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL),
            medium = Typeface.create("sans-serif-medium", Typeface.NORMAL), plain = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Drawable car;
    private final CarPhoto photo;
    private final Path path = new Path();
    private Shader road, beam;
    private float shadedFor;
    private String weather = "", notice = "";
    private boolean driving;
    private Engine engine; // null without an OBD adapter
    private int kmh = -1; // -1: no GPS speed
    private float rolled; // how far the lane marks have moved, in marks
    private long lastFrame;

    DriveView(Context c) {
        super(c);
        car = c.getDrawable(R.drawable.car);
        photo = CarPhoto.load(c, "car.png");
    }

    void setWeather(String line) {
        weather = line;
        invalidate();
    }

    // Something to see to, like insurance about to end; "" for nothing.
    void setNotice(String line) {
        if (notice.equals(line)) return;
        notice = line;
        invalidate();
    }

    void setSpeed(int kmh) {
        if (this.kmh == kmh) return;
        this.kmh = kmh;
        invalidate();
    }

    void setEngine(Engine e) {
        if (engine == null && e == null) return;
        engine = e;
        invalidate();
    }

    void setDriving(boolean on) {
        if (driving == on) return;
        driving = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float s = getWidth() / BOARD, h = getHeight() / s;
        canvas.save();
        canvas.scale(s, s);
        if (driving) drawDriving(canvas, h);
        else drawParked(canvas, h);
        canvas.restore();
    }

    private void drawDriving(Canvas c, float h) {
        Date now = new Date();
        write(c, format("h:mm", now), 16, 26, 16, Color.WHITE, medium, Paint.Align.LEFT);
        // Only the temperature: the rest of the line is for parked.
        write(c, weather.split(" ")[0], BOARD - 14, 26, 16, DIM, plain, Paint.Align.RIGHT);
        write(c, kmh < 0 ? "–" : "" + kmh, BOARD / 2, 104, 80, Color.WHITE, light, Paint.Align.CENTER);
        write(c, "km/h", BOARD / 2, 126, 14, FAINT, plain, Paint.Align.CENTER);

        float top = 140, mid = BOARD / 2;
        if (engine != null) {
            drawEngine(c, engine);
            top = 158;
        }
        if (road == null || shadedFor != h + top) {
            road = new LinearGradient(0, top, 0, h, Color.argb(0, 42, 51, 68), Color.rgb(42, 51, 68), Shader.TileMode.CLAMP);
            beam = new LinearGradient(0, top, 0, h * 0.8f, Color.argb(0, 61, 139, 255), Color.argb(215, 61, 139, 255), Shader.TileMode.CLAMP);
            shadedFor = h + top;
        }
        shape(c, road, mid - 24, mid + 24, top, 4, BOARD - 4, h);
        shape(c, beam, mid - 7, mid + 7, top, mid - 40, mid + 40, h * 0.8f);

        // Lane marks: evenly spaced on the ground, so they bunch up far away.
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 6; i++) {
            float near = depth(i + rolled % 1), far = depth(i + rolled % 1 - 0.45f);
            float y1 = top + (h - top) * far, y2 = top + (h - top) * near;
            paint.setColor(Color.argb((int) (150 * Math.min(1, near * 2)), 201, 210, 224));
            paint.setStrokeWidth(1 + 2.4f * near);
            for (int side = -1; side <= 1; side += 2) {
                c.drawLine(mid + side * (18 + 84 * far), y1, mid + side * (18 + 84 * near), y2, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
        drawCar(c, mid, h - 20, 164);

        long at = SystemClock.uptimeMillis();
        if (kmh > 0) {
            float dt = Math.min(200, at - lastFrame) / 1000f;
            rolled = (rolled + dt * Math.min(kmh, 120) / 22f) % 6;
            postInvalidateDelayed(FRAME_MS);
        }
        lastFrame = at;
    }

    // Beside and under the speed: engine heat, battery, and a rev bar.
    private void drawEngine(Canvas c, Engine e) {
        if (e.demo) write(c, "DEMO", BOARD / 2, 26, 14, AMBER, medium, Paint.Align.CENTER);
        if (!Float.isNaN(e.coolant)) {
            write(c, "Engine", 16, 104, 13, FAINT, plain, Paint.Align.LEFT);
            write(c, Math.round(e.coolant) + "°", 16, 126, 20, e.heat() == Engine.OK ? Color.WHITE : EnginePanel.color(e.heat()),
                    medium, Paint.Align.LEFT);
        }
        if (!Float.isNaN(e.volts)) {
            write(c, "Battery", BOARD - 14, 104, 13, FAINT, plain, Paint.Align.RIGHT);
            write(c, String.format(Locale.ENGLISH, "%.1f V", e.volts), BOARD - 14, 126, 20,
                    e.battery() == Engine.OK ? Color.WHITE : EnginePanel.color(e.battery()), medium, Paint.Align.RIGHT);
        }
        paint.setShader(null);
        paint.setColor(Color.rgb(38, 46, 61));
        c.drawRoundRect(16, 138, BOARD - 14, 145, 4, 4, paint);
        float part = Math.max(0, Math.min(1, e.rpm / 5000f));
        paint.setColor(e.rpm >= 4000 ? EnginePanel.RED : EnginePanel.BLUE);
        if (part > 0) c.drawRoundRect(16, 138, 16 + (BOARD - 30) * part, 145, 4, 4, paint);
        if (e.faults.length > 0) write(c, "Fault " + e.faults[0], BOARD / 2, 166, 15, AMBER, medium, Paint.Align.CENTER);
    }

    private static float depth(float mark) {
        float t = Math.max(0, Math.min(1, mark / 6));
        return t * t;
    }

    private void drawParked(Canvas c, float h) {
        Date now = new Date();
        write(c, format("h:mm", now), 16, 68, 62, Color.WHITE, light, Paint.Align.LEFT);
        write(c, format("EEEE, d MMMM", now), 18, 92, 15, DIM, plain, Paint.Align.LEFT);
        text.setTypeface(plain);
        text.setTextSize(15);
        CharSequence line = android.text.TextUtils.ellipsize(weather, new android.text.TextPaint(text),
                BOARD - 34, android.text.TextUtils.TruncateAt.END);
        write(c, line.toString(), 18, 113, 15, DIM, plain, Paint.Align.LEFT);
        int low = 0;
        if (!notice.isEmpty()) {
            write(c, notice, 18, 134, 15, AMBER, medium, Paint.Align.LEFT);
            low = 21;
        }
        // Whatever height is left goes to the car.
        float width = Math.min(200, photo == null ? (h - 122 - low) / 0.7f : (h - 146 - low) / photo.height(1));
        if (width > 70) drawCar(c, BOARD / 2, h - (photo == null ? 2 : 16), width);
    }

    private void drawCar(Canvas c, float mid, float bottom, float width) {
        if (photo != null) {
            photo.draw(c, mid, bottom, width, 255);
            return;
        }
        float height = width * 0.7f;
        car.setBounds(Math.round(mid - width / 2), Math.round(bottom - height), Math.round(mid + width / 2), Math.round(bottom));
        car.draw(c);
    }

    private void shape(Canvas c, Shader fill, float l1, float r1, float y1, float l2, float r2, float y2) {
        path.rewind();
        path.moveTo(l1, y1);
        path.lineTo(r1, y1);
        path.lineTo(r2, y2);
        path.lineTo(l2, y2);
        path.close();
        paint.setShader(fill);
        c.drawPath(path, paint);
    }

    private void write(Canvas c, String s, float x, float y, float size, int color, Typeface face, Paint.Align align) {
        text.setTypeface(face);
        text.setTextSize(size);
        text.setColor(color);
        text.setTextAlign(align);
        c.drawText(s, x, y, text);
    }

    private static String format(String pattern, Date d) {
        return new SimpleDateFormat(pattern, Locale.ENGLISH).format(d);
    }
}
