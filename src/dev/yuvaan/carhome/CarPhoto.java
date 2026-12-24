package dev.yuvaan.carhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import java.io.File;

// The owner's own car instead of the drawn one: front.png (parked and hello)
// and rear.png (driving), cut out and cropped to the car. They show a number
// plate, so they live on the box in Android/data/dev.yuvaan.carhome/files/car,
// not in the app.
final class CarPhoto {
    // Where the lamps are in front.png, as parts of its width and height.
    static final float LAMP_LEFT = 0.075f, LAMP_RIGHT = 0.939f, LAMP_Y = 0.515f;

    private final Bitmap picture;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF at = new RectF();

    private CarPhoto(Bitmap picture) {
        this.picture = picture;
        picture.setHasMipMap(true); // drawn at a quarter of its size
        shade.setShader(new RadialGradient(0, 0, 1, new int[]{Color.argb(230, 0, 0, 0), Color.argb(150, 0, 0, 0), 0},
                new float[]{0, 0.6f, 1}, Shader.TileMode.CLAMP));
    }

    // Null when there is no such photo: draw the car instead.
    static CarPhoto load(Context c, String name) {
        File dir = c.getExternalFilesDir("car");
        Bitmap b = dir == null ? null : BitmapFactory.decodeFile(new File(dir, name).getPath());
        return b == null ? null : new CarPhoto(b);
    }

    float height(float width) { return width * picture.getHeight() / picture.getWidth(); }

    void draw(Canvas c, float mid, float bottom, float width, int alpha) {
        // The ground under it, or it floats.
        c.save();
        c.translate(mid, bottom - width * 0.03f);
        c.scale(width * 0.52f, width * 0.07f);
        shade.setAlpha(alpha);
        c.drawCircle(0, 0, 1, shade);
        c.restore();
        at.set(mid - width / 2, bottom - height(width), mid + width / 2, bottom);
        paint.setAlpha(alpha);
        c.drawBitmap(picture, null, at, paint);
    }
}
